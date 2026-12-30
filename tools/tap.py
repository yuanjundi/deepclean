# -*- coding: utf-8 -*-
"""测试辅助：用 uiautomator dump 找到控件的资源 id / 文本，然后 adb input tap 它的中心点。

用法:
  python tap.py <serial> id <resource-id-suffix> [id-suffix2 ...]
  python tap.py <serial> text <text-substring>
  python tap.py <serial> bounds id <resource-id-suffix>   # 只打印中心坐标
"""
import re
import subprocess
import sys
import time

ADB = r"C:\Users\61613\.workbuddy\binaries\platform-tools\adb.exe"


def adb(serial, *args, timeout=40):
    cmd = [ADB, "-s", serial] + list(args)
    p = subprocess.run(cmd, capture_output=True, timeout=timeout)
    return p.stdout.decode("utf-8", "replace")


def dump(serial):
    adb(serial, "shell", "uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1")
    xml = adb(serial, "shell", "cat /data/local/tmp/ui.xml 2>/dev/null")
    return xml


def nodes(xml):
    out = []
    for m in re.finditer(r"<node[^>]*>", xml):
        tag = m.group(0)
        rid = re.search(r'resource-id="([^"]*)"', tag)
        txt = re.search(r'text="([^"]*)"', tag)
        desc = re.search(r'content-desc="([^"]*)"', tag)
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
        en = re.search(r'enabled="(true|false)"', tag)
        if b:
            x1, y1, x2, y2 = map(int, b.groups())
            out.append({
                "id": rid.group(1) if rid else "",
                "text": txt.group(1) if txt else "",
                "desc": desc.group(1) if desc else "",
                "cx": (x1 + x2) // 2, "cy": (y1 + y2) // 2,
                "x1": x1, "y1": y1, "x2": x2, "y2": y2,
                "enabled": (en.group(1) == "true") if en else True,
            })
    return out


def main():
    serial = sys.argv[1]
    mode = sys.argv[2]
    key = sys.argv[3]
    xml = dump(serial)
    ns = nodes(xml)
    if mode == "id":
        matches = [n for n in ns if n["id"].endswith("/" + key) or n["id"] == key]
        if not matches:
            print("NOT FOUND id=" + key)
            return
        n = matches[0]
        print("tap id=%s (%d,%d) enabled=%s text=%r" % (key, n["cx"], n["cy"], n["enabled"], n["text"][:30]))
        adb(serial, "shell", "input tap %d %d" % (n["cx"], n["cy"]))
    elif mode == "bounds":
        matches = [n for n in ns if n["id"].endswith("/" + key) or n["id"] == key]
        for n in matches[:1]:
            print("%s center=(%d,%d) bounds=[%d,%d][%d,%d] enabled=%s text=%r" % (
                key, n["cx"], n["cy"], n["x1"], n["y1"], n["x2"], n["y2"], n["enabled"], n["text"][:30]))
    elif mode == "text":
        matches = [n for n in ns if key in n["text"]]
        if not matches:
            print("NOT FOUND text=" + key)
            return
        n = matches[0]
        print("tap text=%r (%d,%d) enabled=%s" % (n["text"][:30], n["cx"], n["cy"], n["enabled"]))
        adb(serial, "shell", "input tap %d %d" % (n["cx"], n["cy"]))
    elif mode == "list":
        for n in ns:
            if n["id"] or n["text"]:
                print("%-52s %-28r (%d,%d) enabled=%s" % (n["id"].split("/")[-1], n["text"][:26], n["cx"], n["cy"], n["enabled"]))


if __name__ == "__main__":
    main()
