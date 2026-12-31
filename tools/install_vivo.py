#!/usr/bin/env python3
"""vivo / iQOO 真机自动安装脚本：adb install + 自动点掉「继续安装」确认页。

背景：vivo 系统对 adb 安装会弹 PackageInterceptActivity 确认页（超级守护开启时还要输密码）。
关闭「超级守护」（设置 → 应用安装 → 超级守护）后，只剩一个「继续安装」按钮，本脚本自动点它。
用法：
  python tools/install_vivo.py <apk路径> [--device 10AFAQ2594003EZ] [--timeout 120]
"""
import argparse
import re
import subprocess
import sys
import time

ADB = r"C:\Users\61613\.workbuddy\binaries\platform-tools\adb.exe"
DEFAULT_DEVICE = "10AFAQ2594003EZ"


def sh(dev, cmd, timeout=30):
    r = subprocess.run([ADB, "-s", dev, "shell", cmd], capture_output=True, text=True,
                       encoding="utf-8", errors="ignore", timeout=timeout)
    return (r.stdout or "").strip()


def find_and_tap(dev, text):
    """在 uiautomator dump 里找 text 节点并点击中心点，返回是否点到。"""
    sh(dev, "uiautomator dump /data/local/tmp/dc_install_ui.xml >/dev/null 2>&1")
    xml = sh(dev, "cat /data/local/tmp/dc_install_ui.xml 2>/dev/null")
    for m in re.finditer(r'<node[^>]*text="%s"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"' % re.escape(text), xml):
        x1, y1, x2, y2 = map(int, m.groups())
        cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
        sh(dev, f"input tap {cx} {cy}")
        return True
    return False


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("apk")
    ap.add_argument("--device", default=DEFAULT_DEVICE)
    ap.add_argument("--timeout", type=int, default=150)
    args = ap.parse_args()

    dev = args.device
    proc = subprocess.Popen([ADB, "-s", dev, "install", "-r", args.apk],
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
                            encoding="utf-8", errors="ignore")
    deadline = time.time() + args.timeout
    tapped = 0
    while proc.poll() is None and time.time() < deadline:
        focus = sh(dev, "dumpsys window | grep -oE 'mCurrentFocus=.*' | head -1")
        if "PackageInterceptActivity" in focus or "SuperGuardActivity" in focus:
            if find_and_tap(dev, "继续安装"):
                tapped += 1
                print(f"已自动点击「继续安装」（第 {tapped} 次）")
                time.sleep(1.5)
                continue
            # 可能是超级守护引导页，按返回
            sh(dev, "input keyevent 4")
            time.sleep(1)
        time.sleep(1.2)

    if proc.poll() is None:
        proc.kill()
        print("安装超时")
        sys.exit(1)
    out, err = proc.communicate()
    print((out or "").strip())
    if err and err.strip():
        print(err.strip())
    if "Success" in (out or ""):
        print("安装成功")
        sys.exit(0)
    print("安装失败")
    sys.exit(1)


if __name__ == "__main__":
    main()
