#!/system/bin/sh
# =====================================================================
# 深度清理 DeepClean · Root 模块核心脚本（Magisk / KernelSU / APatch）
#
# 用法: deepclean [all|cache|junk|boost|status|log|config|webui|action|help]
#
# 安全红线（硬编码，不随配置改变）:
#   * 只删除 cache / code_cache 目录「内容」、浏览器/WebView 缓存子目录
#     （Cache / Code Cache / GPUCache / CacheStorage 等，不含 Cookies / Local Storage / IndexedDB）
#   * 系统目录只处理白名单（ANR、tombstone、dropbox、/data/local/tmp、OTA 残留、/data/log、
#     /cache、heapdump、最近任务快照、bugreports、包解析缓存、进程统计、厂商日志）
#   * 绝不触碰 shared_prefs / databases / files / no_backup 等应用数据、聊天记录、登录信息
#   * /data/local/tmp 中 *shizuku* 文件保留；受保护存储目录（Android/tencent/DCIM/Pictures/
#     Movies/Music/Documents/Download）不做全盘扫描
#
# 测试钩子（仅用于沙盒验证，正常使用不要设置）:
#   DC_TEST_PREFIX   所有清理路径加此前缀
#   DC_TEST_PACKAGES 覆盖包列表
#   DC_DATA          运行数据目录（默认 /data/adb/deepclean）
# =====================================================================

MODDIR=${MODDIR:-/data/adb/modules/deepclean}
DATA=${DC_DATA:-/data/adb/deepclean}
P=${DC_TEST_PREFIX:-}
CFG="$DATA/config.conf"
LAST="$DATA/last_run.log"
HIST="$DATA/history.log"
VER="1.1.0"
SD="$P/sdcard"

# ---------------- 默认配置 ----------------
RUN_ON_BOOT=1
DAILY_CLEAN=0
CLEAN_HOUR=4
BOOT_DELAY=45
DEEP_MODE=0
CLEAN_CODE_CACHE=0
CLEAN_DOWNLOAD_APK=0
CLEAN_ORPHAN_EXT=0
CLEAN_TRASH=0
FORCE_STOP=1
DROP_CACHES=1
WHITELIST_EXTRA=""

load_config() {
  [ -f "$CFG" ] || return 0
  while IFS='=' read -r _k _v; do
    case "$_k" in
      RUN_ON_BOOT|DAILY_CLEAN|DEEP_MODE|CLEAN_CODE_CACHE|CLEAN_DOWNLOAD_APK|CLEAN_ORPHAN_EXT|CLEAN_TRASH|FORCE_STOP|DROP_CACHES)
        case "$_v" in 0|1) eval "$_k=\$_v" ;; esac ;;
      CLEAN_HOUR)
        case "$_v" in [0-9]|1[0-9]|2[0-3]) CLEAN_HOUR=$_v ;; esac ;;
      BOOT_DELAY)
        case "$_v" in ''|*[!0-9]*) ;; *) [ "$_v" -le 600 ] && BOOT_DELAY=$_v ;; esac ;;
      WHITELIST_EXTRA) WHITELIST_EXTRA=$_v ;;
    esac
  done < "$CFG"
}

save_config() {
  mkdir -p "$DATA"
  {
    echo "RUN_ON_BOOT=$RUN_ON_BOOT"
    echo "DAILY_CLEAN=$DAILY_CLEAN"
    echo "CLEAN_HOUR=$CLEAN_HOUR"
    echo "BOOT_DELAY=$BOOT_DELAY"
    echo "DEEP_MODE=$DEEP_MODE"
    echo "CLEAN_CODE_CACHE=$CLEAN_CODE_CACHE"
    echo "CLEAN_DOWNLOAD_APK=$CLEAN_DOWNLOAD_APK"
    echo "CLEAN_ORPHAN_EXT=$CLEAN_ORPHAN_EXT"
    echo "CLEAN_TRASH=$CLEAN_TRASH"
    echo "FORCE_STOP=$FORCE_STOP"
    echo "DROP_CACHES=$DROP_CACHES"
    echo "WHITELIST_EXTRA=$WHITELIST_EXTRA"
  } > "$CFG"
}

# ---------------- 基础工具 ----------------
# 注意：mksh 的 $(( )) 是 32 位有符号运算，不能直接 _n*100（超过约 20GB 会溢出），
# 这里先除后取余，保证任意大小都不溢出。
fmt_kb() {
  _n=${1:-0}
  case "$_n" in ''|*[!0-9]*) _n=0 ;; esac
  if [ "$_n" -lt 1024 ]; then
    echo "${_n} KB"
  elif [ "$_n" -lt 1048576 ]; then
    _i=$((_n / 1024)); _f=$(( (_n % 1024) * 10 / 1024 ))
    echo "${_i}.${_f} MB"
  elif [ "$_n" -lt 1073741824 ]; then
    _i=$((_n / 1048576)); _f=$(( (_n % 1048576) * 100 / 1048576 ))
    printf '%d.%02d GB\n' "$_i" "$_f"
  else
    _gb=$((_n / 1048576)); _i=$((_gb / 1024)); _f=$(( (_gb % 1024) * 100 / 1024 ))
    printf '%d.%02d TB\n' "$_i" "$_f"
  fi
}

mem_get() {
  while read -r _k _v _r; do
    case "$_k" in "$1:") echo "$_v"; return ;; esac
  done < /proc/meminfo 2>/dev/null
}

disk_total_kb() {
  df -k /data 2>/dev/null | tail -n 1 | while read -r _fs _t _u _a _r; do echo "$_t"; done
}

disk_avail_kb() {
  df -k /data 2>/dev/null | tail -n 1 | while read -r _fs _t _u _a _r; do echo "$_a"; done
}

dir_kb() {
  [ -d "$1" ] && du -sk "$1" 2>/dev/null | cut -f1
}

# 只删目录内容，保留目录本身
wipe_dir() {
  [ -d "$1" ] || return 0
  rm -rf "$1"/* "$1"/.[!.]* "$1"/..?* 2>/dev/null
}

# 只删目录内容，保留匹配 $2 名字的条目（如 *shizuku*）
wipe_dir_excl() {
  [ -d "$1" ] || return 0
  find "$1" -mindepth 1 -maxdepth 1 ! -name "$2" -exec rm -rf {} + 2>/dev/null
}

# 浏览器 / WebView 缓存子目录（不触碰 Cookies / Login Data / Local Storage / IndexedDB / Network）
wipe_browser_cache() {
  [ -d "$1" ] || return 0
  find "$1" -maxdepth 5 -type d \( -name Cache -o -name 'Code Cache' -o -name GPUCache -o -name DawnCache -o -name DawnGraphiteCache -o -name DawnWebGPUCache -o -name CacheStorage -o -name ScriptCache -o -name 'HTTP Cache' \) -prune -exec rm -rf {} + 2>/dev/null
}

list_installed() {
  if [ -n "$DC_TEST_PACKAGES" ]; then echo "$DC_TEST_PACKAGES"; return 0; fi
  pm list packages 2>/dev/null | sed 's/^package://' | tr -d '\r'
}

list_all_incl_uninstalled() {
  if [ -n "$DC_TEST_PACKAGES" ]; then echo "$DC_TEST_PACKAGES"; return 0; fi
  pm list packages -u 2>/dev/null | sed 's/^package://' | tr -d '\r'
}

# ---------------- 应用缓存 ----------------
do_cache() {
  CC_KB=0; CC_APPS=0; CC_TRIM=0
  _code=$CLEAN_CODE_CACHE
  [ "$DEEP_MODE" = "1" ] && _code=1
  for _pk in $(list_installed); do
    _hit=0
    for _d in "$P/data/user/0/$_pk/cache" "$P/data/user_de/0/$_pk/cache" "$P/data/media/0/Android/data/$_pk/cache"; do
      [ -d "$_d" ] || continue
      _k=$(dir_kb "$_d"); [ -z "$_k" ] && _k=0
      CC_KB=$((CC_KB + _k))
      wipe_dir "$_d"
      _hit=1
    done
    if [ "$_code" = "1" ]; then
      for _d in "$P/data/user/0/$_pk/code_cache" "$P/data/user_de/0/$_pk/code_cache"; do
        [ -d "$_d" ] || continue
        _k=$(dir_kb "$_d"); [ -z "$_k" ] && _k=0
        CC_KB=$((CC_KB + _k))
        wipe_dir "$_d"
        _hit=1
      done
    fi
    if [ "$DEEP_MODE" = "1" ]; then
      for _w in "$P/data/user/0/$_pk/app_webview" "$P/data/user_de/0/$_pk/app_webview" "$P/data/user/0/$_pk/app_chrome" "$P/data/user_de/0/$_pk/app_chrome"; do
        [ -d "$_w" ] || continue
        wipe_browser_cache "$_w"
      done
    fi
    [ "$_hit" = "1" ] && CC_APPS=$((CC_APPS + 1))
  done
  # 系统接口收尾：等效「清除全部缓存」，只清缓存不碰数据（沙盒模式下跳过）
  if [ -z "$DC_TEST_PREFIX" ]; then
    if pm trim-caches 9999999999999 >/dev/null 2>&1; then CC_TRIM=1; fi
  fi
}

# ---------------- 系统垃圾（白名单路径） ----------------
do_path() {
  [ -d "$1" ] || return 0
  _cnt=$(ls -A "$1" 2>/dev/null | wc -l | tr -d ' ')
  [ "$_cnt" = "0" ] && return 0
  _k=$(dir_kb "$1"); [ -z "$_k" ] && _k=0
  if [ -n "$2" ]; then wipe_dir_excl "$1" "$2"; else wipe_dir "$1"; fi
  if [ "$_k" -gt 0 ]; then JUNK_KB=$((JUNK_KB + _k)); JUNK_ITEMS=$((JUNK_ITEMS + 1)); fi
}

do_junk() {
  JUNK_KB=0; JUNK_ITEMS=0
  do_path "$P/data/anr" ""
  do_path "$P/data/tombstones" ""
  do_path "$P/data/system/dropbox" ""
  do_path "$P/data/local/tmp" "*shizuku*"
  do_path "$P/data/ota_package" ""
  do_path "$P/data/ota" ""
  do_path "$P/data/log" ""
  do_path "$P/cache" ""
  do_path "$P/data/system/heapdump" ""
  do_path "$P/data/system_ce/0/snapshots" ""
  do_path "$P/data/system_ce/0/recent_images" ""
  do_path "$P/data/user_de/0/com.android.shell/files/bugreports" ""
  if [ "$DEEP_MODE" = "1" ]; then
    do_path "$P/data/system/package_cache" ""
    do_path "$P/data/system/procstats" ""
    do_path "$P/data/vendor/log" ""
  fi
}

# ---------------- 存储垃圾 ----------------
do_downloads() {
  DL_KB=0; DL_N=0
  _dl="$SD/Download"
  [ -d "$_dl" ] || return 0
  # 日志 / 临时文件
  _t=0
  for _s in $(find "$_dl" -maxdepth 3 -type f \( -iname '*.log' -o -iname '*.tmp' -o -iname '*.temp' -o -iname '*.bak' -o -iname '*.dmp' \) -exec stat -c '%s' {} + 2>/dev/null); do
    _t=$((_t + _s))
  done
  _c=$(find "$_dl" -maxdepth 3 -type f \( -iname '*.log' -o -iname '*.tmp' -o -iname '*.temp' -o -iname '*.bak' -o -iname '*.dmp' \) 2>/dev/null | wc -l | tr -d ' ')
  if [ "$_c" -gt 0 ]; then
    find "$_dl" -maxdepth 3 -type f \( -iname '*.log' -o -iname '*.tmp' -o -iname '*.temp' -o -iname '*.bak' -o -iname '*.dmp' \) -exec rm -f {} + 2>/dev/null
    DL_KB=$((DL_KB + _t / 1024)); DL_N=$((DL_N + _c))
  fi
  # 安装包：深度模式或显式开启
  if [ "$DEEP_MODE" = "1" ] || [ "$CLEAN_DOWNLOAD_APK" = "1" ]; then
    _t=0
    for _s in $(find "$_dl" -maxdepth 3 -type f \( -iname '*.apk' -o -iname '*.apks' -o -iname '*.xapk' -o -iname '*.apkm' \) -exec stat -c '%s' {} + 2>/dev/null); do
      _t=$((_t + _s))
    done
    _c=$(find "$_dl" -maxdepth 3 -type f \( -iname '*.apk' -o -iname '*.apks' -o -iname '*.xapk' -o -iname '*.apkm' \) 2>/dev/null | wc -l | tr -d ' ')
    if [ "$_c" -gt 0 ]; then
      find "$_dl" -maxdepth 3 -type f \( -iname '*.apk' -o -iname '*.apks' -o -iname '*.xapk' -o -iname '*.apkm' \) -exec rm -f {} + 2>/dev/null
      DL_KB=$((DL_KB + _t / 1024)); DL_N=$((DL_N + _c))
    fi
  fi
  # 空目录
  _c=$(find "$_dl" -mindepth 1 -depth -type d -empty 2>/dev/null | wc -l | tr -d ' ')
  if [ "$_c" -gt 0 ]; then
    find "$_dl" -mindepth 1 -depth -type d -empty -exec rmdir {} + 2>/dev/null
    DL_N=$((DL_N + _c))
  fi
}

do_thumbnails() {
  TH_KB=0
  [ -d "$SD" ] || return 0
  # 只排除 Android 与 tencent（DCIM/Pictures 下的 .thumbnails 正是要清的目标）
  : > "$DATA/.tmp_du"
  find "$SD" -maxdepth 4 -type d -name .thumbnails \
    ! -path "$SD/Android/*" ! -path "$SD/tencent/*" 2>/dev/null | while IFS= read -r _d; do
    _k=$(du -sk "$_d" 2>/dev/null | cut -f1); echo "${_k:-0}"
  done > "$DATA/.tmp_du"
  while IFS= read -r _k; do
    case "$_k" in ''|*[!0-9]*) continue ;; esac
    TH_KB=$((TH_KB + _k))
  done < "$DATA/.tmp_du"
  rm -f "$DATA/.tmp_du"
  find "$SD" -maxdepth 4 -type d -name .thumbnails \
    ! -path "$SD/Android/*" ! -path "$SD/tencent/*" \
    -prune -exec rm -rf {} + 2>/dev/null
  if [ "$TH_KB" -gt 0 ]; then DL_KB=$((DL_KB + TH_KB)); DL_N=$((DL_N + 1)); fi
}

# 深度模式专属：存储卡全盘空目录 / 日志 / 回收站 / 已卸载应用外部残留
do_sdcard_deep() {
  [ -d "$SD" ] || return 0
  # 1) 存储卡顶层与二级目录的日志/临时文件（受保护目录除外；Download 已单独处理）
  _t=0
  for _s in $(find "$SD" -mindepth 1 -maxdepth 2 -type f \( -iname '*.log' -o -iname '*.tmp' -o -iname '*.temp' -o -iname '*.bak' -o -iname '*.dmp' \) \
    ! -path "$SD/Android/*" ! -path "$SD/tencent/*" ! -path "$SD/DCIM/*" ! -path "$SD/Pictures/*" \
    ! -path "$SD/Movies/*" ! -path "$SD/Music/*" ! -path "$SD/Documents/*" ! -path "$SD/Download/*" -exec stat -c '%s' {} + 2>/dev/null); do
    _t=$((_t + _s))
  done
  _c=$(find "$SD" -mindepth 1 -maxdepth 2 -type f \( -iname '*.log' -o -iname '*.tmp' -o -iname '*.temp' -o -iname '*.bak' -o -iname '*.dmp' \) \
    ! -path "$SD/Android/*" ! -path "$SD/tencent/*" ! -path "$SD/DCIM/*" ! -path "$SD/Pictures/*" \
    ! -path "$SD/Movies/*" ! -path "$SD/Music/*" ! -path "$SD/Documents/*" ! -path "$SD/Download/*" 2>/dev/null | wc -l | tr -d ' ')
  if [ "$_c" -gt 0 ]; then
    find "$SD" -mindepth 1 -maxdepth 2 -type f \( -iname '*.log' -o -iname '*.tmp' -o -iname '*.temp' -o -iname '*.bak' -o -iname '*.dmp' \) \
      ! -path "$SD/Android/*" ! -path "$SD/tencent/*" ! -path "$SD/DCIM/*" ! -path "$SD/Pictures/*" \
      ! -path "$SD/Movies/*" ! -path "$SD/Music/*" ! -path "$SD/Documents/*" ! -path "$SD/Download/*" -exec rm -f {} + 2>/dev/null
    DL_KB=$((DL_KB + _t / 1024)); DL_N=$((DL_N + _c))
  fi
  # 2) 存储卡全盘空目录（非隐藏、受保护目录除外）
  _c=$(find "$SD" -mindepth 1 -maxdepth 3 -depth -type d -empty ! -name '.*' \
    ! -path "$SD/Android/*" ! -path "$SD/tencent/*" ! -path "$SD/DCIM/*" ! -path "$SD/Pictures/*" \
    ! -path "$SD/Movies/*" ! -path "$SD/Music/*" ! -path "$SD/Documents/*" ! -path "$SD/Download/*" 2>/dev/null | wc -l | tr -d ' ')
  if [ "$_c" -gt 0 ]; then
    find "$SD" -mindepth 1 -maxdepth 3 -depth -type d -empty ! -name '.*' \
      ! -path "$SD/Android/*" ! -path "$SD/tencent/*" ! -path "$SD/DCIM/*" ! -path "$SD/Pictures/*" \
      ! -path "$SD/Movies/*" ! -path "$SD/Music/*" ! -path "$SD/Documents/*" ! -path "$SD/Download/*" -exec rmdir {} + 2>/dev/null
    DL_N=$((DL_N + _c))
  fi
  # 3) 回收站目录（需显式 CLEAN_TRASH=1，不可恢复）；只排除 Android 与 tencent
  if [ "$CLEAN_TRASH" = "1" ]; then
    : > "$DATA/.tmp_du"
    find "$SD" -maxdepth 3 -type d \( -name .trash -o -name .Trash -o -name '.Trash-*' -o -name .recycle -o -name .recycle_bin -o -name .trash-bin -o -name .trashbin -o -name .TrashBin \) \
      ! -path "$SD/Android/*" ! -path "$SD/tencent/*" 2>/dev/null | while IFS= read -r _d; do
      _k=$(du -sk "$_d" 2>/dev/null | cut -f1); echo "${_k:-0}"
    done > "$DATA/.tmp_du"
    while IFS= read -r _k; do
      case "$_k" in ''|*[!0-9]*) continue ;; esac
      DL_KB=$((DL_KB + _k)); DL_N=$((DL_N + 1))
    done < "$DATA/.tmp_du"
    rm -f "$DATA/.tmp_du"
    find "$SD" -maxdepth 3 -type d \( -name .trash -o -name .Trash -o -name '.Trash-*' -o -name .recycle -o -name .recycle_bin -o -name .trash-bin -o -name .trashbin -o -name .TrashBin \) \
      ! -path "$SD/Android/*" ! -path "$SD/tencent/*" \
      -prune -exec rm -rf {} + 2>/dev/null
  fi
  # 4) 已卸载应用外部残留（深度模式或显式开启）
  if [ "$DEEP_MODE" = "1" ] || [ "$CLEAN_ORPHAN_EXT" = "1" ]; then
    _all=" $(list_all_incl_uninstalled | tr '\n' ' ') "
    for _d in "$SD/Android/data/"* "$SD/Android/obb/"*; do
      [ -d "$_d" ] || continue
      _n=${_d##*/}
      case "$_n" in *[!A-Za-z0-9_.]*) continue ;; esac
      case "$_n" in *.*) ;; *) continue ;; esac
      case "$_all" in *" $_n "*) continue ;; esac
      _k=$(du -sk "$_d" 2>/dev/null | cut -f1); [ -z "$_k" ] && _k=0
      DL_KB=$((DL_KB + _k)); DL_N=$((DL_N + 1))
      rm -rf "$_d" 2>/dev/null
    done
  fi
}

# ---------------- 加速 ----------------
do_boost() {
  B_LOG=0; B_KILL=0; B_DROP=0; B_TRIM=0; B_STOP=0; B_DELTA=0
  _mem0=$(mem_get MemAvailable); [ -z "$_mem0" ] && _mem0=0
  if [ -z "$DC_TEST_PREFIX" ]; then
    logcat -b all -c >/dev/null 2>&1 && B_LOG=1
    am kill-all >/dev/null 2>&1 && B_KILL=1
    if [ "$DEEP_MODE" = "1" ] && [ "$FORCE_STOP" = "1" ]; then
      _keep=" com.tencent.mm com.tencent.mobileqq com.tencent.tim com.tencent.qqlite com.tencent.wework com.alibaba.android.rimet com.ss.android.lark "
      _home=$(cmd package resolve-activity --brief -c android.intent.category.HOME 2>/dev/null | tail -n 1 | cut -d/ -f1)
      case "$_home" in *.*) _keep="$_keep$_home " ;; esac
      _ime=$(settings get secure default_input_method 2>/dev/null | cut -d/ -f1)
      case "$_ime" in *.*) _keep="$_keep$_ime " ;; esac
      for _w in $WHITELIST_EXTRA; do _keep="$_keep$_w "; done
      for _pk in $(pm list packages -3 2>/dev/null | sed 's/^package://' | tr -d '\r'); do
        case "$_pk" in *[!A-Za-z0-9_.]*) continue ;; esac
        case "$_keep" in *" $_pk "*) continue ;; esac
        am force-stop "$_pk" >/dev/null 2>&1 && B_STOP=$((B_STOP + 1))
      done
    fi
    sleep 1
    _mem1=$(mem_get MemAvailable); [ -z "$_mem1" ] && _mem1=0
    B_DELTA=$(( (_mem1 - _mem0) / 1024 ))
    [ "$B_DELTA" -lt 0 ] && B_DELTA=0
    if [ "$DROP_CACHES" = "1" ]; then
      sync; echo 3 > /proc/sys/vm/drop_caches 2>/dev/null && B_DROP=1
    fi
    if sm fstrim >/dev/null 2>&1 || fstrim -av >/dev/null 2>&1; then B_TRIM=1; fi
  fi
}

# ---------------- 执行 & 记录 ----------------
run_clean() {
  _mode=$1
  mkdir -p "$DATA"
  load_config
  _ts=$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null)
  _do_cache=0; _do_junk=0; _do_boost=0
  case "$_mode" in
    all) _do_cache=1; _do_junk=1; _do_boost=1 ;;
    cache) _do_cache=1 ;;
    junk) _do_junk=1 ;;
    boost) _do_boost=1 ;;
    boot) _do_cache=1; _do_junk=1 ;;
    daily) _do_cache=1; _do_junk=1; _do_boost=1 ;;
  esac
  CC_KB=0; CC_APPS=0; CC_TRIM=0; JUNK_KB=0; JUNK_ITEMS=0; DL_KB=0; DL_N=0

  [ "$_do_cache" = "1" ] && do_cache
  if [ "$_do_junk" = "1" ]; then
    do_junk
    DL_KB=0; DL_N=0
    do_downloads
    do_thumbnails
    [ "$DEEP_MODE" = "1" ] && do_sdcard_deep
  fi
  [ "$_do_boost" = "1" ] && do_boost

  _freed_kb=$((CC_KB + JUNK_KB + DL_KB))
  _trim_note=""
  [ "$CC_TRIM" = "1" ] && _trim_note="，含系统接口收尾"
  _avail=$(disk_avail_kb); _total=$(disk_total_kb)
  {
    echo "$_ts  模式=$_mode  深度模式=$DEEP_MODE"
    if [ "$_do_cache" = "1" ]; then
      echo "应用缓存  $(fmt_kb $CC_KB)（$CC_APPS 个应用$_trim_note）"
    fi
    if [ "$_do_junk" = "1" ]; then
      echo "系统垃圾  $(fmt_kb $JUNK_KB)（$JUNK_ITEMS 项）"
      echo "存储垃圾  $(fmt_kb $DL_KB)（$DL_N 项）"
    fi
    if [ "$_do_boost" = "1" ]; then
      _b1="日志缓冲已清"; [ "$B_LOG" = "1" ] || _b1="日志缓冲跳过"
      _b2="后台已清"; [ "$B_KILL" = "1" ] || _b2="后台跳过"
      _b3="强停 $B_STOP 个第三方应用"
      _b4="页缓存已释放"; [ "$B_DROP" = "1" ] || _b4="页缓存跳过"
      _b5="TRIM 完成"; [ "$B_TRIM" = "1" ] || _b5="TRIM 跳过"
      echo "加速  ${_b1} / ${_b2} / ${_b3} / ${_b4} / ${_b5} / 可用内存 +${B_DELTA} MB"
    fi
    echo "合计释放  $(fmt_kb $_freed_kb)"
    echo "当前可用  $(fmt_kb "$_avail") / 共 $(fmt_kb "$_total")"
  } > "$LAST"
  echo "$_ts [$_mode] freed=$(fmt_kb $_freed_kb) cache=$(fmt_kb $CC_KB) junk=$(fmt_kb $JUNK_KB) storage=$(fmt_kb $DL_KB) deep=$DEEP_MODE" >> "$HIST"
  _hc=$(wc -l < "$HIST" 2>/dev/null | tr -d ' ')
  if [ -n "$_hc" ] && [ "$_hc" -gt 200 ]; then
    tail -n 200 "$HIST" > "$HIST.tmp" 2>/dev/null && mv "$HIST.tmp" "$HIST"
  fi
  cat "$LAST"
}

show_status() {
  load_config
  _env="Magisk"
  [ "$KSU" = "true" ] && _env="KernelSU"
  [ "$APATCH" = "true" ] && _env="APatch"
  echo "深度清理模块 v$VER  ·  $_env  ·  $(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null)"
  echo "配置: 深度模式=$DEEP_MODE 开机清理=$RUN_ON_BOOT 每日清理=$DAILY_CLEAN(${CLEAN_HOUR}点) 强停后台=$FORCE_STOP"
  echo "      页缓存=$DROP_CACHES 安装包=$CLEAN_DOWNLOAD_APK 回收站=$CLEAN_TRASH 残留=$CLEAN_ORPHAN_EXT code_cache=$CLEAN_CODE_CACHE"
  echo "内存: 可用 $(fmt_kb $(mem_get MemAvailable)) / 共 $(fmt_kb $(mem_get MemTotal))"
  echo "存储: 可用 $(fmt_kb $(disk_avail_kb)) / 共 $(fmt_kb $(disk_total_kb))"
  if [ -f "$LAST" ]; then
    echo "--- 上次清理 ---"
    cat "$LAST"
  else
    echo "尚无清理记录"
  fi
}

show_log() {
  if [ -f "$LAST" ]; then cat "$LAST"; else echo "尚无清理记录"; fi
  if [ -f "$HIST" ]; then
    echo "--- 最近记录 ---"
    tail -n 12 "$HIST"
  fi
}

webui_status() {
  load_config
  _env="magisk"
  [ "$KSU" = "true" ] && _env="kernelsu"
  [ "$APATCH" = "true" ] && _env="apatch"
  _last=""; _sum=""
  [ -f "$LAST" ] && _last=$(head -n 1 "$LAST" | tr -d '"\\')
  [ -f "$LAST" ] && _sum=$(grep -m1 '合计释放' "$LAST" | tr -d '"\\')
  _mt=$(mem_get MemTotal); _ma=$(mem_get MemAvailable); _dt=$(disk_total_kb); _da=$(disk_avail_kb)
  printf '{"ok":true,"ver":"%s","env":"%s","memTotal":%s,"memAvail":%s,"diskTotal":%s,"diskAvail":%s,' "$VER" "$_env" "${_mt:-0}" "${_ma:-0}" "${_dt:-0}" "${_da:-0}"
  printf '"cfg":{"RUN_ON_BOOT":%s,"DAILY_CLEAN":%s,"CLEAN_HOUR":%s,"DEEP_MODE":%s,"CLEAN_CODE_CACHE":%s,"CLEAN_DOWNLOAD_APK":%s,"CLEAN_ORPHAN_EXT":%s,"CLEAN_TRASH":%s,"FORCE_STOP":%s,"DROP_CACHES":%s,"BOOT_DELAY":%s},' \
    "$RUN_ON_BOOT" "$DAILY_CLEAN" "$CLEAN_HOUR" "$DEEP_MODE" "$CLEAN_CODE_CACHE" "$CLEAN_DOWNLOAD_APK" "$CLEAN_ORPHAN_EXT" "$CLEAN_TRASH" "$FORCE_STOP" "$DROP_CACHES" "$BOOT_DELAY"
  printf '"last":"%s","lastSum":"%s"}\n' "$_last" "$_sum"
}

set_kv() { # $1=key $2=value
  case "$1" in
    RUN_ON_BOOT|DAILY_CLEAN|DEEP_MODE|CLEAN_CODE_CACHE|CLEAN_DOWNLOAD_APK|CLEAN_ORPHAN_EXT|CLEAN_TRASH|FORCE_STOP|DROP_CACHES)
      case "$2" in 0|1) eval "$1=\$2"; save_config; echo "$1=$2 已保存"; return 0 ;; *) echo "取值只能是 0 或 1"; return 1 ;; esac ;;
    CLEAN_HOUR)
      case "$2" in [0-9]|1[0-9]|2[0-3]) CLEAN_HOUR=$2; save_config; echo "CLEAN_HOUR=$2 已保存"; return 0 ;; *) echo "小时取值 0-23"; return 1 ;; esac ;;
    BOOT_DELAY)
      case "$2" in ''|*[!0-9]*) echo "秒数取值 0-600"; return 1 ;; esac
      if [ "$2" -le 600 ]; then BOOT_DELAY=$2; save_config; echo "BOOT_DELAY=$2 已保存"; return 0; fi
      echo "秒数取值 0-600"; return 1 ;;
    WHITELIST_EXTRA) WHITELIST_EXTRA=$2; save_config; echo "WHITELIST_EXTRA 已保存"; return 0 ;;
    *) echo "未知配置项: $1"; return 1 ;;
  esac
}

show_config() {
  load_config
  echo "RUN_ON_BOOT=$RUN_ON_BOOT"
  echo "DAILY_CLEAN=$DAILY_CLEAN"
  echo "CLEAN_HOUR=$CLEAN_HOUR"
  echo "BOOT_DELAY=$BOOT_DELAY"
  echo "DEEP_MODE=$DEEP_MODE"
  echo "CLEAN_CODE_CACHE=$CLEAN_CODE_CACHE"
  echo "CLEAN_DOWNLOAD_APK=$CLEAN_DOWNLOAD_APK"
  echo "CLEAN_ORPHAN_EXT=$CLEAN_ORPHAN_EXT"
  echo "CLEAN_TRASH=$CLEAN_TRASH"
  echo "FORCE_STOP=$FORCE_STOP"
  echo "DROP_CACHES=$DROP_CACHES"
  echo "WHITELIST_EXTRA=$WHITELIST_EXTRA"
}

usage() {
  cat <<'EOF'
深度清理 DeepClean · Root 模块 命令帮助

  deepclean all            一键深度清理：应用缓存 + 系统/存储垃圾 + 加速（默认）
  deepclean cache          仅清理应用缓存（深度模式下含 code_cache 与 WebView 缓存）
  deepclean junk           仅清理系统垃圾与存储垃圾
  deepclean boost          仅加速：日志缓冲 / 后台进程 / (深度)强停第三方 / 页缓存 / TRIM
  deepclean status         查看存储、内存与上次清理结果
  deepclean log            查看上次清理明细与最近记录
  deepclean config         查看全部配置
  deepclean config set KEY VALUE
                           修改配置，如: deepclean config set DEEP_MODE 1
  deepclean help           显示本帮助

配置项（0/1 开关）:
  DEEP_MODE            深度模式（更狠）：code_cache、WebView 缓存、包解析缓存、进程统计、
                       厂商日志、全盘空目录/日志/回收站候选，并强力停用非白名单第三方应用
  RUN_ON_BOOT          开机后自动执行一次 boot 清理（缓存 + 垃圾）
  DAILY_CLEAN          每日定时执行 all（时间见 CLEAN_HOUR）
  CLEAN_HOUR           每日清理的小时（0-23，默认 4）
  BOOT_DELAY           开机后延迟秒数（默认 45）
  CLEAN_CODE_CACHE     非深度模式也清理 code_cache
  CLEAN_DOWNLOAD_APK   非深度模式也删除下载目录安装包
  CLEAN_ORPHAN_EXT     非深度模式也清理已卸载应用外部残留
  CLEAN_TRASH          深度模式下同时删除回收站目录（不可恢复，默认关）
  FORCE_STOP           深度模式下强停非白名单第三方应用（默认开）
  DROP_CACHES          加速时释放页缓存（默认开）
  WHITELIST_EXTRA      强停白名单（额外保留的包名，空格分隔）
EOF
}

# ---------------- 入口 ----------------
mkdir -p "$DATA"
load_config
_cmd=${1:-all}
case "$_cmd" in
  all|cache|junk|boost|boot|daily) run_clean "$_cmd" ;;
  action)
    # KernelSU / APatch 模块「执行」按钮
    run_clean all
    ;;
  status) show_status ;;
  log) show_log ;;
  config)
    shift
    if [ "$1" = "set" ] && [ -n "$2" ] && [ -n "$3" ]; then
      set_kv "$2" "$3"
    else
      show_config
    fi
    ;;
  webui)
    shift
    case "${1:-status}" in
      status) webui_status ;;
      log) show_log ;;
      *) echo "unknown webui cmd" ;;
    esac
    ;;
  help|-h|--help) usage ;;
  *) usage ;;
esac
exit 0
