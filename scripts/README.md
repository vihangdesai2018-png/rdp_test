# Scripts (Windows PowerShell)

Run from the repository root:

```powershell
.\scripts\run_uber_etl.ps1 -SkipDownload    # Phase 1 + 2 if FHVHV already downloaded
.\scripts\run_uber_etl.ps1 -SkipDownload -LowImpact  # same, but laptop-friendly (slower)
.\scripts\download_uber_data.ps1            # FHVHV only (Phase 2 uses Phase 1 output)
.\scripts\discover_uber_schema.ps1
.\scripts\discover_uber_schema.ps1 -MlOnly  # ML SQL preview only (needs fhvhv_clean.parquet)
```

Raw Parquet goes in `data/uber/raw/fhvhv/` (gitignored). Config templates are under `data/uber/config/`.
