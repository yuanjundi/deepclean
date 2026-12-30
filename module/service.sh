#!/system/bin/sh
# =====================================================================
# service.sh —— late_start 阶段运行（Magisk / KernelSU / APatch）
#   1) 开机完成并延迟 BOOT_DELAY 秒后执行一次 boot 清理（缓存 + 垃圾）
#   2) 每 5 分钟检查一次配置：若开启「每日清理」且到了 CLEAN_HOUR 且今天未执行，则执行 all
#   配置（/data/adb/deepclean/config.conf）实时读取，WebUI / 命令修改后无需重启
# =====================================================================

MODDIR=${0%/*}
DATA=/data/adb/deepclean
CFG="$DATA/config.conf"
mkdir -p "$DATA"

load_cfg() {
  RUN_ON_BOOT=1
  DAILY_CLEAN=0
  CLEAN_HOUR=4
  BOOT_DELAY=45
  [ -f "$CFG" ] || return 0
  while IFS='=' read -r _k _v; do
    case "$_k" in
      RUN_ON_BOOT|DAILY_CLEAN) case "$_v" in 0|1) eval "$_k=\$_v" ;; esac ;;
      CLEAN_HOUR) case "$_v" in [0-9]|1[0-9]|2[0-3]) CLEAN_HOUR=$_v ;; esac ;;
      BOOT_DELAY) case "$_v" in ''|*[!0-9]*) ;; *) [ "$_v" -le 600 ] && BOOT_DELAY=$_v ;; esac ;;
    esac
  done < "$CFG"
}

# 等待开机完成（最多约 5 分钟）
_i=0
while [ "$(getprop sys.boot_completed 2>/dev/null)" != "1" ] && [ "$_i" -lt 150 ]; do
  sleep 2
  _i=$((_i + 1))
done
sleep 10

load_cfg
if [ "$RUN_ON_BOOT" = "1" ]; then
  sleep "$BOOT_DELAY"
  sh "$MODDIR/scripts/deepclean.sh" boot >/dev/null 2>&1
fi

# 每日定时循环（低开销轮询，配置热生效）
while true; do
  load_cfg
  if [ "$DAILY_CLEAN" = "1" ]; then
    _h=$(date +%H 2>/dev/null); _h=${_h#0}; [ -z "$_h" ] && _h=0
    _today=$(date +%Y-%m-%d 2>/dev/null)
    _done=$(cat "$DATA/.last_daily" 2>/dev/null)
    if [ "$_h" -ge "$CLEAN_HOUR" ] 2>/dev/null && [ "$_done" != "$_today" ]; then
      echo "$_today" > "$DATA/.last_daily"
      sh "$MODDIR/scripts/deepclean.sh" daily >/dev/null 2>&1
    fi
  fi
  sleep 300
done
