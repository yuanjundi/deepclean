# -*- coding: utf-8 -*-
"""
在 /sdcard/_rtest 沙盒里验证 Root 模式清理脚本的 shell 逻辑（与 CacheCleaner.kt 生成的脚本同文本，
只把 /data/user/0、/data/user_de/0、/data/media/0 换成沙盒前缀）。以 adb shell(uid 2000) 执行。
"""
import base64
import subprocess
import sys

ADB = r"C:\Users\61613\.workbuddy\binaries\platform-tools\adb.exe"
SERIAL = "127.0.0.1:16384"


def sh(cmd, timeout=60):
    p = subprocess.run([ADB, "-s", SERIAL, "shell", cmd], capture_output=True, timeout=timeout)
    return p.stdout.decode("utf-8", "replace").replace("\r", "")


def sh_script(script, timeout=120):
    b64 = base64.b64encode(script.encode("utf-8")).decode("ascii")
    return sh("echo %s | base64 -d | sh" % b64, timeout)


R = "/sdcard/_rtest"


def build_clean_script(pkgs, prefix_u0, prefix_ude, prefix_media, include_code=False):
    sb = ["TOTAL=0"]
    for p in pkgs:
        dirs = '"%s/%s/cache" "%s/%s/cache" "%s/Android/data/%s/cache"' % (
            prefix_u0, p, prefix_ude, p, prefix_media, p)
        if include_code:
            dirs += ' "%s/%s/code_cache" "%s/%s/code_cache"' % (prefix_u0, p, prefix_ude, p)
        sb.append('for d in %s; do' % dirs)
        sb.append('  if [ -d "$d" ]; then')
        sb.append('    k=$(du -sk "$d" 2>/dev/null | cut -f1)')
        sb.append('    if [ -n "$k" ]; then TOTAL=$((TOTAL + k)); fi')
        sb.append('    rm -rf "$d"/* "$d"/.[!.]* "$d"/..?* 2>/dev/null')
        sb.append('  fi')
        sb.append('done')
    sb.append('echo "TOTAL_KB=$TOTAL"')
    return "\n".join(sb) + "\n"


def build_du_script(pkgs, prefix_u0, prefix_ude, prefix_media):
    sb = ["for p in %s; do" % " ".join(pkgs), "  a=0",
          '  for d in "%s/$p/cache" "%s/$p/cache" "%s/Android/data/$p/cache"; do' % (prefix_u0, prefix_ude, prefix_media),
          '    if [ -d "$d" ]; then',
          '      k=$(du -sk "$d" 2>/dev/null | cut -f1)',
          '      if [ -n "$k" ]; then a=$((a + k)); fi',
          '    fi', '  done', '  echo "$p $a"', 'done']
    return "\n".join(sb) + "\n"


def main():
    sh("rm -rf %s" % R)
    sh("mkdir -p %s/u0/com.test.a/cache/sub %s/u0/com.test.a/code_cache %s/u0/com.test.a/shared_prefs "
       "%s/u0/com.test.a/databases %s/ude/com.test.a/cache %s/media/Android/data/com.test.a/cache "
       "%s/u0/com.test.b/cache" % (R, R, R, R, R, R, R))
    sh("dd if=/dev/zero of=%s/u0/com.test.a/cache/sub/big bs=1024 count=100 2>/dev/null" % R)
    sh("echo data > %s/u0/com.test.a/cache/a.bin; echo dot > %s/u0/com.test.a/cache/.hidden; "
       "echo x > %s/u0/com.test.a/code_cache/c.bin; echo token > %s/u0/com.test.a/shared_prefs/login.xml; "
       "echo db > %s/u0/com.test.a/databases/chat.db; echo x > %s/ude/com.test.a/cache/d.bin; "
       "echo x > %s/media/Android/data/com.test.a/cache/e.bin; echo y > %s/u0/com.test.b/cache/f.bin"
       % (R, R, R, R, R, R, R, R))

    print("== du script ==")
    du_script = build_du_script(["com.test.a", "com.test.b"], R + "/u0", R + "/ude", R + "/media")
    print(sh_script(du_script).strip())

    print("== clean script (code_cache 不清理) ==")
    out = sh_script(build_clean_script(["com.test.a", "com.test.b"], R + "/u0", R + "/ude", R + "/media", False))
    print(out.strip())

    print("== 检查残留 ==")
    checks = [
        ("u0/com.test.a/cache 内容", "ls -A %s/u0/com.test.a/cache | wc -l" % R),
        ("u0/com.test.a/cache 目录本身存在", "[ -d %s/u0/com.test.a/cache ] && echo yes || echo no" % R),
        ("code_cache 仍在", "ls -A %s/u0/com.test.a/code_cache | tr '\\n' ' '" % R),
        ("shared_prefs/login.xml 仍在", "cat %s/u0/com.test.a/shared_prefs/login.xml" % R),
        ("databases/chat.db 仍在", "ls %s/u0/com.test.a/databases" % R),
        ("ude cache 清空", "ls -A %s/ude/com.test.a/cache | wc -l" % R),
        ("media cache 清空", "ls -A %s/media/Android/data/com.test.a/cache | wc -l" % R),
        ("com.test.b cache 清空", "ls -A %s/u0/com.test.b/cache | wc -l" % R),
    ]
    ok = True
    for name, cmd in checks:
        val = sh(cmd).strip()
        print("%-32s -> %s" % (name, val))
    # 断言
    asserts = {
        "u0/com.test.a/cache 内容": "0", "u0/com.test.a/cache 目录本身存在": "yes",
        "code_cache 仍在": "c.bin", "shared_prefs/login.xml 仍在": "token",
        "databases/chat.db 仍在": "chat.db", "ude cache 清空": "0",
        "media cache 清空": "0", "com.test.b cache 清空": "0",
    }
    for name, cmd in checks:
        if sh(cmd).strip() != asserts[name]:
            ok = False
            print("FAIL:", name)
    print("SANDBOX RESULT:", "PASS" if ok else "FAIL")
    sh("rm -rf %s" % R)
    sys.exit(0 if ok else 1)


if __name__ == "__main__":
    main()
