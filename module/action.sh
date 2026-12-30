#!/system/bin/sh
# =====================================================================
# action.sh —— KernelSU / APatch 模块页「执行」按钮：立即一键深度清理并输出摘要
# （Magisk 没有执行按钮，可用终端：su -c "sh /data/adb/modules/deepclean/action.sh"）
# =====================================================================
MODDIR=${0%/*}
sh "$MODDIR/scripts/deepclean.sh" action
exit 0
