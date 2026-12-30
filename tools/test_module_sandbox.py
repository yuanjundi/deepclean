# -*- coding: utf-8 -*-
"""
Root 模块脚本的模拟器沙盒验证（uid 2000 via adb shell，不触碰真实系统目录）。
把 module/ 推到 /data/local/tmp/dcmod，用 DC_TEST_PREFIX=/sdcard/_mt 把全部清理路径
重定向到沙盒，逐项断言：清掉的 / 保留的 / 深度模式新增项 / WebUI JSON / 配置持久化。
"""
import base64
import json
import subprocess
import sys

ADB = r"C:\Users\61613\.workbuddy\binaries\platform-tools\adb.exe"
SERIAL = "127.0.0.1:16384"
ROOT = r"C:\Users\61613\WorkBuddy\2026-12-30-11-28-39\deepclean"
SAND = "/sdcard/_mt"
ENV = "DC_TEST_PREFIX=%s DC_TEST_PACKAGES='com.test.a com.not.exist' DC_DATA=%s/data/deepclean" % (SAND, SAND)
MOD = "/data/local/tmp/dcmod/scripts/deepclean.sh"

fails = []


def adb(*args, timeout=90):
    p = subprocess.run([ADB, "-s", SERIAL] + list(args), capture_output=True, timeout=timeout)
    return p.stdout.decode("utf-8", "replace").replace("\r", "")


def sh(script, timeout=120):
    b64 = base64.b64encode(script.encode("utf-8")).decode("ascii")
    return adb("shell", "echo %s | base64 -d | sh" % b64, timeout=timeout)


def run(script, timeout=120):
    b64 = base64.b64encode(script.encode("utf-8")).decode("ascii")
    return adb("shell", "echo %s | base64 -d | sh" % b64, timeout=timeout)


def dc(args):
    return adb("shell", "%s sh %s %s" % (ENV, MOD, args))


def exists(path):
    return adb("shell", "[ -e %s ] && echo Y || echo N" % path).strip() == "Y"


def check(path, want, note=""):
    got = exists(path)
    ok = (got == want)
    if not ok:
        fails.append("%s 期望%s 实际%s %s" % (path, "存在" if want else "已删除", "存在" if got else "不存在", note))
    print("  [%s] %-58s %s %s" % ("OK" if ok else "FAIL", path.replace(SAND, "$S"), "存在" if got else "已删", note))


SETUP = r"""
set -e
S=/sdcard/_mt
rm -rf $S
# 应用数据（含敏感文件）
mkdir -p $S/data/user/0/com.test.a/cache/sub $S/data/user/0/com.test.a/code_cache $S/data/user/0/com.test.a/app_webview/Default/Cache $S/data/user/0/com.test.a/app_webview/Default/Cookies $S/data/user/0/com.test.a/shared_prefs $S/data/user/0/com.test.a/databases
mkdir -p $S/data/user_de/0/com.test.a/cache $S/data/media/0/Android/data/com.test.a/cache
dd if=/dev/zero of=$S/data/user/0/com.test.a/cache/sub/big bs=1024 count=300 2>/dev/null
echo dot > $S/data/user/0/com.test.a/cache/.hidden
echo cc > $S/data/user/0/com.test.a/code_cache/cc.bin
echo web > $S/data/user/0/com.test.a/app_webview/Default/Cache/w.bin
echo cookie > $S/data/user/0/com.test.a/app_webview/Default/Cookies/Cookies
echo token > $S/data/user/0/com.test.a/shared_prefs/login.xml
echo chat > $S/data/user/0/com.test.a/databases/chat.db
echo de > $S/data/user_de/0/com.test.a/cache/de.bin
echo ext > $S/data/media/0/Android/data/com.test.a/cache/ext.bin
# 系统白名单目录
mkdir -p $S/data/anr $S/data/tombstones $S/data/system/dropbox $S/data/local/tmp $S/data/ota_package $S/data/log $S/cache $S/data/system/heapdump $S/data/system_ce/0/snapshots $S/data/system_ce/0/recent_images $S/data/user_de/0/com.android.shell/files/bugreports
echo 1 > $S/data/anr/anr_1.txt
echo 1 > $S/data/tombstones/tomb_1
echo 1 > $S/data/system/dropbox/evt@1.txt
echo tmp > $S/data/local/tmp/adb_tmp.bin
echo keep > $S/data/local/tmp/shizuku_starter
echo ota > $S/data/ota_package/ota.zip
echo log > $S/data/log/sys.log
echo rec > $S/cache/recovery.log
echo hp > $S/data/system/heapdump/h.hprof
echo snap > $S/data/system_ce/0/snapshots/s.jpg
echo img > $S/data/system_ce/0/recent_images/r.png
echo bp > $S/data/user_de/0/com.android.shell/files/bugreports/bp.zip
# 深度模式系统目录
mkdir -p $S/data/system/package_cache $S/data/system/procstats $S/data/vendor/log
echo pc > $S/data/system/package_cache/pc.bin
echo ps > $S/data/system/procstats/ps.bin
echo vl > $S/data/vendor/log/v.log
# 存储卡
SD=$S/sdcard
mkdir -p $SD/DCIM/.thumbnails $SD/Download/empty_dir $SD/foo $SD/empty1 $SD/MyApp/empty2 $SD/tencent/MicroMsg $SD/Documents $SD/Android/data/com.test.a/cache $SD/Android/data/com.fake.orphan $SD/Android/obb/com.test.a $SD/.trash
dd if=/dev/zero of=$SD/DCIM/.thumbnails/t.jpg bs=1024 count=64 2>/dev/null
echo dl > $SD/Download/a.log
dd if=/dev/zero of=$SD/Download/old.apk bs=1024 count=200 2>/dev/null
echo top > $SD/foo.log
echo tmp > $SD/foo/bar.tmp
echo chat > $SD/tencent/MicroMsg/chat.db
echo keep > $SD/tencent/keep.log
echo keep > $SD/Documents/note.log
echo photo > $SD/DCIM/photo.log
echo ext > $SD/Android/data/com.test.a/cache/e.bin
dd if=/dev/zero of=$SD/Android/data/com.fake.orphan/x.bin bs=1024 count=80 2>/dev/null
echo obb > $SD/Android/obb/com.test.a/obb.bin
echo tr > $SD/.trash/old.bin
echo done
"""


def main():
    print("== 推送模块到设备并做语法检查 ==")
    import os
    import tarfile
    import tempfile
    tgz = os.path.join(tempfile.gettempdir(), "dcmod.tgz")
    with tarfile.open(tgz, "w:gz") as tf:
        for base, dirs, names in os.walk(ROOT + r"\module"):
            dirs.sort()
            for n in sorted(names):
                full = os.path.join(base, n)
                tf.add(full, arcname=os.path.relpath(full, ROOT + r"\module").replace("\\", "/"))
    adb("push", tgz, "/data/local/tmp/dcmod.tgz")
    r = adb("shell", "rm -rf /data/local/tmp/dcmod; mkdir -p /data/local/tmp/dcmod; tar xzf /data/local/tmp/dcmod.tgz -C /data/local/tmp/dcmod && ls /data/local/tmp/dcmod/module.prop")
    print("  push+extract:", "OK" if "module.prop" in r else ("FAIL " + r))
    for f in ["scripts/deepclean.sh", "action.sh", "service.sh", "customize.sh", "uninstall.sh", "system/bin/deepclean",
              "META-INF/com/google/android/update-binary"]:
        r = adb("shell", "sh -n /data/local/tmp/dcmod/%s && echo SYNTAX_OK || echo SYNTAX_FAIL" % f)
        ok = "SYNTAX_OK" in r
        print("  %-46s %s" % (f, "语法 OK" if ok else "语法 FAIL " + r.strip()))
        if not ok:
            fails.append("syntax " + f)

    print("== 准备沙盒 ==")
    r = sh(SETUP)
    if "done" not in r:
        print(r)
        fails.append("setup sandbox failed")
        return finish()

    print("== 1) 标准模式（DEEP_MODE=0）执行 all ==")
    out = run("%s sh %s all\n" % (ENV, MOD))
    print(out)
    print("-- 断言：标准模式应清掉 --")
    for p in [
        SAND + "/data/anr/anr_1.txt", SAND + "/data/tombstones/tomb_1", SAND + "/data/system/dropbox/evt@1.txt",
        SAND + "/data/local/tmp/adb_tmp.bin", SAND + "/data/ota_package/ota.zip", SAND + "/data/log/sys.log",
        SAND + "/cache/recovery.log", SAND + "/data/system/heapdump/h.hprof", SAND + "/data/system_ce/0/snapshots/s.jpg",
        SAND + "/data/system_ce/0/recent_images/r.png", SAND + "/data/user_de/0/com.android.shell/files/bugreports/bp.zip",
        SAND + "/data/user/0/com.test.a/cache/sub/big", SAND + "/data/user/0/com.test.a/cache/.hidden",
        SAND + "/data/user_de/0/com.test.a/cache/de.bin", SAND + "/data/media/0/Android/data/com.test.a/cache/ext.bin",
        SAND + "/sdcard/DCIM/.thumbnails/t.jpg", SAND + "/sdcard/Download/a.log", SAND + "/sdcard/Download/empty_dir",
    ]:
        check(p, False)
    print("-- 断言：标准模式必须保留（红线 + 深度专属项） --")
    for p, why in [
        (SAND + "/data/local/tmp/shizuku_starter", "shizuku 保留"),
        (SAND + "/data/user/0/com.test.a/shared_prefs/login.xml", "登录 token"),
        (SAND + "/data/user/0/com.test.a/databases/chat.db", "聊天库"),
        (SAND + "/data/user/0/com.test.a/cache", "cache 目录本身保留"),
        (SAND + "/data/user/0/com.test.a/code_cache/cc.bin", "标准模式不清 code_cache"),
        (SAND + "/data/user/0/com.test.a/app_webview/Default/Cache/w.bin", "标准模式不清 WebView 缓存"),
        (SAND + "/data/system/package_cache/pc.bin", "深度项"),
        (SAND + "/data/system/procstats/ps.bin", "深度项"),
        (SAND + "/data/vendor/log/v.log", "深度项"),
        (SAND + "/sdcard/Download/old.apk", "安装包标准模式不删"),
        (SAND + "/sdcard/foo.log", "深度项"),
        (SAND + "/sdcard/empty1", "深度项"),
        (SAND + "/sdcard/Android/data/com.fake.orphan/x.bin", "深度项"),
        (SAND + "/sdcard/.trash/old.bin", "回收站需 CLEAN_TRASH"),
        (SAND + "/sdcard/tencent/MicroMsg/chat.db", "聊天文件"),
        (SAND + "/sdcard/tencent/keep.log", "受保护目录 tencent"),
        (SAND + "/sdcard/DCIM/photo.log", "受保护目录 DCIM"),
        (SAND + "/sdcard/Documents/note.log", "受保护目录 Documents"),
        (SAND + "/sdcard/Android/obb/com.test.a/obb.bin", "已安装应用 obb"),
    ]:
        check(p, True, "(" + why + ")")

    print("== 2) 开启深度模式（config set DEEP_MODE 1）后再跑 all ==")
    print(run("%s sh %s config set DEEP_MODE 1\n" % (ENV, MOD)).strip())
    out = run("%s sh %s all\n" % (ENV, MOD))
    print(out)
    for p in [
        SAND + "/data/user/0/com.test.a/code_cache/cc.bin",
        SAND + "/data/user/0/com.test.a/app_webview/Default/Cache/w.bin",
        SAND + "/data/system/package_cache/pc.bin", SAND + "/data/system/procstats/ps.bin", SAND + "/data/vendor/log/v.log",
        SAND + "/sdcard/Download/old.apk", SAND + "/sdcard/foo.log", SAND + "/sdcard/foo/bar.tmp",
        SAND + "/sdcard/empty1", SAND + "/sdcard/MyApp/empty2", SAND + "/sdcard/Android/data/com.fake.orphan",
    ]:
        check(p, False, "(深度模式)")
    for p, why in [
        (SAND + "/data/user/0/com.test.a/app_webview/Default/Cookies/Cookies", "Cookies 保留"),
        (SAND + "/data/user/0/com.test.a/shared_prefs/login.xml", "登录 token"),
        (SAND + "/data/user/0/com.test.a/databases/chat.db", "聊天库"),
        (SAND + "/sdcard/tencent/MicroMsg/chat.db", "聊天文件"),
        (SAND + "/sdcard/tencent/keep.log", "受保护目录 tencent"),
        (SAND + "/sdcard/Documents/note.log", "受保护目录 Documents"),
        (SAND + "/sdcard/DCIM/photo.log", "受保护目录 DCIM"),
        (SAND + "/sdcard/.trash/old.bin", "回收站需 CLEAN_TRASH=1"),
        (SAND + "/sdcard/Android/obb/com.test.a/obb.bin", "已安装应用 obb"),
    ]:
        check(p, True, "(" + why + ")")

    print("== 3) CLEAN_TRASH=1 后仅清回收站 ==")
    run("%s sh %s config set CLEAN_TRASH 1\n" % (ENV, MOD))
    out = run("%s sh %s junk\n" % (ENV, MOD))
    print(out)
    check(SAND + "/sdcard/.trash/old.bin", False, "(回收站)")

    print("== 4) WebUI JSON / status / log / help / 配置持久化 ==")
    j = dc("webui status").strip()
    print("  webui status ->", j[:220], "...")
    try:
        obj = json.loads(j)
        ok = obj.get("ok") is True and obj["cfg"]["DEEP_MODE"] == 1 and obj["cfg"]["CLEAN_TRASH"] == 1
        print("  JSON 解析:", "OK" if ok else "字段不符")
        if not ok:
            fails.append("webui status fields")
    except Exception as e:
        print("  JSON 解析失败:", e)
        fails.append("webui status json: " + str(e))
    st = dc("status")
    ok = "深度清理模块" in st and "上次清理" in st
    print("  status 输出:", "OK" if ok else "FAIL")
    if not ok:
        fails.append("status")
    lg = dc("log")
    print("  log 输出:", "OK" if "最近记录" in lg else "FAIL")
    if "最近记录" not in lg:
        fails.append("log")
    cfg = dc("config")
    print("  配置持久化:", "OK" if "DEEP_MODE=1" in cfg and "CLEAN_TRASH=1" in cfg else "FAIL")
    if not ("DEEP_MODE=1" in cfg and "CLEAN_TRASH=1" in cfg):
        fails.append("config persist")
    hp = dc("help")
    print("  help:", "OK" if "deepclean all" in hp else "FAIL")
    # 非法配置值应被拒绝
    bad = dc("config set DEEP_MODE 7")
    print("  非法配置被拒:", "OK" if "只能是 0 或 1" in bad else "FAIL -> " + bad.strip())

    print("== 5) action.sh 入口（KernelSU/APatch 执行按钮）沙盒验证 ==")
    out = run("%s sh /data/local/tmp/dcmod/action.sh\n" % ENV)
    print(out)
    ok = "合计释放" in out
    print("  action.sh:", "OK" if ok else "FAIL")
    if not ok:
        fails.append("action.sh")

    print("== 6) service.sh 的 load_cfg 逻辑静态检查（不实际启动后台循环） ==")
    r = adb("shell", "grep -c 'sleep 300' /data/local/tmp/dcmod/service.sh")
    print("  service.sh 定时循环存在:", "OK" if r.strip() == "1" else "FAIL")

    adb("shell", "rm -rf %s /data/local/tmp/dcmod" % SAND)
    return finish()


def finish():
    print()
    if fails:
        print("SANDBOX RESULT: FAIL")
        for f in fails:
            print("  - " + f)
        sys.exit(1)
    print("SANDBOX RESULT: PASS")
    sys.exit(0)


if __name__ == "__main__":
    main()
