# Downloads NYC TLC FHVHV Parquet (Uber/Lyft for-hire trips) from the public CloudFront CDN.
# Phase 2 ML uses the same FHVHV data after Phase 1 clean - no separate dataset required.
param(
    [int]$Year = 2023,
    [int]$StartMonth = 1,
    [int]$EndMonth = 12,
    [double]$MinInputGb = 2.0,
    [switch]$Quick
)

$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path $PSScriptRoot -Parent
$Dest = Join-Path $RepoRoot "data\uber\raw\fhvhv"
$BaseUrl = "https://d37ci6vzurychx.cloudfront.net/trip-data"

New-Item -ItemType Directory -Force -Path $Dest | Out-Null

if ($Quick) {
    $StartMonth = 1
    $EndMonth = 1
    Write-Host "Quick mode: downloading 1 month only (~450-500 MB)."
    Write-Host ('  Benchmark ETL requires >= {0} GB - use without -Quick for production runs.' -f $MinInputGb)
    Write-Host "  Or run ETL with: -Drdp.benchmark.min.gb=0"
} else {
    Write-Host ('Benchmark mode: downloading until >= {0} GB FHVHV input (max {1} months of {2}).' -f $MinInputGb, $EndMonth, $Year)
}

$totalBytes = 0L

for ($m = $StartMonth; $m -le $EndMonth; $m++) {
    $month = "{0:D2}" -f $m
    $file = "fhvhv_tripdata_${Year}-${month}.parquet"
    $url = "$BaseUrl/$file"
    $out = Join-Path $Dest $file

    if (Test-Path $out) {
        $size = (Get-Item $out).Length
        $totalBytes += $size
        Write-Host ('[skip] {0} ({1:N2} GB)' -f $file, ($size / 1GB))
    } else {
        Write-Host ('[download] {0}' -f $url)
        if (Get-Command curl.exe -ErrorAction SilentlyContinue) {
            curl.exe -L --retry 3 -C - -o $out $url
        } else {
            Invoke-WebRequest -Uri $url -OutFile $out -TimeoutSec 3600
        }
        $size = (Get-Item $out).Length
        $totalBytes += $size
        Write-Host ('         saved {0:N1} MB' -f ($size / 1MB))
    }

    $totalGb = $totalBytes / 1GB
    if (-not $Quick -and $totalGb -ge $MinInputGb) {
        Write-Host ""
        Write-Host ('Reached benchmark minimum: {0:N2} GB (target {1} GB).' -f $totalGb, $MinInputGb)
        break
    }
}

Write-Host ""
Write-Host ('FHVHV total on disk: {0:N2} GB' -f ($totalBytes / 1GB))
Write-Host "Phase 2 NYC airport-trip ML runs on cleaned FHVHV output (no extra download)."

if (-not $Quick -and ($totalBytes / 1GB) -lt $MinInputGb) {
    Write-Warning ('Total FHVHV input is below {0} GB. ETL will fail unless you pass -Drdp.benchmark.min.gb=0' -f $MinInputGb)
}
