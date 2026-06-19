#!/usr/bin/env bash
set -euo pipefail

SKIP_DOWNLOAD=false
QUICK=false
CSV=false
LOW_IMPACT=false
MIN_INPUT_GB=2.0

usage() {
  cat <<EOF
Usage: $(basename "$0") [OPTIONS]

Options:
  --skip-download       Do not download FHVHV Parquet (use existing data)
  --quick               Smoke test: one month download + bypass 2 GB minimum
  --csv                 Also write CSV copies of Phase 2 outputs
  --low-impact          Cap CPU threads, lower priority, sequential Phase 1 (laptop-friendly)
  --min-input-gb GB     Download target when fetching data (default: 2.0)
  -h, --help            Show this help
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --skip-download) SKIP_DOWNLOAD=true; shift ;;
    --quick) QUICK=true; shift ;;
    --csv) CSV=true; shift ;;
    --low-impact) LOW_IMPACT=true; shift ;;
    --min-input-gb) MIN_INPUT_GB="$2"; shift 2 ;;
    -h|--help) usage; exit 0 ;;
    *) echo "Unknown option: $1" >&2; usage >&2; exit 1 ;;
  esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/_linux_env.sh
source "$SCRIPT_DIR/_linux_env.sh"

ensure_java
ensure_mvn

if [[ "$SKIP_DOWNLOAD" == false ]]; then
  dl_args=(--min-input-gb "$MIN_INPUT_GB")
  [[ "$QUICK" == true ]] && dl_args+=(--quick)
  "$SCRIPT_DIR/download_uber_data.sh" "${dl_args[@]}"
fi

if [[ "$LOW_IMPACT" == true ]]; then
  cores="$(nproc 2>/dev/null || sysctl -n hw.ncpu 2>/dev/null || echo 4)"
  threads=$(( cores / 4 ))
  (( threads < 1 )) && threads=1
  export POLARS_MAX_THREADS="$threads"
  export RAYON_NUM_THREADS="$threads"
  echo "Low-impact mode: $threads Polars/Rayon threads, nice +10, sequential Phase 1"
fi

cd "$REPO_ROOT"
cp="$(build_classpath)"

java_args=(
  --enable-preview
  --enable-native-access=ALL-UNNAMED
  -cp "$cp"
)
if [[ "$LOW_IMPACT" == true ]]; then
  java_args+=(-Xmx1024m -Drdp.etl.sequential=true)
fi
[[ "$CSV" == true ]] && java_args+=(-Drdp.output.format=csv)
[[ "$QUICK" == true ]] && java_args+=(-Drdp.benchmark.min.gb=0)
java_args+=(local.rdp.nyuber.NycUberEtl)

if [[ "$LOW_IMPACT" == true ]]; then
  exec nice -n 10 java "${java_args[@]}"
fi

exec java "${java_args[@]}"
