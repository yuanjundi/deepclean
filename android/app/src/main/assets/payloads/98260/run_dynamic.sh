#!/system/bin/sh
# CVE-2026-98260 dynamic profile runner (addresses come from the parsed boot profile).
set -u
DIR="$(cd "$(dirname "$0")" && pwd)"
export PYB110_DIR="$DIR"
exec "$DIR/libk.so" run
