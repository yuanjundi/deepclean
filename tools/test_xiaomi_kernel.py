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
    ("rodin", "红米 Turbo 4 / POCO X7 Pro", "6.6.x (天玑 8400-Ultra)"),
    ("houji", "小米 15 / 15 Pro", "6.6.x (骁龙 8 Elite)"),
    ("eagle", "小米 14 / 14 Pro", "6.6.x (骁龙 8 Gen 3)"),
    ("fuxi", "小米 13 / 13 Pro", "6.1.x / 5.15.x"),
    ("ishtar", "小米 13 Ultra", "6.1.x / 5.15.x"),
    ("cas", "小米 10 Ultra", "4.19 / 4.14 (sm8250)"),
    ("manet", "红米 K70 Pro", "6.6.x (骁龙 8 Gen 3)"),
    ("alioth", "红米 K40 / 小米 10S", "4.19 / 5.10 (骁龙 870)"),
    ("davinci", "红米 K20", "4.14 / 4.19 (骁龙 730)"),
    ("cepheus", "红米 K20 Pro / 小米 9", "4.9 / 4.14 (骁龙 855)"),
    ("sweet", "红米 Note 10 Pro", "4.19 (骁龙 732G)"),
    ("violet", "红米 Note 7 Pro", "4.4 / 4.19 (骁龙 675)"),
    ("lancelot", "红米 10X 4G / 红米 9 / POCO M2", "4.9 / 4.14 (MTK)"),
    ("cactus", "红米 6 / 6A", "4.4 / 4.9 (MTK)"),
    ("frost", "POCO C40", "4.19 (紫光展锐 JR510)"),
    ("venus", "小米 11", "4.19 / 5.4 (骁龙 888)"),
    ("lisa", "小米 11 青春版", "4.19 / 5.4 (骁龙 780G)"),
    ("daumier", "小米 12 Pro", "5.10 (天玑 9000)"),
    ("perseus", "小米 MIX 3", "4.9 (骁龙 845)"),
    ("nitrogen", "小米 MAX3 / Note 3", "4.4 / 4.9 (骁龙 660)"),
]


def is_xiaomi(manufacturer, brand, model, product, device):
    s = " ".join([manufacturer, brand, model, product, device]).lower()
    return any(t in s for t in ["xiaomi", "redmi", "poco", "miui", "hyperos"])


def match_xiaomi_refs(kernel, model, device, product, manufacturer="Xiaomi"):
    if not is_xiaomi(manufacturer, manufacturer, model, product, device):
        return []
    k = kernel.lower()
    dev = " ".join([model, device, product]).lower()
    # 1) 代号 / 机型名命中优先
    by_code = []
    for code, name, kref in XIAOMI_KERNELS:
        chit = code.lower() in dev or any(len(part.strip()) >= 4 and part.strip().lower() in dev for part in name.split("/"))
        if chit:
            by_code.append(code)
    if by_code:
        return by_code
    # 2) 内核主分支兜底，最多 4 个
    out = []
    for code, name, kref in XIAOMI_KERNELS:
        khit = False
        for m in re.finditer(r"\d+\.\d+(?:\.\d+)?", kref):
            p = m.group()
            if k == p or k.startswith(p + ".") or k.startswith(p + "-"):
                khit = True
        if khit:
            out.append(code)
    return out[:4]


cases = [
    # (kernel, model, device, product, manufacturer, expect_chain, expect_refs_contains)
    ("5.10.236-android12-9", "23078PND5G", "garnet", "garnet", "Xiaomi", "5.10", "garnet"),
    ("6.6.30-android15-1-gabc", "24129RT7C", "houji", "houji", "Xiaomi", "6.6", "houji"),
    ("6.6.77-android15-8-gca30f3b4bef6-abogki440974771-4k", "2412DRT0AC", "rodin", "rodin", "Xiaomi", "6.6", "rodin"),
    ("6.6.90-android15-1-gdef", "23127PN0CC", "eagle", "eagle", "Xiaomi", "6.6", "eagle"),
    ("6.1.118-android14-11-ghi", "2211133C", "fuxi", "fuxi", "Xiaomi", "6.1", "fuxi"),
    ("4.19.197-android11-0-gjkl", "M2102K1C", "cas", "cas", "Xiaomi", "4.19", "cas"),
    ("6.6.30-android14-1-gm1", "24094Rad9C", "manet", "manet", "Redmi", "6.6", "manet"),
    ("4.19.197-android11-0-gk40", "M2012K11AC", "alioth", "alioth", "Redmi", "4.19", "alioth"),
    ("4.19.197-android11-0-gsweet", "M2101K7AG", "sweet", "sweet", "Redmi", "4.19", "sweet"),
    ("5.10.198-android12-0-g12pro", "2208122AC", "daumier", "daumier", "Xiaomi", "5.10", "daumier"),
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
