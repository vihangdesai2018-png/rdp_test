# Discover Uber FHVHV schemas without running the full ETL.
param(
    [switch]$MlOnly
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

$env:JAVA_HOME = $JdkDir
$env:Path = "$JdkDir\bin;" + $env:Path

Push-Location $RepoRoot
try {
    & $Mvn -q compile dependency:build-classpath "-Dmdep.outputFile=target\classpath.txt"
    if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

    $cp = "target\classes;" + (Get-Content "target\classpath.txt" -Raw).Trim()
    $javaArgs = @(
        "--enable-preview",
        "--enable-native-access=ALL-UNNAMED",
        "-cp", $cp,
        "local.rdp.nyuber.SchemaDiscoveryTool"
    )
    if ($MlOnly) { $javaArgs += "--ml-only" }
    & $Java @javaArgs
    exit $LASTEXITCODE
}
finally {
    Pop-Location
}
