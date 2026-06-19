# Ubuntu / Linux build (experimental)

This folder provides a Maven POM preset for **Linux x86_64** (`rdp-jvm-sys` classifier `linux-x86_64`).

> **Not tested on Ubuntu yet.** The cookbook was developed and benchmarked on Windows. If you try this on Ubuntu, please report issues upstream or via a GitHub issue.

## Prerequisites

- **curl**
- **Maven 3.9+** (`sudo apt install maven`)
- **JDK 21** on `PATH`, or let [`scripts/download_java.sh`](../scripts/download_java.sh) install Temurin 21 under `.tools/jdk-21`

Make scripts executable once:

```bash
chmod +x scripts/*.sh
```

## Quick start

Run from the **repository root**:

```bash
# ETL only — you already have FHVHV Parquet under data/uber/raw/fhvhv/
./scripts/run_uber_etl.sh --skip-download

# Full run: download until >= 2 GB, then Phase 1 + Phase 2 + benchmark
./scripts/run_uber_etl.sh

# Quick smoke test (one month, bypasses 2 GB minimum)
./scripts/run_uber_etl.sh --skip-download --quick

# Laptop-friendly (fewer threads, lower priority, sequential Phase 1)
./scripts/run_uber_etl.sh --skip-download --low-impact

# Schema discovery (raw Parquet + ML SQL preview if fhvhv_clean exists)
./scripts/discover_uber_schema.sh

# Optional CSV copies for Phase 2 outputs
./scripts/run_uber_etl.sh --skip-download --csv
```

## Download FHVHV data

Use [`scripts/download_uber_data.sh`](../scripts/download_uber_data.sh) when you want to fetch NYC TLC FHVHV Parquet **without** running the ETL. Files land in `data/uber/raw/fhvhv/` (same path Phase 1 reads). Phase 2 ML uses the cleaned output from Phase 1 — **no second download**.

Source: public NYC TLC CloudFront CDN (`fhvhv_tripdata_YYYY-MM.parquet`).

```bash
# Benchmark mode: download months until >= 2 GB on disk (default)
./scripts/download_uber_data.sh

# Custom minimum size
./scripts/download_uber_data.sh --min-input-gb 3

# One month only (~450–500 MB) for smoke tests
./scripts/download_uber_data.sh --quick

# Specific year / month range
./scripts/download_uber_data.sh --year 2023 --start-month 1 --end-month 6

# All options
./scripts/download_uber_data.sh --help
```

Already-downloaded files are skipped (`[skip]`). New files are fetched with resume support (`curl -C -`).

If total input stays below 2 GB, run ETL with `-Drdp.benchmark.min.gb=0` or use `./scripts/run_uber_etl.sh --quick`.

## Shell scripts (parity with Windows `.ps1`)

| Script | Purpose |
|--------|---------|
| [`scripts/download_java.sh`](../scripts/download_java.sh) | Install Temurin JDK 21 into `.tools/jdk-21` |
| [`scripts/download_uber_data.sh`](../scripts/download_uber_data.sh) | Download NYC TLC FHVHV Parquet |
| [`scripts/run_uber_etl.sh`](../scripts/run_uber_etl.sh) | Compile + run `NycUberEtl` via `ubuntu/pom.xml` |
| [`scripts/discover_uber_schema.sh`](../scripts/discover_uber_schema.sh) | Schema discovery without full ETL |

Linux ETL uses **`ubuntu/pom.xml`** (native classifier `linux-x86_64`). On **macOS**, `download_java.sh` also works; set `rdp.jvm.native.classifier` to `osx-aarch64` or `osx-x86_64` in `ubuntu/pom.xml` as needed.

## Manual compile and run

```bash
export JAVA_TOOL_OPTIONS='--enable-preview --enable-native-access=ALL-UNNAMED'

mvn -f ubuntu/pom.xml -q compile dependency:build-classpath -Dmdep.outputFile=target/classpath.txt

cp="target/classes:$(tr -d '\r\n' < target/classpath.txt)"
java --enable-preview --enable-native-access=ALL-UNNAMED -cp "$cp" local.rdp.nyuber.NycUberEtl
```

## Alternative

Copy `rdp.jvm.native.classifier` from `ubuntu/pom.xml` into the root `pom.xml` if you prefer a single POM on Linux.

See [Native classifier packaging](https://github.com/scorpio-datalake/rust-data-processing/blob/main/docs/java/NATIVE_ARTIFACT_PACKAGING.md) for other platforms (`osx-aarch64`, etc.).
