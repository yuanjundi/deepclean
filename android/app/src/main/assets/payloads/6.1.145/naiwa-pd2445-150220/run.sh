#!/system/bin/sh
# Built-in 6.1.145 payload launcher. The payload bytes are gzip-compressed
# (payload.bin) to keep the APK small; the handoff script is the naiwa one
# from the payload package (not the ic-timer-lpe one).
set -u
DIR="${NAIWA_PAYLOAD_DIR:-$(pwd)}"
cd "$DIR" || exit 1
if [ ! -f "$DIR/payload.bin" ]; then
    echo "[naiwa] missing payload.bin"
    exit 1
fi
if ! gzip -dc "$DIR/payload.bin" > "$DIR/exploit" 2>/dev/null; then
    echo "[naiwa] gzip decompress failed"
    exit 1
fi
chmod 755 "$DIR/exploit" 2>/dev/null
mkdir -p /data/local/tmp/naiwa 2>/dev/null
PKG="${NAIWA_ROOT_MANAGER_PACKAGE:-me.weishu.kernelsu}"
export PATH=/system/bin:/system/xbin:/sbin
export IC_EXEC_PAYLOAD=1
export PAYLOAD_CMD="sh '$DIR/ksu_handoff.sh' '$PKG'"
exec "$DIR/exploit" ksu
