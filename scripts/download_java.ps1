$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path $PSScriptRoot -Parent
$Tools = Join-Path $RepoRoot ".tools"
$JdkDir = Join-Path $Tools "jdk-21"

if (Test-Path (Join-Path $JdkDir "bin\java.exe")) {
    Write-Host "JDK 21 already installed at $JdkDir"
    & (Join-Path $JdkDir "bin\java.exe") -version
    exit 0
}

New-Item -ItemType Directory -Force -Path $Tools | Out-Null
$Zip = Join-Path $Tools "jdk21.zip"
$Url = "https://aka.ms/download-jdk/microsoft-jdk-21.0.7-windows-x64.zip"

Write-Host "Downloading JDK 21..."
Invoke-WebRequest -Uri $Url -OutFile $Zip -TimeoutSec 300
Expand-Archive -Path $Zip -DestinationPath $Tools -Force

$Extracted = Get-ChildItem $Tools -Directory | Where-Object { $_.Name -like "jdk-*" -and $_.FullName -ne $JdkDir } | Select-Object -First 1
if ($Extracted) {
    if (Test-Path $JdkDir) { Remove-Item -Recurse -Force $JdkDir }
    Rename-Item $Extracted.FullName "jdk-21"
}

Remove-Item $Zip -Force -ErrorAction SilentlyContinue
& (Join-Path $JdkDir "bin\java.exe") -version
