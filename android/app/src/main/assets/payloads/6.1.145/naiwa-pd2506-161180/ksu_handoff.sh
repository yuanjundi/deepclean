#!/system/bin/sh
# 奶蛙提权 · 6.1.145 链的 KSU 交接
#
# 用法: sh naiwa_ksu_handoff.sh [package]
#   package  空 = 自动探测所有已安装的 KSU 系管理器
#
# 前提: 本脚本必须由 **已经是 uid=0 + 全 caps** 的进程启动
#       （假 cred 已经给了 CAP_SYS_MODULE）。
#
# 交接流程要点，v2 加了三处修正:
#   ① su_works() 不能只看 uid=0 —— 我们本身已经 uid=0，su 不存在也会「成功」。
#      改成必须拿到 `context=u:r:ksu:s0` 才算真交接。
#   ② 每个候选管理器都试，不因为第一个返回 rc=0 就停 ——
#      late-load 静默失败（rc=0 无输出、模块没出现）是最常见的情况。
#   ③ 加 /data/adb 711、sig_enforce、ksud.ko 落盘等诊断，
#      失败时能看出卡在哪一步。

set -u
PKG="${1:-}"
TAG="[ksu]"
BINDIR=/data/adb/ksu/bin

say() { echo "$TAG $*"; }

KNOWN="me.weishu.kernelsu com.sukisu.ultra com.sukisu.nova org.bakasu.bakasu \
com.sevenk.core com.sevenkimimasy.love io.github.resukisu.resukisu"

apk_of() {
    p=$1
    a=""
    for d in /data/app/*/"$p"-*/; do
        [ -d "$d" ] || continue
        a=$(ls "$d"/*.apk 2>/dev/null | head -n 1)
        [ -n "$a" ] && break
    done
    if [ -z "$a" ]; then
        a=$(pm path "$p" 2>/dev/null | sed -n 's/^package://p' | head -n 1)
    fi
    printf '%s' "$a"
}

installed() { [ -n "$(apk_of "$1")" ]; }

find_fresh_ksud() {
    p=$1
    apk=$(apk_of "$p")
    [ -n "$apk" ] || return 0
    libdir=$(dirname "$apk")/lib/arm64
    [ -d "$libdir" ] || libdir=$(dirname "$apk")/lib/arm64-v8a
    stage="$BINDIR/ksud-h$$"
    mkdir -p "$BINDIR" 2>/dev/null
    list=""
    for f in "$libdir/libksud.so" "$libdir/libksuinit.so" "$libdir"/*.so; do
        [ -f "$f" ] || continue
        sz=$(wc -c < "$f" 2>/dev/null || echo 0)
        [ "$sz" -gt 100000 ] && list="$list $f"
    done
    for f in $list; do
        cp -f "$f" "$stage.$p" 2>/dev/null || continue
        chmod 755 "$stage.$p" 2>/dev/null
        ver=$(timeout 5 "$stage.$p" --version 2>&1 | head -n 2 | tr '\n' ' ')
        case "$ver" in
        *ksud*|*uapi*|*KernelSU*|*SukiSU*|*sukisu*)
            printf '%s' "$stage.$p"
            return 0
            ;;
        esac
        rm -f "$stage.$p"
    done
    rm -f "$stage.$p"
    return 0
}

ksu_live() {
    grep -qiE '^(kernelsu|ksu|sukisu|suki)' /proc/modules 2>/dev/null && return 0
    [ -d /sys/module/kernelsu ] && return 0
    [ -d /sys/module/ksu ] && return 0
    return 1
}

# ⚠️ 关键修正：不能用 `su -c id | grep uid=0` 判断。
# 本进程已经是 uid=0（假 cred），su 二进制不存在时 shell 会直接
# 用继承的 uid 执行 id，输出照样是 uid=0 —— 纯假阳性。
# 必须看 SELinux 上下文：真交接拿到的是 u:r:ksu:s0，
# 没交接的话是 u:r:shell:s0 或 u:r:untrusted_app:s0。
su_works() {
    for s in /data/adb/ksu/bin/su /system/bin/su /system/xbin/su; do
        [ -x "$s" ] || continue
        out=$(timeout 4 "$s" -c 'id; cat /proc/self/attr/current' 2>/dev/null)
        case "$out" in
        *u:r:ksu:s0*) return 0 ;;
        esac
    done
    return 1
}

# 只判断模块是否真的进了内核
module_live() {
    grep -qiE '^(kernelsu|ksu|sukisu|suki)' /proc/modules 2>/dev/null && return 0
    for d in /sys/module/kernelsu /sys/module/ksu /sys/module/sukisu; do
        [ -d "$d" ] && return 0
    done
    return 1
}

late_one() {
    bin=$1
    shift
    out=$(timeout 180 "$bin" late-load "$@" 2>&1)
    rc=$?
    if [ -n "$out" ]; then
        printf '%s\n' "$out" | sed 's/^/[ksu]   /'
    else
        say "  late-load($*) rc=$rc (empty output)"
    fi
    return $rc
}

# ---------------------------------------------------------------- ko 捕获
# ksud late-load 的流程是「解压内嵌 KO 到 /data/adb/ksud.ko → init_module
# → 删掉」。在 kptr_restrict=2 的内核上它会在 init_module 前静默失败，
# 但**解压那一步是成功的**，文件会短暂存在。
#
# 所以起一个高频监控：一看到文件就复制到 /data/local/tmp/ksu-captured.ko。
# 有了原始 KO 就能自己改符号表 + finit_module，完全绕开 ksud。
CAPTURE_OUT=/data/local/tmp/ksu-captured.ko
CAPTURE_LOG=/data/local/tmp/ksu-capture.log
capture_start() {
    rm -f "$CAPTURE_OUT"
    (
        i=0
        while [ $i -lt 400 ]; do
            for f in /data/adb/ksud.ko /data/local/tmp/ksu.ko /data/adb/ksu/ksud.ko; do
                if [ -f "$f" ]; then
                    sz=$(wc -c < "$f" 2>/dev/null || echo 0)
                    if [ "$sz" -gt 50000 ]; then
                        cp -f "$f" "$CAPTURE_OUT" 2>/dev/null && {
                            echo "captured $f ($sz B) -> $CAPTURE_OUT" > "$CAPTURE_LOG"
                            exit 0
                        }
                    fi
                fi
            done
            i=$((i+1))
            usleep 25000 2>/dev/null || sleep 0.025
        done
        echo "no ko observed in 10s" > "$CAPTURE_LOG"
    ) &
    CAPTURE_PID=$!
}

capture_report() {
    [ -n "${CAPTURE_PID:-}" ] && kill "$CAPTURE_PID" 2>/dev/null
    if [ -f "$CAPTURE_LOG" ]; then
        say "capture: $(cat "$CAPTURE_LOG")"
    fi
    if [ -f "$CAPTURE_OUT" ]; then
        say "capture: ko=$(wc -c < "$CAPTURE_OUT")B at $CAPTURE_OUT"
        # 存一份到 App 能取到的位置
        cp -f "$CAPTURE_OUT" /data/local/tmp/naiwa/ksu-captured.ko 2>/dev/null
    fi
}

# ---------------------------------------------------------------- 前置诊断
say "==== env ===="
say "uid=$(id -u) euid=$(id -ur) ctx=$(cat /proc/self/attr/current 2>/dev/null)"
say "selinux=$(getenforce 2>/dev/null) kptr=$(cat /proc/sys/kernel/kptr_restrict 2>/dev/null)"
say "sig_enforce=$(cat /sys/module/module/parameters/sig_enforce 2>/dev/null || echo '?')"
say "modules_disabled=$(cat /proc/sys/kernel/modules_disabled 2>/dev/null || echo '?')"

# kptr_restrict 应该已经被载荷在内核内存里清零了（timer98260.c 的
# kptr 阶段）。这里只做只读检查 —— 写 /proc/sys 在 u:r:kernel:s0 下会 EPERM，
# 那条路已经试过（日志 [ksu] kptr_restrict: 2 -> 2）。
KP=$(cat /proc/sys/kernel/kptr_restrict 2>/dev/null || echo '?')
PP=$(cat /proc/sys/kernel/perf_event_paranoid 2>/dev/null || echo '?')
BPF=$(cat /proc/sys/kernel/unprivileged_bpf_disabled 2>/dev/null || echo '?')
say "kptr_restrict=$KP  perf_event_paranoid=$PP  unpriv_bpf_disabled=$BPF"
if [ "$KP" = "0" ] && [ "$PP" -le 1 ] 2>/dev/null; then
    say "  -> 两个 sysctl 都已清零，kallsyms 应该可读"
else
    say "  !! kallsyms_show_value 会走 fallthrough 到 security_capable"
    # 再试一次 sysctl（有些域允许写，试一下不吃亏）
    echo 0 > /proc/sys/kernel/kptr_restrict 2>/dev/null
    echo 0 > /proc/sys/kernel/perf_event_paranoid 2>/dev/null
    say "  sysctl retry: kptr=$(cat /proc/sys/kernel/kptr_restrict 2>/dev/null) perf=$(cat /proc/sys/kernel/perf_event_paranoid 2>/dev/null)"
fi
# 证明 kallsyms 真的可读（_text 必须是非零地址）
if [ -r /proc/kallsyms ]; then
    KS_LINE=$(grep -m1 ' T _text$' /proc/kallsyms 2>/dev/null)
    say "kallsyms _text: ${KS_LINE:-（空/被屏蔽）}"
    # 抽三个还必须存在的符号，验证整体可读性
    for s in _stext _etext commit_creds; do
        say "  kallsyms $s: $(grep -m1 " $s\$" /proc/kallsyms 2>/dev/null | cut -d' ' -f1)"
    done
fi

# /data/adb 权限：实测教训 —— 0700 会让 mksh 的 access(2) 在
# execve 前返回 EACCES，su 就永远搜不到。改成 711。
if [ -d /data/adb ]; then
    say "data_adb before: $(ls -ld /data/adb 2>/dev/null)"
    chmod 711 /data/adb 2>/dev/null
    say "data_adb after:  $(ls -ld /data/adb 2>/dev/null)"
fi

# 停厂商反 root HAL
for svc in riskdetect oplus_secure_guard_new bsp_security; do
    if [ "$(getprop init.svc.$svc 2>/dev/null)" = "running" ]; then
        timeout 10 stop $svc 2>/dev/null
        say "$svc: stopped"
    fi
done

if module_live; then
    say "KernelSU already live"
    grep -iE '^(kernelsu|ksu|sukisu|suki)' /proc/modules 2>/dev/null | sed 's/^/[ksu]   /'
fi

# ---------------------------------------------------------------- 候选链
CANDS=""
if [ -n "$PKG" ] && installed "$PKG"; then
    CANDS="$PKG"
fi
for p in $KNOWN; do
    [ "$p" = "$PKG" ] && continue
    installed "$p" && CANDS="$CANDS $p"
done

KERNEL=$(uname -r 2>/dev/null)
case "$KERNEL" in
6.1.*) KMI="android14-6.1" ;;
6.6.*) KMI="android15-6.6" ;;
6.12.*) KMI="android16-6.12" ;;
*) KMI="" ;;
esac
say "kernel=$KERNEL kmi=${KMI:-auto}"
say "candidates:${CANDS:- (none)}"

# ---------------------------------------------------------------- 主循环
# 每个候选都完整试一遍 late-load + install + 验证，
# 不是「第一个 rc=0 就收工」—— 静默失败太常见。
OK=0
PKG_OK=""
capture_start
for p in $CANDS; do
    module_live && { OK=1; PKG_OK=$p; break; }

    apk=$(apk_of "$p")
    [ -n "$apk" ] || continue
    say "---- candidate: $p ----"
    KS=$(find_fresh_ksud "$p")
    if [ -z "$KS" ]; then
        say "  no usable ksud inside $p; skipping"
        continue
    fi
    say "  ksud: $KS"
    say "  version: $(timeout 5 "$KS" --version 2>&1 | head -n 1)"

    # 四级降级，每级都检查模块是否真的出现
    for args in \
        "--allow-shell --kmi $KMI --package-name $p" \
        "--allow-shell --package-name $p" \
        "--allow-shell --kmi $KMI" \
        "--allow-shell"
    do
        module_live && break
        late_one "$KS" $args
        sleep 1
    done

    # ko 是否落盘 / 是否有残留
    for f in /data/adb/ksud.ko /data/local/tmp/ksu.ko; do
        [ -f "$f" ] && say "  ko file: $f $(ls -l "$f" 2>/dev/null | awk '{print $5}')B"
    done

    if ! module_live; then
        say "  module still absent after late-load"
        continue
    fi

    if su_works; then
        OK=1
        PKG_OK=$p
        say "  su already usable; skip ksud install"
        break
    fi
    say "  module live; running install"
    out=$(timeout 180 "$KS" install 2>&1)
    rc=$?
    [ -n "$out" ] && printf '%s\n' "$out" | sed 's/^/[ksu]   /'
    say "  install rc=$rc"
    sleep 2

    if su_works; then
        OK=1
        PKG_OK=$p
        break
    fi
done

# ---------------------------------------------------------------- 兜底
if [ "$OK" != "1" ] && ! module_live; then
    for c in /data/adb/ksu/bin/ksud /data/adb/ksud; do
        [ -x "$c" ] || continue
        say "---- fallback ksud: $c ----"
        late_one "$c" --allow-shell ${KMI:+--kmi "$KMI"}
        sleep 1
        module_live && break
    done
    if module_live && ! su_works; then
        for c in /data/adb/ksu/bin/ksud /data/adb/ksud; do
            [ -x "$c" ] || continue
            timeout 120 "$c" install 2>&1 | sed 's/^/[ksu]   /'
            break
        done
        sleep 2
    fi
fi

# ---------------------------------------------------------------- 结论
capture_report
say "==== verdict ===="
say "modules:"
grep -iE '^(kernelsu|ksu|sukisu|suki)' /proc/modules 2>/dev/null | sed 's/^/[ksu]   /'
for d in /sys/module/kernelsu /sys/module/ksu /sys/module/sukisu; do
    [ -d "$d" ] && say "  sysfs: $d"
done
say "su:"
for s in /data/adb/ksu/bin/su /system/bin/su $(command -v su 2>/dev/null); do
    [ -x "$s" ] || continue
    say "  $s -> $(timeout 8 "$s" -c 'id' 2>&1 | head -n 1)"
    say "    ctx: $(timeout 8 "$s" -c 'cat /proc/self/attr/current' 2>&1 | head -n 1)"
    break
done

if su_works; then
    say "handoff OK (${PKG_OK:-$pkg})"
    rm -f "$BINDIR"/ksud-h* 2>/dev/null
    exit 0
elif module_live; then
    say "handoff PARTIAL: KSU module live, su not usable yet"
    say "  (open the manager; its 越狱模式 page installs the userspace)"
    exit 6
else
    say "handoff UNCONFIRMED: no live KernelSU found"
    say "  dmesg (module/signature):"
    dmesg 2>/dev/null | grep -iE 'module|sig_enforce|signature|kernelsu|reject|denied' | tail -n 12 | sed 's/^/[ksu]   /'
    exit 7
fi
