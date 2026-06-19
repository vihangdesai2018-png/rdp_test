# Shared setup for Linux/Ubuntu shell scripts. Source from other scripts — do not run directly.
set -euo pipefail

LINUX_SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$LINUX_SCRIPT_DIR/.." && pwd)"
UBUNTU_POM="$REPO_ROOT/ubuntu/pom.xml"
TOOLS="$REPO_ROOT/.tools"
JDK_DIR="$TOOLS/jdk-21"

ensure_java() {
  if [[ -x "$JDK_DIR/bin/java" ]]; then
    export JAVA_HOME="$JDK_DIR"
    export PATH="$JDK_DIR/bin:$PATH"
    return 0
  fi
  if command -v java >/dev/null 2>&1; then
    if java -version 2>&1 | head -1 | grep -qE '"21\.'; then
      return 0
    fi
  fi
  "$LINUX_SCRIPT_DIR/download_java.sh"
  export JAVA_HOME="$JDK_DIR"
  export PATH="$JDK_DIR/bin:$PATH"
}

ensure_mvn() {
  if ! command -v mvn >/dev/null 2>&1; then
    echo "Maven 3.9+ is required. Install with: sudo apt install maven" >&2
    exit 1
  fi
}

build_classpath() {
  cd "$REPO_ROOT"
  mvn -f "$UBUNTU_POM" -q compile dependency:build-classpath -Dmdep.outputFile=target/classpath.txt
  tr -d '\r\n' < target/classpath.txt | sed 's/^/target\/classes:/'
}
