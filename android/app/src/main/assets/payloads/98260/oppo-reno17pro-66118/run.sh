#!/system/bin/sh
# CVE-2026-98260 (POSIX CPU timer UAF) for OPPO Reno17 Pro.
# Source: https://github.com/CYB3R0ID694/Shark-Moto
set -u
DIR="$(cd "$(dirname "$0")" && pwd)"
export PYB110_DIR="$DIR"
export PYB110_KMI="android15-6.6"
export PYB110_DYNAMIC_PROFILE=1
export PYB110_PROFILE_ENGINE="CVE66118"
export PYB110_TIMER_SITE="0xffffffc0801a6548"
export PYB110_TIMER_LOW21="0x1a6548"
export PYB110_COPY_LOW21="0x0acdb0"
export PYB110_SELINUX_STATE="0xffffffc08239c620"
export PYB110_PANIC_ON_WARN="0xffffffc08214b2cc"
export PYB110_ROOT_USER="0xffffffc08216f830"
export PYB110_INIT_USER_NS="0xffffffc08216f5a0"
export PYB110_INIT_UCOUNTS="0xffffffc082171300"
export PYB110_INIT_GROUPS="0xffffffc082170d90"
export PYB110_SITE_MASK="0xffff"
export PYB110_MANAGER="kernelsu"
case "${NAIWA_ROOT_MANAGER_ID:-kernelsu}" in
    *suki*) PYB110_MANAGER="sukisu" ;;
esac
export PYB110_MANAGER_PKG="${NAIWA_ROOT_MANAGER_PACKAGE:-me.weishu.kernelsu}"
export PYB110_LATE_LOAD=1
export PYB110_GATE=0
export PYB110_UNLOAD_GUARD=0
export PYB110_DISABLE_ANTIROOT=0
export PYB110_SUSFS=0
export PYB110_VFS=0
export PYB110_CHASE=0
export PYB110_UNIVERSAL=0
export PYB110_SAFE_MODE=0
echo "[98260] engine=CVE66118 dir=$DIR manager=$PYB110_MANAGER pkg=$PYB110_MANAGER_PKG"
exec "$DIR/libk66118.so" run
