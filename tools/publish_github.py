# -*- coding: utf-8 -*-
"""
一键发布到 GitHub：
  1) 有 token 时：若仓库不存在则创建（public）
  2) 把本地源码 push 到 git@github.com:<owner>/<repo>（走 SSH，不依赖网页）
  3) 创建/更新 Release（tag 取 APP_VERSION 或参数），上传 dist/ 里的 APK 与 Root 模块 zip

用法：
  set GITHUB_TOKEN=github_pat_xxx    （或把 token 写到 deepclean/.github_token 一行，已在 .gitignore）
  python tools/publish_github.py [--tag v1.2.0] [--no-push] [--no-release]

仅创建 Release/上传附件需要 token；push 走本机 SSH key（~/.ssh/id_ed25519_github）。
"""
import json
import os
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OWNER = "yuanjundi"
REPO = "deepclean"
API = "https://api.github.com"


def read_token():
    tok = os.environ.get("GITHUB_TOKEN", "").strip()
    if tok:
        return tok
    p = os.path.join(ROOT, ".github_token")
    if os.path.isfile(p):
        with open(p, encoding="utf-8") as f:
            return f.read().strip()
    return ""


def api(token, method, url, data=None, ctype="application/json", raw=None, timeout=60):
    body = raw if raw is not None else (json.dumps(data).encode("utf-8") if data is not None else None)
    req = urllib.request.Request(url, data=body, method=method)
    req.add_header("Authorization", "Bearer " + token)
    req.add_header("Accept", "application/vnd.github+json")
    req.add_header("User-Agent", "deepclean-publish")
    if body is not None:
        req.add_header("Content-Type", ctype)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            txt = r.read().decode("utf-8", "replace")
            return r.status, (json.loads(txt) if txt.strip().startswith(("{", "[")) else txt)
    except urllib.error.HTTPError as e:
        txt = e.read().decode("utf-8", "replace")
        try:
            return e.code, json.loads(txt)
        except Exception:
            return e.code, txt


def module_version():
    p = os.path.join(ROOT, "module", "module.prop")
    if os.path.isfile(p):
        for ln in open(p, encoding="utf-8"):
            if ln.startswith("version="):
                return ln.strip().split("=", 1)[1].lstrip("v")
    return "0.0.0"


def asset_name(path, tag):
    """GitHub 附件名只接受 ASCII，中文名会被剥掉只剩符号；统一改成 ASCII 规范名。"""
    base = os.path.basename(path)
    if base.lower().endswith(".apk"):
        return "DeepClean-%s.apk" % tag
    if base.lower().endswith(".zip"):
        return "DeepClean-RootModule-v%s.zip" % module_version()
    return base


def changelog_for(tag):
    ver = tag.lstrip("v")
    p = os.path.join(ROOT, "CHANGELOG.md")
    if not os.path.isfile(p):
        return "更新内容见仓库 CHANGELOG.md"
    lines = open(p, encoding="utf-8").read().splitlines()
    out, on = [], False
    for ln in lines:
        if ln.startswith("## "):
            if on:
                break
            on = ("v" + ver) in ln
            if on:
                out.append("## " + ln[3:])
            continue
        if on:
            out.append(ln)
    return ("\n".join(out).strip() or "更新内容见仓库 CHANGELOG.md")[:6000]


def git(*args):
    p = subprocess.run(["git", "-C", ROOT] + list(args), capture_output=True)
    return p.returncode, (p.stdout + p.stderr).decode("utf-8", "replace").strip()


def ensure_git(tag):
    if not os.path.isdir(os.path.join(ROOT, ".git")):
        git("init", "-b", "main")
    rc, _ = git("rev-parse", "--verify", "HEAD")
    if rc != 0:
        git("add", "-A")
        git("-c", "user.name=yuanjundi", "-c", "user.email=yuanjundi@users.noreply.github.com",
            "commit", "-m", "释放 %s" % tag)
    rc, out = git("remote", "get-url", "origin")
    url = "git@github.com:%s/%s.git" % (OWNER, REPO)
    if rc != 0:
        git("remote", "add", "origin", url)
    elif out.strip() != url:
        git("remote", "set-url", "origin", url)


def main():
    tag = "v1.2.0"
    no_push = "--no-push" in sys.argv
    no_release = "--no-release" in sys.argv
    if "--tag" in sys.argv:
        tag = sys.argv[sys.argv.index("--tag") + 1]

    token = read_token()
    print("token:", "有" if token else "无（只会做本地 git 提交/push，无法创建仓库或 Release）")

    # 1) 仓库
    repo_ok = False
    if token:
        code, info = api(token, "GET", "%s/repos/%s/%s" % (API, OWNER, REPO))
        if code == 404:
            print("仓库不存在，创建 %s/%s …" % (OWNER, REPO))
            code, info = api(token, "POST", API + "/user/repos", {
                "name": REPO,
                "description": "深度清理 DeepClean：Android 深度清理 App（Root / Shizuku shell）+ Magisk/KernelSU/APatch 模块，只清缓存与白名单日志目录，不碰登录信息与聊天数据，支持 GitHub 自动更新",
                "private": False,
                "has_issues": True,
                "has_wiki": False,
                "auto_init": False,
            })
            print("  create ->", code, info.get("full_name") if isinstance(info, dict) else str(info)[:200])
            if code not in (201, 422):
                return 2
            repo_ok = code == 201
        elif code == 200:
            print("仓库已存在：%s" % info.get("html_url"))
            repo_ok = True
        else:
            print("查询仓库失败：", code, str(info)[:200])
    else:
        code, info = api("", "GET", "%s/repos/%s/%s" % (API, OWNER, REPO)) if False else (0, None)
        # 无 token 也能匿名查公开仓库
        try:
            req = urllib.request.Request("%s/repos/%s/%s" % (API, OWNER, REPO), headers={"User-Agent": "deepclean-publish"})
            with urllib.request.urlopen(req, timeout=20) as r:
                repo_ok = r.status == 200
        except Exception:
            repo_ok = False
        print("公开仓库存在：", repo_ok)

    # 2) git commit + push
    ensure_git(tag)
    rc, out = git("status", "--porcelain")
    if out.strip():
        git("add", "-A")
        git("-c", "user.name=yuanjundi", "-c", "user.email=yuanjundi@users.noreply.github.com",
            "commit", "-m", "释放 %s" % tag)
    if not no_push:
        if repo_ok or token:
            rc, out = git("push", "-u", "origin", "main")
            print("git push ->", rc, out.splitlines()[-1] if out else "")
        else:
            print("跳过 push：仓库还不存在（需要 token 创建仓库，或先在 GitHub 上手动新建空仓库 %s/%s）" % (OWNER, REPO))
            rc, out = git("push", "-u", "origin", "main")
            print("尝试 push ->", rc, (out.splitlines()[-1] if out else ""))

    # 3) Release + 附件
    if no_release:
        return 0
    if not token:
        print("未提供 token：无法创建 Release / 上传附件。")
        return 0
    dist = os.path.join(ROOT, "dist")
    assets = []
    for n in sorted(os.listdir(dist)) if os.path.isdir(dist) else []:
        if n.lower().endswith((".apk", ".zip")):
            assets.append(os.path.join(dist, n))
    if not assets:
        print("dist/ 里没有可上传的 APK / ZIP")
        return 0

    code, rel = api(token, "GET", "%s/repos/%s/%s/releases/tags/%s" % (API, OWNER, REPO, tag))
    if code == 200:
        rel_id = rel["id"]
        print("Release 已存在：", rel.get("html_url"))
    else:
        code, rel = api(token, "POST", "%s/repos/%s/%s/releases" % (API, OWNER, REPO), {
            "tag_name": tag,
            "target_commitish": "main",
            "name": "%s · 深度清理" % tag,
            "body": changelog_for(tag),
            "draft": False,
            "prerelease": False,
        })
        if code != 201:
            print("创建 Release 失败：", code, str(rel)[:300])
            return 3
        rel_id = rel["id"]
        print("Release 已创建：", rel.get("html_url"))

    # 已存在的同名附件先删掉（GitHub 只接受 ASCII 附件名，统一用 asset_name 规范化）
    code, old = api(token, "GET", "%s/repos/%s/%s/releases/%s/assets" % (API, OWNER, REPO, rel_id))
    if code == 200 and isinstance(old, list):
        for a in old:
            api(token, "DELETE", "%s/repos/%s/%s/releases/assets/%s" % (API, OWNER, REPO, a["id"]))
            print("删除旧附件：", a.get("name"))

    for path in assets:
        name = asset_name(path, tag)
        ctype = "application/vnd.android.package-archive" if name.endswith(".apk") else "application/zip"
        q = urllib.parse.urlencode({"name": name})
        url = "https://uploads.github.com/repos/%s/%s/releases/%s/assets?%s" % (OWNER, REPO, rel_id, q)
        with open(path, "rb") as f:
            raw = f.read()
        code, res = api(token, "POST", url, raw=raw, ctype=ctype, timeout=300)
        print("上传 %s -> %s %s" % (name, code, res.get("browser_download_url") if isinstance(res, dict) else str(res)[:200]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
