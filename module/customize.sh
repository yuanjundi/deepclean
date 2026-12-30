#!/system/bin/sh
# =====================================================================
# customize.sh —— 安装脚本（被 Magisk / KernelSU / APatch 安装器 source）
# 兼容说明：Magisk 通过 META-INF 的 update-binary 加载 util_functions 后 source 本文件；
#          KernelSU / APatch 使用自带安装器，直接 source 本文件（不执行 update-binary）。
# =====================================================================

ui_print "********************************************"
ui_print "  深度清理 DeepClean · Root 模块 v1.1.0"
ui_print "  应用缓存 + 白名单系统日志/缓存 + 存储垃圾"
ui_print "  红线：不碰应用数据、聊天记录与登录信息"
ui_print "********************************************"
ui_print "- 正在设置脚本权限…"

set_perm_recursive "$MODPATH" 0 0 0755 0644
for _f in scripts/deepclean.sh action.sh service.sh uninstall.sh customize.sh system/bin/deepclean; do
  [ -f "$MODPATH/$_f" ] && set_perm "$MODPATH/$_f" 0 0 0755
done

# 初始化运行数据目录（保留已有配置，不覆盖）
mkdir -p /data/adb/deepclean 2>/dev/null
if [ ! -f /data/adb/deepclean/config.conf ]; then
  cat > /data/adb/deepclean/config.conf <<'EOF'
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
WHITELIST_EXTRA=
EOF
  chmod 600 /data/adb/deepclean/config.conf 2>/dev/null
fi

ui_print "- 安装完成，重启后生效"
ui_print "- 终端命令：su -c deepclean [all|cache|junk|boost|status|config|log]"
ui_print "- 默认开启「开机后清理一次」，可在 WebUI / deepclean config 调整"
ui_print "- 「深度模式」默认关闭：deepclean config set DEEP_MODE 1（或 WebUI 开关）"
ui_print "- KernelSU / APatch：模块页点「执行」立即一键清理；Magisk 无执行按钮，用终端命令"
