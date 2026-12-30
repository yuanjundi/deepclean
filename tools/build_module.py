# -*- coding: utf-8 -*-
"""
打包 Root 模块 zip（Magisk / KernelSU / APatch 通用）。
- 读取 module/ 目录，所有文本文件统一转 LF
- 按扩展名设置 zip 内权限：*.sh / update-binary / system/bin/* 为 0755，其余 0644
- 输出到 dist/深度清理-Root模块-v<version>.zip
"""
import hashlib
import os
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MODULE = os.path.join(ROOT, "module")
DIST = os.path.join(ROOT, "dist")

EXEC_NAMES = {"update-binary", "deepclean"}
TEXT_EXT = {".sh", ".prop", ".html", ".txt", ""}


def read_version():
    with open(os.path.join(MODULE, "module.prop"), encoding="utf-8") as f:
        for line in f:
            if line.startswith("version="):
                return line.strip().split("=", 1)[1].lstrip("v")
    return "0.0.0"


def main():
    os.makedirs(DIST, exist_ok=True)
    ver = read_version()
    out = os.path.join(DIST, "深度清理-Root模块-v%s.zip" % ver)
    files = []
    for base, dirs, names in os.walk(MODULE):
        dirs.sort()
        for n in sorted(names):
            full = os.path.join(base, n)
            rel = os.path.relpath(full, MODULE).replace("\\", "/")
            files.append((rel, full))

    # 入口文件排前面，其余按路径
    def order(item):
        rel = item[0]
        if rel.startswith("META-INF/"):
            return (0, rel)
        if rel == "module.prop":
            return (1, rel)
        return (2, rel)

    files.sort(key=order)

    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for rel, full in files:
            with open(full, "rb") as f:
                data = f.read()
            ext = os.path.splitext(rel)[1].lower()
            if ext in TEXT_EXT:
                data = data.replace(b"\r\n", b"\n")
            name = os.path.basename(rel)
            is_exec = ext == ".sh" or name in EXEC_NAMES or rel.startswith("system/bin/")
            mode = 0o755 if is_exec else 0o644
            zi = zipfile.ZipInfo(rel, date_time=(2026, 12, 30, 12, 0, 0))
            zi.compress_type = zipfile.ZIP_DEFLATED
            zi.external_attr = ((0o100000 | mode) << 16)
            z.writestr(zi, data)
    with open(out, "rb") as f:
        sha = hashlib.sha256(f.read()).hexdigest()
    print("built:", out)
    print("size:", os.path.getsize(out), "bytes")
    print("sha256:", sha)
    with zipfile.ZipFile(out) as z:
        for zi in z.infolist():
            mode = (zi.external_attr >> 16) & 0o777
            print("  %-52s %6d  %o" % (zi.filename, zi.file_size, mode))


if __name__ == "__main__":
    main()
