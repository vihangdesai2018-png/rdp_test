# rdp-java-uber-ml-cookbook

GB-scale **NYC TLC FHVHV** ETL and **airport → Manhattan trip-duration ML** — **Java only**, powered by [rust-data-processing](https://github.com/scorpio-datalake/rust-data-processing) (RDP) via Maven Central. No Rust install required.

**Repository:** https://github.com/scorpio-datalake/rdp-java-uber-ml-cookbook

Both phases use the **same public NYC Uber/Lyft trip Parquet**.

---

## What this project does

| Phase | Input | RDP API | Output |
|-------|-------|---------|--------|
| **1 — GB benchmark** | `raw/fhvhv/*.parquet` | `rdp_run_pipeline_json` | `processed/fhvhv_clean.parquet` |
| **2 — NYC ML** | `fhvhv_clean.parquet` (Phase 1) | `rdp_run_pipeline_json` | `ml/train/` + `ml/test/` Parquet (optional CSV) |

**Phase 2** filters airport pickups (JFK/LGA/EWR TLC zone IDs) with Manhattan dropoffs, adds trip-duration features, and splits train/test by even/odd `PULocationID`. Label column: **`trip_time`** (seconds).

**Data is not included in this repo.** Download FHVHV Parquet locally (or reuse files already under `data/uber/raw/fhvhv/`).

---

## Quick start (Windows)

### Prerequisites

- **JDK 21**, **Maven 3.9+**
- ~2 GB+ FHVHV Parquet under `data/uber/raw/fhvhv/` for benchmark mode

### Run

```powershell
# ETL only — you already have NY data downloaded
.\scripts\run_uber_etl.ps1 -SkipDownload

# Full run: download until >= 2 GB, then Phase 1 + Phase 2 + benchmark
.\scripts\run_uber_etl.ps1

# Quick smoke test (one month, bypasses 2 GB minimum)
.\scripts\run_uber_etl.ps1 -SkipDownload -Quick

# Schema discovery (raw Parquet + ML SQL preview if fhvhv_clean exists)
.\scripts\discover_uber_schema.ps1

# Optional CSV copies for Phase 2 outputs
.\scripts\run_uber_etl.ps1 -SkipDownload -Csv

# Laptop-friendly: fewer CPU threads, lower process priority, sequential Phase 1 (slower, less RAM)
.\scripts\run_uber_etl.ps1 -SkipDownload -LowImpact
```

### Download FHVHV data

Use [`scripts/download_uber_data.ps1`](scripts/download_uber_data.ps1) when you want to fetch NYC TLC FHVHV Parquet **without** running the ETL. Files land in `data/uber/raw/fhvhv/` (same path Phase 1 reads). Phase 2 ML uses the cleaned output from Phase 1 — **no second download**.

Source: public NYC TLC CloudFront CDN (`fhvhv_tripdata_YYYY-MM.parquet`).

```powershell
# Benchmark mode: download months until >= 2 GB on disk (default)
.\scripts\download_uber_data.ps1

# Custom minimum size
.\scripts\download_uber_data.ps1 -MinInputGb 3

# One month only (~450–500 MB) for smoke tests
.\scripts\download_uber_data.ps1 -Quick

# Specific year / month range
.\scripts\download_uber_data.ps1 -Year 2023 -StartMonth 1 -EndMonth 6
```

Already-downloaded files are skipped (`[skip]`). New files are fetched with resume support.

If total input stays below 2 GB, run ETL with `-Drdp.benchmark.min.gb=0` or use `.\scripts\run_uber_etl.ps1 -SkipDownload -Quick`.

### Scripts (Windows)

| Script | Purpose |
|--------|---------|
| [`scripts/download_java.ps1`](scripts/download_java.ps1) | Install JDK 21 into `.tools/jdk-21` |
| [`scripts/download_uber_data.ps1`](scripts/download_uber_data.ps1) | Download NYC TLC FHVHV Parquet |
| [`scripts/run_uber_etl.ps1`](scripts/run_uber_etl.ps1) | Compile + run `NycUberEtl` |
| [`scripts/discover_uber_schema.ps1`](scripts/discover_uber_schema.ps1) | Schema discovery without full ETL |

---

## Ubuntu / Linux (experimental)

See [`ubuntu/README.md`](ubuntu/README.md). **Not tested on Ubuntu yet.**

```bash
chmod +x scripts/*.sh

# ETL
./scripts/run_uber_etl.sh --skip-download
./scripts/run_uber_etl.sh --skip-download --quick
./scripts/run_uber_etl.sh --skip-download --low-impact
./scripts/discover_uber_schema.sh

# Download only (same data path as Windows)
./scripts/download_uber_data.sh
./scripts/download_uber_data.sh --quick
./scripts/download_uber_data.sh --help
```

Linux ETL uses [`ubuntu/pom.xml`](ubuntu/pom.xml) (`linux-x86_64` native classifier). Shell script details: [`ubuntu/README.md`](ubuntu/README.md).

---

## Project layout

```
data/uber/
  config/           # nyc_zones.json, reference schemas, taxi_zone_lookup.csv
  raw/fhvhv/        # NYC TLC FHVHV Parquet (gitignored — you download)
  processed/        # fhvhv_clean.parquet, nyc_airport_trip_features.parquet
  ml/train|test/    # nyc_trip_duration_train/test.parquet
  benchmark/        # etl_benchmark.md after each run

scripts/            # PowerShell (.ps1) and Linux shell (.sh) helpers
src/main/java/local/rdp/nyuber/
ubuntu/             # Linux pom preset (untested)
pom.xml
```

---

## Maven dependencies

```xml
<dependency>
  <groupId>io.github.scorpio-datalake.rust-data-processing</groupId>
  <artifactId>rust-data-processing-jvm</artifactId>
  <version>0.3.5</version>
</dependency>
<dependency>
  <groupId>io.github.scorpio-datalake.rust-data-processing</groupId>
  <artifactId>rdp-jvm-sys</artifactId>
  <version>0.3.5</version>
  <classifier>windows-x86_64</classifier>
</dependency>
```

JVM flags: `--enable-preview --enable-native-access=ALL-UNNAMED`

---

## License & data

- **FHVHV:** [NYC TLC trip record data](https://www.nyc.gov/site/tlc/about/tlc-trip-record-data.page) (public)
- **RDP:** [rust-data-processing](https://github.com/scorpio-datalake/rust-data-processing)
