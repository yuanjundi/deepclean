#!/usr/bin/env python3
"""复现 RootTools.chainForKernel / matchXiaomiRefs 的核心逻辑，验证小米内核链扩展。"""
import re

CHAINS = ["6.1.145", "6.1.172", "6.6.118", "6.6.127", "6.12", "6.18",
          "6.6", "6.1", "5.10", "5.15", "5", "4.19", "4.14"]


def chain_for_kernel(release):
    r = release.strip()
    for p in ["6.1.145", "6.1.172", "6.6.118", "6.6.127"]:
        if r.startswith(p):
            return p
    if r.startswith("6.12."):
        return "6.12"
    if r.startswith("6.18"):
        return "6.18"
    if r.startswith("6.6."):
        return "6.6"
    if r.startswith("6.1."):
        return "6.1"
    if r.startswith("5.10"):
        return "5.10"
    if r.startswith("5.15"):
        return "5.15"
    if r.startswith("5."):
        return "5"
    if r.startswith("4.19"):
        return "4.19"
    if r.startswith("4.14"):
        return "4.14"
    return None


XIAOMI_KERNELS = [
    ("garnet", "红米 Note 13 Pro 4G", "5.10.236-android12-9"),
    ("cas", "小米 10 Ultra", "4.19 / 4.14 (sm8250)"),
    ("houji", "小米 15 / 15 Pro", "6.6.x (骁龙 8 Elite)"),
    ("eagle", "小米 14 / 14 Pro", "6.6.x (骁龙 8 Gen 3)"),
    ("fuxi", "小米 13 / 13 Pro", "6.1.x / 5.15.x"),
]


def is_xiaomi(manufacturer, brand, model, product, device):
    s = " ".join([manufacturer, brand, model, product, device]).lower()
    return any(t in s for t in ["xiaomi", "redmi", "poco", "miui", "hyperos"])


def match_xiaomi_refs(kernel, model, device, product, manufacturer="Xiaomi"):
    if not is_xiaomi(manufacturer, manufacturer, model, product, device):
        return []
    k = kernel.lower()
    dev = " ".join([model, device, product]).lower()
    out = []
    for code, name, kref in XIAOMI_KERNELS:
        khit = False
        for m in re.finditer(r"\d+\.\d+(?:\.\d+)?", kref):
            p = m.group()
            if k == p or k.startswith(p + ".") or k.startswith(p + "-"):
                khit = True
        chit = code.lower() in dev or name.lower() in dev or any(part.lower() in dev for part in name.split("/"))
        if khit or chit:
            out.append(code)
    return out


cases = [
    # (kernel, model, device, product, manufacturer, expect_chain, expect_refs_contains)
    ("5.10.236-android12-9", "23078PND5G", "garnet", "garnet", "Xiaomi", "5.10", "garnet"),
    ("6.6.30-android15-1-gabc", "24129RT7C", "houji", "houji", "Xiaomi", "6.6", "houji"),
    ("6.6.90-android15-1-gdef", "23127PN0CC", "eagle", "eagle", "Xiaomi", "6.6", "eagle"),
    ("6.1.118-android14-11-ghi", "2211133C", "fuxi", "fuxi", "Xiaomi", "6.1", "fuxi"),
    ("4.19.197-android11-0-gjkl", "M2102K1C", "cas", "cas", "Xiaomi", "4.19", "cas"),
    # 精确链仍优先
    ("6.6.118-android15-abc", "PGM10", "reno17pro", "reno17pro", "OPPO", "6.6.118", None),
    ("6.1.145-android14-abc", "V2307A", "pd2307", "pd2307", "vivo", "6.1.145", None),
    # 非小米厂商不误报
    ("6.1.90-android15-qemu", "MuMu", "mumu", "mumu", "MuMu", "6.1", None),
]

pass_n = 0
for kernel, model, device, product, mfr, exp_chain, exp_ref in cases:
    c = chain_for_kernel(kernel)
    refs = match_xiaomi_refs(kernel, model, device, product, mfr)
    ok = (c == exp_chain) and (exp_ref is None or exp_ref in refs)
    print(f"[{'PASS' if ok else 'FAIL'}] kernel={kernel:34s} chain={str(c):8s} refs={refs} "
          f"(expect chain={exp_chain}, ref={exp_ref})")
    if ok:
        pass_n += 1

print(f"\n{pass_n}/{len(cases)} passed")
if pass_n != len(cases):
    raise SystemExit(1)
