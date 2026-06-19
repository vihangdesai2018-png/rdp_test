#!/usr/bin/env bash
# Downloads NYC TLC FHVHV Parquet (Uber/Lyft for-hire trips) from the public CloudFront CDN.
# Phase 2 ML uses the same FHVHV data after Phase 1 clean — no separate dataset required.
set -euo pipefail

YEAR=2023
START_MONTH=1
END_MONTH=12
MIN_INPUT_GB=2.0
QUICK=false

usage() {
  cat <<EOF
Usage: $(basename "$0") [OPTIONS]

Options:
  --year YEAR           Trip data year (default: 2023)
  --start-month N       First month to fetch (default: 1)
  --end-month N         Last month to fetch (default: 12)
  --min-input-gb GB     Stop once this much data is on disk (default: 2.0)
  --quick               Download one month only (~450–500 MB)
  -h, --help            Show this help
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --year) YEAR="$2"; shift 2 ;;
    --start-month) START_MONTH="$2"; shift 2 ;;
    --end-month) END_MONTH="$2"; shift 2 ;;
    --min-input-gb) MIN_INPUT_GB="$2"; shift 2 ;;
    --quick) QUICK=true; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "Unknown option: $1" >&2; usage >&2; exit 1 ;;
  esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
DEST="$REPO_ROOT/data/uber/raw/fhvhv"
BASE_URL="https://d37ci6vzurychx.cloudfront.net/trip-data"

file_size() {
  local f="$1"
  if stat -c '%s' "$f" >/dev/null 2>&1; then
    stat -c '%s' "$f"
  else
    stat -f '%z' "$f"
  fi
}

mkdir -p "$DEST"

if [[ "$QUICK" == true ]]; then
  START_MONTH=1
  END_MONTH=1
  echo "Quick mode: downloading 1 month only (~450-500 MB)."
  printf '  Benchmark ETL requires >= %s GB - omit --quick for production runs.\n' "$MIN_INPUT_GB"
  echo "  Or run ETL with: -Drdp.benchmark.min.gb=0"
else
  printf 'Benchmark mode: downloading until >= %s GB FHVHV input (max %s months of %s).\n' \
    "$MIN_INPUT_GB" "$END_MONTH" "$YEAR"
fi

total_bytes=0
min_bytes="$(awk -v g="$MIN_INPUT_GB" 'BEGIN { printf "%.0f", g * 1073741824 }')"

for ((m = START_MONTH; m <= END_MONTH; m++)); do
  month="$(printf '%02d' "$m")"
  file="fhvhv_tripdata_${YEAR}-${month}.parquet"
  url="${BASE_URL}/${file}"
  out="${DEST}/${file}"

  if [[ -f "$out" ]]; then
    size="$(file_size "$out")"
    total_bytes=$((total_bytes + size))
    printf '[skip] %s (%.2f GB)\n' "$file" "$(awk -v s="$size" 'BEGIN { printf "%.2f", s / 1073741824 }')"
  else
    echo "[download] $url"
    curl -fsSL --retry 3 -C - -o "$out" "$url"
    size="$(file_size "$out")"
    total_bytes=$((total_bytes + size))
    printf '         saved %.1f MB\n' "$(awk -v s="$size" 'BEGIN { printf "%.1f", s / 1048576 }')"
  fi

  if [[ "$QUICK" == false && "$total_bytes" -ge "$min_bytes" ]]; then
    echo ""
    printf 'Reached benchmark minimum: %.2f GB (target %s GB).\n' \
      "$(awk -v s="$total_bytes" 'BEGIN { printf "%.2f", s / 1073741824 }')" "$MIN_INPUT_GB"
    break
  fi
done

echo ""
printf 'FHVHV total on disk: %.2f GB\n' \
  "$(awk -v s="$total_bytes" 'BEGIN { printf "%.2f", s / 1073741824 }')"
echo "Phase 2 NYC airport-trip ML runs on cleaned FHVHV output (no extra download)."

if [[ "$QUICK" == false && "$total_bytes" -lt "$min_bytes" ]]; then
  printf 'WARNING: Total FHVHV input is below %s GB. ETL will fail unless you pass -Drdp.benchmark.min.gb=0\n' \
    "$MIN_INPUT_GB" >&2
fi
