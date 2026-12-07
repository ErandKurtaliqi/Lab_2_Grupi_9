param(
    [string]$CloudSimJar,
    [string]$OutputDirectory = (Join-Path $PSScriptRoot 'rezultatet-riekzekutim'),
    [switch]$ClassicDemo,
    [switch]$Rebuild
)

$ErrorActionPreference = 'Stop'
Get-Command java -ErrorAction Stop | Out-Null

if (-not $CloudSimJar) {
    $CloudSimJar = Join-Path $PSScriptRoot 'vendor/jars/cloudsim-3.0.3.jar'
}

$CloudSimJar = (Resolve-Path -LiteralPath $CloudSimJar).Path
New-Item -ItemType Directory -Force -Path $OutputDirectory | Out-Null
$className = 'org.cloudbus.cloudsim.examples.CloudSimExample7'
$labBinary = Join-Path $PSScriptRoot 'bin/lab2.jar'
if ($Rebuild) {
    Get-Command javac -ErrorAction Stop | Out-Null
    $source = Join-Path $PSScriptRoot 'src/CloudSimExample7.java'
    $labBinary = Join-Path $PSScriptRoot '.cache/classes'
    New-Item -ItemType Directory -Force -Path $labBinary | Out-Null
    & javac --release 17 -encoding UTF-8 -cp $CloudSimJar -d $labBinary $source
    if ($LASTEXITCODE -ne 0) { throw 'Kompilimi dështoi.' }
} elseif (-not (Test-Path -LiteralPath $labBinary -PathType Leaf)) {
    throw 'Mungon bin/lab2.jar. Shpaketo ZIP-in e plotë ose përdor -Rebuild.'
}
$classpath = $labBinary + [IO.Path]::PathSeparator + $CloudSimJar

$summaryFiles = foreach ($scenario in 'calm', 'burst', 'sustained') {
    foreach ($policy in 'fixed2', 'adaptive', 'fixed6') {
        $prefix = "$scenario-$policy"
        $logPath = Join-Path $OutputDirectory "$prefix.log"
        & java -cp $classpath $className $scenario $policy $OutputDirectory |
            Out-File -FilePath $logPath -Encoding utf8
        if ($LASTEXITCODE -ne 0) { throw "Ekzekutimi dështoi për $prefix. Kontrolloni $logPath." }
        Join-Path $OutputDirectory "$prefix-summary.csv"
    }
}
$summary = Join-Path $OutputDirectory 'summary.csv'
Import-Csv -LiteralPath $summaryFiles | Export-Csv -LiteralPath $summary -NoTypeInformation -Encoding utf8

if ($ClassicDemo) {
    $examples = Join-Path (Split-Path -Parent $CloudSimJar) 'cloudsim-examples-3.0.3.jar'
    if (-not (Test-Path -LiteralPath $examples -PathType Leaf)) {
        throw "Për demonstrimin origjinal kërkohet $examples."
    }
    $classicClasspath = $CloudSimJar + [IO.Path]::PathSeparator + $examples
    & java -cp $classicClasspath $className |
        Out-File -FilePath (Join-Path $OutputDirectory 'original-example7.log') -Encoding utf8
    if ($LASTEXITCODE -ne 0) { throw 'Shembulli origjinal dështoi.' }
}

Write-Host "Rezultatet u ruajtën në $((Resolve-Path -LiteralPath $OutputDirectory).Path)"
