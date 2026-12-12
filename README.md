# Lab 2 – Grupi 9

**Adaptimi dinamik i ngarkesës në CloudSim**  
Ardi Bërdyna, Altin Pajaziti dhe Erand Kurtaliqi

Projekti përshtat shembullin `CloudSimExample7` të CloudSim 3.0.3. Krahasojmë tri politika në të njëjtën infrastrukturë virtuale. Krijimi i brokerëve gjatë simulimit varet nga radha FIFO dhe kapaciteti i lirë i dy datacenter-ëve.

## Ekzekutimi

Paketa përmban kodin Java, programin e kompiluar, arkivin zyrtar të CloudSim dhe rezultatet e gatshme. Në Windows, për ekzekutim pa internet, shpaketoni ZIP-in dhe hapni me dy klikime `Nis-Lab-2.cmd`. Kërkohet Java 17 ose më e re në PATH. Provat u ekzekutuan me Java 21 dhe CloudSim 3.0.3.

Komanda ekuivalente nga dosja e projektit:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\run.ps1 -ClassicDemo
```

Skripti përdor JAR-et lokale nga `vendor/jars` dhe gjeneron nëntë kombinime në `rezultatet-riekzekutim`. Parametri `-ClassicDemo` ekzekuton edhe shembullin origjinal me pauzë dhe vazhdim. Secili kombinim nis në një proces JVM më vete që topologjia statike e CloudSim të nisë e pastër.

Për ta përpiluar përsëri kodin me një JDK 17 ose më të ri:

```powershell
.\run.ps1 -Rebuild -ClassicDemo
```

## Skedarët

| Skedari | Përmbajtja |
| --- | --- |
| `src/CloudSimExample7.java` | Konfigurimi, gjeneratori i ngarkesës, brokerët, algoritmi dhe eksporti i metrikave |
| `run.ps1` dhe `Nis-Lab-2.cmd` | Ekzekutimi i skenarëve dhe ripërpilimi sipas nevojës |
| `bin/lab2.jar` | Programi i laboratorit i kompiluar për Java 17 ose më të re |
| `vendor/cloudsim-3.0.3.zip` | Shpërndarja origjinale me JAR-et, burimet dhe licencën e CloudSim |
| `rezultatet/summary.csv` | Të nëntë ekzekutimet në një tabelë |
| `rezultatet/*-cloudlets.csv` | Ardhja, caktimi, nisja, përfundimi, kthimi dhe pritja për secilën detyrë |
| `rezultatet/*-events.csv` | Krijimi i brokerëve, konfirmimet për VM-të, caktimet dhe kthimet |
| `rezultatet/*.log` | Dalja e CloudSim, përfshirë demonstrimin e shembullit origjinal |

## Demonstrimi në klasë

1. Në `original-example7.log`, gjeni pauzën në t = 200 s, shtimin e `Broker_1` dhe mbylljen normale te stimulimit.
2. Në `burst-adaptive-events.csv`, gjeni dy rreshtat `broker_create` në t = 5 s dhe katër konfirmimet `vm_ready` në t = 5,03 s. ID-të 2 dhe 3 janë përkatësisht DC_A dhe DC_B.
3. Në `summary.csv`, krahasoni pritjen mesatare, P95 dhe përdorimin fizik të CPU-së mes `fixed2` dhe `adaptive`. Pastaj krahasoni kapacitetin e alokuar të `adaptive` dhe `fixed6` te skenari `calm`.

Shënimi `allocated_pe_s_60` tregon sekonda kapaciteti PE nga konfirmimi i VM-së deri në t = 60 s. `cpu_60_pct` normalizon kohën aktive të cloudlets me kapacitetin fizik të dy hostëve, 360 PE·s. Kohët janë sekonda të orës së simulimit.

[Publikimi zyrtar i CloudSim 3.0.3](https://github.com/Cloudslab/cloudsim/releases/tag/cloudsim-3.0.3)
