#!/usr/bin/env bash
# Discover Uber FHVHV schemas without running the full ETL.
set -euo pipefail

ML_ONLY=false

usage() {
  cat <<EOF
Usage: $(basename "$0") [OPTIONS]

Options:
  --ml-only   Only discover schema from fhvhv_clean.parquet (if present)
  -h, --help  Show this help
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --ml-only) ML_ONLY=true; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "Unknown option: $1" >&2; usage >&2; exit 1 ;;
  esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/_linux_env.sh
source "$SCRIPT_DIR/_linux_env.sh"

ensure_java
ensure_mvn

cd "$REPO_ROOT"
cp="$(build_classpath)"

java_args=(
  --enable-preview
  --enable-native-access=ALL-UNNAMED
  -cp "$cp"
  local.rdp.nyuber.SchemaDiscoveryTool
)
[[ "$ML_ONLY" == true ]] && java_args+=(--ml-only)

exec java "${java_args[@]}"
