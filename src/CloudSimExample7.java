package org.cloudbus.cloudsim.examples;

import org.cloudbus.cloudsim.*;
import org.cloudbus.cloudsim.core.CloudSim;
import org.cloudbus.cloudsim.core.CloudSimTags;
import org.cloudbus.cloudsim.core.SimEntity;
import org.cloudbus.cloudsim.core.SimEvent;
import org.cloudbus.cloudsim.provisioners.BwProvisionerSimple;
import org.cloudbus.cloudsim.provisioners.PeProvisionerSimple;
import org.cloudbus.cloudsim.provisioners.RamProvisionerSimple;

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

public final class CloudSimExample7 {
    private static final int ARRIVAL = 10001;
    private static final int SLOT_CHANGED = 10002;
    private static final int PROVISION = 10003;
    private static final int PES = 3;
    private static final int MIPS = 1000;
    private static final int HOST_RAM = 4096;
    private static final int HOST_BW = 3000;
    private static final int HOST_STORAGE = 100000;
    private static final int VM_RAM = 1024;
    private static final int VM_BW = 1000;
    private static final int VM_SIZE = 10000;
    private static final int WINDOW = 60;
    private static final double LINK_DELAY = 0.01;
    private static final int LINK_BW = 1000;

    private enum Policy { FIXED2, ADAPTIVE, FIXED6 }

    private record Job(int id, double arrival, long length) {}

    private record Result(Job job, int broker, int vm, int site, double dispatch,
                          double start, double finish, double returned, double cpu) {
        double waitTime() { return start - job.arrival(); }
    }

    private record Audit(double time, String action, int broker, int site, int vm, int queue) {}

    private static final class Site {
        final Datacenter datacenter;
        int reserved;

        Site(Datacenter datacenter) { this.datacenter = datacenter; }

        int available() {
            return Math.min(Math.min(PES, HOST_RAM / VM_RAM),
                            Math.min(HOST_BW / VM_BW, HOST_STORAGE / VM_SIZE)) - reserved;
        }
    }

    private static final class Slot {
        final Vm vm;
        double readyAt = Double.NaN;
        double dispatch;
        Job job;

        Slot(Vm vm) { this.vm = vm; }
        boolean ready() { return !Double.isNaN(readyAt); }
        boolean idle() { return ready() && job == null; }
    }

    /** A persistent, site-pinned broker that uses native VM and cloudlet events. */
    private static final class PinnedBroker extends DatacenterBroker {
        final Manager manager;
        final Site site;
        final List<Slot> slots = new ArrayList<>();

        PinnedBroker(String name, Manager manager, Site site, int firstVm, int count)
                throws Exception {
            super(name);
            this.manager = manager;
            this.site = site;
            for (int i = 0; i < count; i++) {
                slots.add(new Slot(new Vm(firstVm + i, getId(), MIPS, 1, VM_RAM, VM_BW,
                        VM_SIZE, "Xen", new CloudletSchedulerSpaceShared())));
            }
            NetworkTopology.addLink(getId(), site.datacenter.getId(), LINK_BW, LINK_DELAY);
        }

        @Override
        public void startEntity() {}

        @Override
        public void processEvent(SimEvent event) {
            switch (event.getTag()) {
                case PROVISION -> {
                    for (Slot slot : slots) {
                        sendNow(site.datacenter.getId(), CloudSimTags.VM_CREATE_ACK, slot.vm);
                    }
                }
                case CloudSimTags.VM_CREATE_ACK -> {
                    int[] ack = (int[]) event.getData();
                    if (ack[2] != CloudSimTags.TRUE) {
                        throw new IllegalStateException("VM creation rejected: " + ack[1]);
                    }
                    Slot slot = findSlot(ack[1]);
                    slot.readyAt = CloudSim.clock();
                    manager.record("vm_ready", this, slot, manager.queue.size());
                    scheduleNow(manager.getId(), SLOT_CHANGED);
                }
                case CloudSimTags.CLOUDLET_RETURN -> {
                    Cloudlet cloudlet = (Cloudlet) event.getData();
                    Slot slot = findSlot(cloudlet.getVmId());
                    if (slot.job == null || slot.job.id() != cloudlet.getCloudletId()
                            || cloudlet.getCloudletStatus() != Cloudlet.SUCCESS) {
                        throw new IllegalStateException("Unexpected cloudlet return: " + cloudlet.getCloudletId());
                    }
                    manager.results.add(new Result(slot.job, getId(), slot.vm.getId(),
                            site.datacenter.getId(), slot.dispatch, cloudlet.getExecStartTime(),
                            cloudlet.getFinishTime(), CloudSim.clock(), cloudlet.getActualCPUTime()));
                    manager.record("cloudlet_return", this, slot, manager.queue.size());
                    slot.job = null;
                    scheduleNow(manager.getId(), SLOT_CHANGED);
                }
                default -> super.processEvent(event);
            }
        }

        private Slot findSlot(int vmId) {
            return slots.stream().filter(slot -> slot.vm.getId() == vmId).findFirst().orElseThrow();
        }

        void dispatch(Slot slot, Job job) {
            slot.job = job;
            slot.dispatch = CloudSim.clock();
            UtilizationModel full = new UtilizationModelFull();
            Cloudlet cloudlet = new Cloudlet(job.id(), job.length(), 1, 300, 300, full, full, full);
            cloudlet.setUserId(getId());
            cloudlet.setVmId(slot.vm.getId());
            manager.record("cloudlet_dispatch", this, slot, manager.queue.size());
            sendNow(site.datacenter.getId(), CloudSimTags.CLOUDLET_SUBMIT, cloudlet);
        }
    }

    private static final class Manager extends SimEntity {
        final Policy policy;
        final List<Job> workload;
        final List<Site> sites;
        final Deque<Job> queue = new ArrayDeque<>();
        final List<PinnedBroker> brokers = new ArrayList<>();
        final List<Result> results = new ArrayList<>();
        final List<Audit> audit = new ArrayList<>();
        int nextVm;
        int peakQueue;

        Manager(Policy policy, List<Job> workload, List<Site> sites) throws Exception {
            super("WorkloadManager");
            this.policy = policy;
            this.workload = workload;
            this.sites = sites;
            addBroker(sites.get(0), policy == Policy.FIXED6 ? PES : 2);
            if (policy == Policy.FIXED6) {
                addBroker(sites.get(1), PES);
            }
        }

        @Override
        public void startEntity() {
            for (PinnedBroker broker : brokers) {
                scheduleNow(broker.getId(), PROVISION);
            }
            Map<Double, List<Job>> batches = new LinkedHashMap<>();
            for (Job job : workload) {
                batches.computeIfAbsent(job.arrival(), ignored -> new ArrayList<>()).add(job);
            }
            batches.forEach((time, jobs) -> schedule(getId(), time, ARRIVAL, jobs));
        }

        @Override
        public void processEvent(SimEvent event) {
            switch (event.getTag()) {
                case ARRIVAL -> {
                    for (Object job : (List<?>) event.getData()) {
                        queue.addLast((Job) job);
                    }
                    rebalance();
                }
                case SLOT_CHANGED -> rebalance();
                default -> throw new IllegalArgumentException("Unknown event " + event.getTag());
            }
        }

        @Override
        public void shutdownEntity() {}

        private void rebalance() {
            int pending = 0;
            for (PinnedBroker broker : brokers) {
                for (Slot slot : broker.slots) {
                    if (slot.idle() && !queue.isEmpty()) {
                        broker.dispatch(slot, queue.removeFirst());
                    }
                    if (!slot.ready()) {
                        pending++;
                    }
                }
            }
            peakQueue = Math.max(peakQueue, queue.size());
            if (policy != Policy.ADAPTIVE) {
                return;
            }
            int unmetDemand = queue.size() - pending;
            while (unmetDemand > 0) {
                Site site = sites.stream().max(Comparator.comparingInt(Site::available)).orElseThrow();
                int count = Math.min(unmetDemand, site.available());
                if (count == 0) {
                    break;
                }
                PinnedBroker broker = addBroker(site, count);
                // CloudSim 3.0.3 iterates its future queue while invoking dynamic startEntity.
                // Send VM requests from the broker's next normal event instead.
                scheduleNow(broker.getId(), PROVISION);
                unmetDemand -= count;
            }
        }

        private PinnedBroker addBroker(Site site, int count) {
            if (count <= 0 || count > site.available()) {
                throw new IllegalStateException("Invalid planned VM count: " + count);
            }
            try {
                PinnedBroker broker = new PinnedBroker("Broker_" + brokers.size(), this, site, nextVm, count);
                site.reserved += count;
                nextVm += count;
                brokers.add(broker);
                record("broker_create", broker, null, queue.size());
                return broker;
            } catch (Exception ex) {
                throw new IllegalStateException("Cannot create broker", ex);
            }
        }

        void record(String action, PinnedBroker broker, Slot slot, int queueSize) {
            audit.add(new Audit(CloudSim.clock(), action, broker.getId(),
                    broker.site.datacenter.getId(), slot == null ? -1 : slot.vm.getId(), queueSize));
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("Usage: <calm|burst|sustained> <fixed2|adaptive|fixed6> <output-directory>");
        }
        String scenario = args[0];
        Policy policy = Policy.valueOf(args[1].toUpperCase(Locale.ROOT));
        Path output = Files.createDirectories(Path.of(args[2]));
        List<Job> workload = workload(scenario);
        CloudSim.init(1, Calendar.getInstance(), false, 0.01);
        List<Site> sites = List.of(new Site(datacenter("DC_A", 0)), new Site(datacenter("DC_B", 1)));
        Manager manager = new Manager(policy, workload, sites);
        CloudSim.startSimulation();
        CloudSim.stopSimulation();
        verify(manager);
        writeResults(output, scenario, args[1].toLowerCase(Locale.ROOT), manager);
    }

    private static Datacenter datacenter(String name, int hostId) throws Exception {
        List<Pe> pes = new ArrayList<>();
        for (int i = 0; i < PES; i++) {
            pes.add(new Pe(i, new PeProvisionerSimple(MIPS)));
        }
        Host host = new Host(hostId, new RamProvisionerSimple(HOST_RAM),
                new BwProvisionerSimple(HOST_BW), HOST_STORAGE, pes, new VmSchedulerSpaceShared(pes));
        List<Host> hosts = List.of(host);
        DatacenterCharacteristics characteristics = new DatacenterCharacteristics(
                "x86", "Linux", "Xen", hosts, 0, 0, 0, 0, 0);
        return new Datacenter(name, characteristics, new VmAllocationPolicySimple(hosts),
                new LinkedList<Storage>(), 0);
    }

    private static List<Job> workload(String scenario) {
        int[][] waves = switch (scenario) {
            case "calm" -> new int[][] {{0, 2}, {25, 2}, {50, 2}};
            case "burst" -> new int[][] {{0, 2}, {5, 12}, {25, 4}};
            case "sustained" -> new int[][] {{0, 2}, {15, 8}, {30, 8}, {45, 8}};
            default -> throw new IllegalArgumentException("Unknown scenario " + scenario);
        };
        List<Job> jobs = new ArrayList<>();
        for (int[] wave : waves) {
            for (int i = 0; i < wave[1]; i++) {
                int id = jobs.size();
                jobs.add(new Job(id, wave[0], 10000L + (id % 3) * 5000L));
            }
        }
        return jobs;
    }

    private static void verify(Manager manager) {
        Set<Integer> finished = new HashSet<>();
        for (Result result : manager.results) {
            if (!finished.add(result.job().id()) || result.job().arrival() > result.dispatch()
                    || result.dispatch() > result.start() || result.start() > result.finish()
                    || result.finish() > result.returned()) {
                throw new IllegalStateException("Invalid result for cloudlet " + result.job().id());
            }
        }
        if (finished.size() != manager.workload.size() || !manager.queue.isEmpty()
                || manager.sites.stream().anyMatch(site -> site.available() < 0)) {
            throw new IllegalStateException("Incomplete run or invalid reservations");
        }
        for (PinnedBroker broker : manager.brokers) {
            for (Slot slot : broker.slots) {
                if (!slot.ready()) {
                    throw new IllegalStateException("VM never confirmed: " + slot.vm.getId());
                }
            }
        }
    }

    private static void writeResults(Path output, String scenario, String policy, Manager manager)
            throws Exception {
        String prefix = scenario + "-" + policy;
        List<Result> rows = manager.results;
        rows.sort(Comparator.comparingInt(result -> result.job().id()));
        try (PrintWriter out = writer(output, prefix + "-cloudlets.csv")) {
            out.println("cloudlet,arrival_s,length_mi,broker,vm,dc,dispatch_s,start_s,finish_s,returned_s,cpu_s,wait_s,status");
            for (Result r : rows) {
                out.printf(Locale.ROOT, "%d,%.6f,%d,%d,%d,%d,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f,SUCCESS%n",
                        r.job().id(), r.job().arrival(), r.job().length(), r.broker(), r.vm(),
                        r.site(), r.dispatch(), r.start(), r.finish(), r.returned(), r.cpu(), r.waitTime());
            }
        }
        try (PrintWriter out = writer(output, prefix + "-events.csv")) {
            out.println("time_s,event,broker,dc,vm,queue");
            for (Audit event : manager.audit) {
                out.printf(Locale.ROOT, "%.6f,%s,%d,%d,%d,%d%n", event.time(), event.action(),
                        event.broker(), event.site(), event.vm(), event.queue());
            }
        }
        double[] waits = rows.stream().mapToDouble(Result::waitTime).sorted().toArray();
        double mean = Arrays.stream(waits).average().orElseThrow();
        double p95 = waits[(int) Math.ceil(0.95 * waits.length) - 1];
        double makespan = rows.stream().mapToDouble(Result::returned).max().orElseThrow();
        double busy = rows.stream().mapToDouble(r -> Math.max(0, Math.min(WINDOW, r.finish()) - r.start())).sum();
        double allocated = manager.brokers.stream().flatMap(b -> b.slots.stream())
                .mapToDouble(slot -> Math.max(0, WINDOW - slot.readyAt)).sum();
        try (PrintWriter out = writer(output, prefix + "-summary.csv")) {
            out.println("scenario,policy,success,brokers,vms,peak_queue,mean_wait_s,p95_wait_s,makespan_s,jobs_per_s,cpu_60_pct,allocated_pe_s_60");
            out.printf(Locale.ROOT, "%s,%s,%d,%d,%d,%d,%.6f,%.6f,%.6f,%.6f,%.6f,%.6f%n",
                    scenario, policy, rows.size(), manager.brokers.size(), manager.nextVm,
                    manager.peakQueue, mean, p95, makespan, rows.size() / makespan,
                    100 * busy / (manager.sites.size() * PES * WINDOW), allocated);
        }
    }

    private static PrintWriter writer(Path output, String name) throws Exception {
        return new PrintWriter(Files.newBufferedWriter(output.resolve(name), StandardCharsets.UTF_8));
    }
}
