#!/usr/bin/env python3
"""测试期间阻止真机锁屏：把 screen_off_timeout 设为最大值，并记录原值以便恢复。

用法：
  python tools/keep_awake.py                 # 保持唤醒（默认设备 10AFAQ2594003EZ）
  python tools/keep_awake.py --device <id>   # 指定设备
  python tools/keep_awake.py --restore       # 恢复原超时值
  python tools/keep_awake.py --status        # 查看当前状态

只修改系统显示超时设置；不读写任何个人数据文件。
"""
import argparse
import subprocess
import os

ADB = os.environ.get("ADB", r"C:\Users\61613\.workbuddy\binaries\platform-tools\adb.exe")
DEFAULT_DEVICE = "10AFAQ2594003EZ"
MAX_TIMEOUT = "2147483647"          # Android 允许的最大超时（约 24 天）
ORIGINAL_FILE = os.path.join(os.path.dirname(os.path.abspath(__file__)), ".screen_timeout_original")


def shell(dev, cmd):
    r = subprocess.run([ADB, "-s", dev, "shell", cmd], capture_output=True, text=True,
                       encoding="utf-8", errors="ignore")
    return (r.stdout or "").strip()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--device", default=DEFAULT_DEVICE)
    ap.add_argument("--restore", action="store_true")
    ap.add_argument("--status", action="store_true")
    args = ap.parse_args()

    dev = args.device
    cur = shell(dev, "settings get system screen_off_timeout")
    print(f"[{dev}] 当前 screen_off_timeout={cur}")

    if args.status:
        return

    if args.restore:
        shell(dev, "svc power stayon false")
        orig = None
        if os.path.exists(ORIGINAL_FILE):
            orig = open(ORIGINAL_FILE, encoding="utf-8").read().strip()
            os.remove(ORIGINAL_FILE)
        print("已关闭 stay_on_while_plugged_in")
        if orig and orig != "0":
            # 部分 ROM 允许写回原超时（若之前未被系统拦截）
            shell(dev, f"settings put system screen_off_timeout {orig}")
            print(f"尝试恢复超时原值 {orig}")
        print(f"当前 stay_on={shell(dev, 'settings get global stay_on_while_plugged_in')}, "
              f"timeout={shell(dev, 'settings get system screen_off_timeout')}")
        return

    # keep awake：优先用 svc power stayon（vivo 等 ROM 会拦截 screen_off_timeout 直接写入）
    if not os.path.exists(ORIGINAL_FILE):
        open(ORIGINAL_FILE, "w", encoding="utf-8").write(cur or "60000")
        print(f"已记录原超时 {cur or '60000'} 到 {ORIGINAL_FILE}")
    shell(dev, "svc power stayon true")
    shell(dev, f"settings put system screen_off_timeout {MAX_TIMEOUT}")
    shell(dev, "input keyevent 224")   # KEYCODE_WAKEUP
    print(f"已开启 stay_on_while_plugged_in（插电不锁屏），并尝试设置超时 {MAX_TIMEOUT}")
    print(f"当前 stay_on={shell(dev, 'settings get global stay_on_while_plugged_in')}, "
          f"timeout={shell(dev, 'settings get system screen_off_timeout')}")


if __name__ == "__main__":
    main()
