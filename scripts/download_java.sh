#!/usr/bin/env bash
# Downloads Eclipse Temurin JDK 21 into .tools/jdk-21 (Linux/macOS). Idempotent.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
TOOLS="$REPO_ROOT/.tools"
JDK_DIR="$TOOLS/jdk-21"

if [[ -x "$JDK_DIR/bin/java" ]]; then
  echo "JDK 21 already installed at $JDK_DIR"
  "$JDK_DIR/bin/java" -version
  exit 0
fi

if command -v java >/dev/null 2>&1 && java -version 2>&1 | head -1 | grep -qE '"21\.'; then
  echo "JDK 21 found on PATH:"
  java -version
  exit 0
fi

OS="$(uname -s | tr '[:upper:]' '[:lower:]')"
ARCH="$(uname -m)"
case "$ARCH" in
  x86_64) ADOPT_ARCH=x64 ;;
  aarch64|arm64) ADOPT_ARCH=aarch64 ;;
  *)
    echo "Unsupported CPU architecture: $ARCH" >&2
    exit 1
    ;;
esac

case "$OS" in
  linux) ADOPT_OS=linux ;;
  darwin) ADOPT_OS=mac ;;
  *)
    echo "Unsupported OS: $OS (use system JDK 21 or install manually)" >&2
    exit 1
    ;;
esac

mkdir -p "$TOOLS"
TARBALL="$TOOLS/jdk21.tar.gz"
URL="https://api.adoptium.net/v3/binary/latest/21/ga/${ADOPT_OS}/${ADOPT_ARCH}/jdk/hotspot/normal/eclipse?project=jdk"

echo "Downloading Temurin JDK 21 for ${ADOPT_OS}/${ADOPT_ARCH}..."
curl -fsSL --retry 3 -o "$TARBALL" "$URL"
tar -xzf "$TARBALL" -C "$TOOLS"
rm -f "$TARBALL"

EXTRACTED="$(find "$TOOLS" -maxdepth 1 -mindepth 1 -type d -name 'jdk-*' ! -path "$JDK_DIR" | head -1)"
if [[ -z "$EXTRACTED" ]]; then
  echo "Could not find extracted JDK directory under $TOOLS" >&2
  exit 1
fi
rm -rf "$JDK_DIR"
mv "$EXTRACTED" "$JDK_DIR"

export JAVA_HOME="$JDK_DIR"
export PATH="$JDK_DIR/bin:$PATH"
"$JDK_DIR/bin/java" -version
