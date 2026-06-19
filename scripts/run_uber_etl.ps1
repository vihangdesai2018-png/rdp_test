param(
    [switch]$SkipDownload,
    [switch]$Quick,
    [switch]$Csv,
    [switch]$LowImpact,
    [double]$MinInputGb = 2.0
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path $PSScriptRoot -Parent
$Tools = Join-Path $RepoRoot ".tools"
$JdkDir = Join-Path $Tools "jdk-21"
$Mvn = Join-Path $Tools "apache-maven-3.9.9\bin\mvn.cmd"
$Java = Join-Path $JdkDir "bin\java.exe"

if (-not (Test-Path $Java)) {
    & (Join-Path $PSScriptRoot "download_java.ps1")
}

if (-not (Test-Path $Mvn)) {
    throw "Maven not found at $Mvn - install Maven 3.9+ or add portable Maven under .tools/apache-maven-3.9.9"
}

if (-not $SkipDownload) {
    $downloadScript = Join-Path $PSScriptRoot "download_uber_data.ps1"
    if ($Quick) {
        & $downloadScript -MinInputGb $MinInputGb -Quick
    } else {
        & $downloadScript -MinInputGb $MinInputGb
    }
}

if ($LowImpact) {
    $threads = [Math]::Max(1, [Math]::Floor([Environment]::ProcessorCount / 4))
    $env:POLARS_MAX_THREADS = "$threads"
    $env:RAYON_NUM_THREADS = "$threads"
    Write-Host "Low-impact mode: $threads Polars/Rayon threads, BelowNormal priority, sequential Phase 1"
}

$env:JAVA_HOME = $JdkDir
$env:Path = "$JdkDir\bin;" + $env:Path

Push-Location $RepoRoot
try {
    & $Mvn -q compile dependency:build-classpath "-Dmdep.outputFile=target\classpath.txt"
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    $cp = "target\classes;" + (Get-Content "target\classpath.txt" -Raw).Trim()
    $javaArgs = @("--enable-preview", "--enable-native-access=ALL-UNNAMED", "-cp", $cp)
    if ($LowImpact) {
        $javaArgs += "-Xmx1024m"
        $javaArgs += "-Drdp.etl.sequential=true"
    }
    if ($Csv) { $javaArgs += "-Drdp.output.format=csv" }
    if ($Quick) {
        $javaArgs += "-Drdp.benchmark.min.gb=0"
    }
    $javaArgs += "local.rdp.nyuber.NycUberEtl"

    if ($LowImpact) {
        $proc = Start-Process -FilePath $Java -ArgumentList $javaArgs -PassThru -NoNewWindow
        $proc.PriorityClass = [System.Diagnostics.ProcessPriorityClass]::BelowNormal
        $proc.WaitForExit()
        exit $proc.ExitCode
    }

    & $Java @javaArgs
    exit $LASTEXITCODE
}
finally {
    Pop-Location
}
