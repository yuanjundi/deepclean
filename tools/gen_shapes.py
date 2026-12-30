# -*- coding: utf-8 -*-
"""生成 res/drawable 下的形状与矢量图标（纯文本 XML）。"""
import os

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "android", "app", "src", "main", "res")
DRAWABLE = os.path.join(ROOT, "drawable")
os.makedirs(DRAWABLE, exist_ok=True)

SHAPES = {
    "bg_hero.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <gradient android:angle="315" android:startColor="@color/hero_start"
        android:centerColor="@color/hero_mid" android:endColor="@color/hero_end" android:type="linear" />
    <corners android:bottomLeftRadius="32dp" android:bottomRightRadius="32dp" />
</shape>
""",
    "bg_result_gradient.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <gradient android:angle="315" android:startColor="@color/hero_start" android:endColor="@color/hero_end" />
    <corners android:radius="20dp" />
</shape>
""",
    "bg_status_mask.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <gradient android:angle="0" android:startColor="@color/hero_start"
        android:centerColor="#13BFA3" android:endColor="@color/hero_mid" />
</shape>
""",
    "bg_card_gradient.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <gradient android:angle="315" android:startColor="@color/hero_start"
        android:centerColor="@color/hero_mid" android:endColor="@color/hero_end" />
    <corners android:radius="24dp" />
</shape>
""",
    "bg_chip_glass.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#30FFFFFF" />
    <corners android:radius="20dp" />
</shape>
""",
    "bg_circle_glass.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="#2BFFFFFF" />
</shape>
""",
    "bg_circle_surface.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="@color/surface" />
    <stroke android:width="1dp" android:color="@color/card_stroke" />
</shape>
""",
    "bg_badge_safe.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="@color/icon_bg_mint" />
    <corners android:radius="6dp" />
</shape>
""",
    "bg_badge_warn.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="@color/icon_bg_amber" />
    <corners android:radius="6dp" />
</shape>
""",
    "bg_badge_neutral.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="@color/surface_alt" />
    <corners android:radius="6dp" />
</shape>
""",
    "bg_dot_white.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="#FFFFFFFF" />
</shape>
""",
    "bg_dot_amber.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="@color/warning" />
</shape>
""",
    "bg_dot_grey.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="#99FFFFFF" />
</shape>
""",
    "bg_icon_tile_white.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#26FFFFFF" />
    <corners android:radius="14dp" />
</shape>
""",
    "bg_step_num.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="@color/brand_soft" />
</shape>
""",
    "bg_note.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="@color/warning_soft" />
    <corners android:radius="12dp" />
</shape>
""",
    "bg_note_info.xml": """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="@color/brand_soft" />
    <corners android:radius="12dp" />
</shape>
""",
}

for name, body in SHAPES.items():
    with open(os.path.join(DRAWABLE, name), "w", encoding="utf-8") as f:
        f.write(body)

# 圆形底色（薄荷/蓝/琥珀/紫）
for n in ("mint", "blue", "amber", "violet"):
    body = """<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="@color/icon_bg_%s" />
</shape>
""" % n
    with open(os.path.join(DRAWABLE, "bg_circle_%s.xml" % n), "w", encoding="utf-8") as f:
        f.write(body)


def stroke_icon(paths, size=24, width=2.0, color="#FF000000"):
    """线性图标（stroke 风格）"""
    body = []
    for p in paths:
        body.append('    <path android:fillColor="#00000000" android:strokeColor="%s" android:strokeWidth="%s" '
                    'android:strokeLineCap="round" android:strokeLineJoin="round" android:pathData="%s" />' % (color, width, p))
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n'
            + "\n".join(body) + "\n</vector>\n")


def fill_icon(paths, color="#FF000000"):
    body = []
    for p in paths:
        body.append('    <path android:fillColor="%s" android:pathData="%s" />' % (color, p))
    return ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n'
            + "\n".join(body) + "\n</vector>\n")


ICONS = {}
ICONS["ic_back.xml"] = stroke_icon(["M15,4.5 L7.5,12 L15,19.5"], width=2.4)
ICONS["ic_chevron.xml"] = stroke_icon(["M9.5,6 L15.5,12 L9.5,18"], width=2.2)
ICONS["ic_sparkle.xml"] = fill_icon([
    "M11,3 L13.1,9.9 L20,12 L13.1,14.1 L11,21 L8.9,14.1 L2,12 L8.9,9.9 Z",
    "M19,2.5 L19.8,4.7 L22,5.5 L19.8,6.3 L19,8.5 L18.2,6.3 L16,5.5 L18.2,4.7 Z",
])
ICONS["ic_cache.xml"] = stroke_icon([
    "M4,7.5 L12,3.5 L20,7.5 L20,16.5 L12,20.5 L4,16.5 Z",
    "M4,7.5 L12,11.5 L20,7.5",
    "M12,11.5 L12,20.5",
], width=2.0)
ICONS["ic_trash.xml"] = stroke_icon([
    "M4,7 L20,7",
    "M9,7 L9,4.5 L15,4.5 L15,7",
    "M6.5,7 L7.5,19.5 L16.5,19.5 L17.5,7",
    "M10,11 L10.4,15.5",
    "M14,11 L13.6,15.5",
], width=2.0)
ICONS["ic_bolt.xml"] = fill_icon([
    "M13.2,2.2 L4.6,13.6 L11,13.6 L10.2,21.8 L19.4,10 L12.8,10 Z",
])
ICONS["ic_shield.xml"] = stroke_icon([
    "M12,3 L19.5,6 L19.5,11.5 C19.5,16.1 16.3,19.8 12,21 C7.7,19.8 4.5,16.1 4.5,11.5 L4.5,6 Z",
    "M8.6,12 L11,14.5 L15.4,9.6",
], width=2.0)
ICONS["ic_ram.xml"] = stroke_icon([
    "M7,7 L17,7 A1.5,1.5 0 0,1 18.5,8.5 L18.5,15.5 A1.5,1.5 0 0,1 17,17 L7,17 A1.5,1.5 0 0,1 5.5,15.5 L5.5,8.5 A1.5,1.5 0 0,1 7,7 Z",
    "M9.5,4.5 L9.5,7", "M14.5,4.5 L14.5,7",
    "M9.5,17 L9.5,19.5", "M14.5,17 L14.5,19.5",
    "M3.5,10.5 L5.5,10.5", "M3.5,13.5 L5.5,13.5",
    "M18.5,10.5 L20.5,10.5", "M18.5,13.5 L20.5,13.5",
], width=1.9)
ICONS["ic_log.xml"] = stroke_icon([
    "M6.5,3.5 L14.5,3.5 L18.5,7.5 L18.5,20.5 L6.5,20.5 Z",
    "M14.5,3.5 L14.5,7.5 L18.5,7.5",
    "M9.3,12 L15.7,12", "M9.3,15.5 L15.7,15.5",
], width=1.9)
ICONS["ic_storage.xml"] = stroke_icon([
    "M7,3.5 L15,3.5 L19.5,8 L19.5,20.5 L4.5,20.5 L4.5,3.5 Z",
    "M8.5,8.5 L8.5,11.5", "M12,8.5 L12,11.5", "M15.5,8.5 L15.5,11.5",
], width=1.9)
ICONS["ic_apps.xml"] = stroke_icon([
    "M5,5 L10.3,5 L10.3,10.3 L5,10.3 Z", "M13.7,5 L19,5 L19,10.3 L13.7,10.3 Z",
    "M5,13.7 L10.3,13.7 L10.3,19 L5,19 Z", "M13.7,13.7 L19,13.7 L19,19 L13.7,19 Z",
], width=1.9)
ICONS["ic_info.xml"] = stroke_icon([
    "M12,3 A9,9 0 1,0 12,21 A9,9 0 1,0 12,3 Z",
    "M12,11 L12,16.5",
], width=1.9).replace("</vector>", '    <path android:fillColor="#FF000000" android:pathData="M12,7.4 A1.15,1.15 0 1,0 12,9.7 A1.15,1.15 0 1,0 12,7.4 Z" />\n</vector>')
ICONS["ic_check.xml"] = stroke_icon(["M5,12.5 L10,17.5 L19,7.5"], width=2.4)
ICONS["ic_warning.xml"] = fill_icon([
    "M12,2.8 L22.2,20.2 L1.8,20.2 Z",
]).replace("</vector>", '')
# 三角形感叹号：描边版本更清晰
ICONS["ic_warning.xml"] = stroke_icon([
    "M12,4 L21,19.5 L3,19.5 Z",
    "M12,10 L12,14.2",
], width=1.9).replace("</vector>", '    <path android:fillColor="#FF000000" android:pathData="M12,16.4 A1.05,1.05 0 1,0 12,18.5 A1.05,1.05 0 1,0 12,16.4 Z" />\n</vector>')
ICONS["ic_broom.xml"] = stroke_icon([
    "M14.5,3.5 L20.5,9.5",
    "M13,6 L18,11",
    "M11.5,8.8 L15.2,12.5 L11.5,16.2 L5,20 L4,19 L7.8,12.5 Z",
], width=1.9)
ICONS["ic_refresh.xml"] = stroke_icon([
    "M19.5,12 A7.5,7.5 0 1,1 17.3,6.7",
    "M17.6,3.2 L17.6,7.2 L13.6,7.2",
], width=2.0)
ICONS["ic_external.xml"] = stroke_icon([
    "M13,5 L19,5 L19,11",
    "M19,5 L10.5,13.5",
    "M17,14.5 L17,19.5 L4.5,19.5 L4.5,7 L9.5,7",
], width=2.0)
ICONS["ic_rocket.xml"] = stroke_icon([
    "M12,3 C15.2,4.6 17,7.7 17,11.4 L17,14.5 L7,14.5 L7,11.4 C7,7.7 8.8,4.6 12,3 Z",
    "M9.7,10.6 A1.6,1.6 0 1,0 14.2,10.6 A1.6,1.6 0 1,0 9.7,10.6 Z",
    "M9.5,14.5 L8.5,18.5 L11,17.3",
    "M14.5,14.5 L15.5,18.5 L13,17.3",
], width=1.9)
ICONS["ic_layers.xml"] = stroke_icon([
    "M12,3.5 L21,8.2 L12,12.9 L3,8.2 Z",
    "M4.5,12 L12,15.8 L19.5,12",
    "M4.5,15.8 L12,19.6 L19.5,15.8",
], width=1.9)
ICONS["ic_phone.xml"] = stroke_icon([
    "M8,2.8 L16,2.8 A1.5,1.5 0 0,1 17.5,4.3 L17.5,19.7 A1.5,1.5 0 0,1 16,21.2 L8,21.2 A1.5,1.5 0 0,1 6.5,19.7 L6.5,4.3 A1.5,1.5 0 0,1 8,2.8 Z",
    "M10.8,18.3 L13.2,18.3",
], width=1.9)

for name, body in ICONS.items():
    with open(os.path.join(DRAWABLE, name), "w", encoding="utf-8") as f:
        f.write(body)

# 启动图标（自适应图标前景，108x108）
fg = """<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <path android:fillColor="#FFFFFFFF"
        android:pathData="M54,24 L60.6,44.4 L81,51 L60.6,57.6 L54,78 L47.4,57.6 L27,51 L47.4,44.4 Z" />
    <path android:fillColor="#CCFFFFFF"
        android:pathData="M73,27 L75.4,33.6 L82,36 L75.4,38.4 L73,45 L70.6,38.4 L64,36 L70.6,33.6 Z" />
    <path android:fillColor="#99FFFFFF"
        android:pathData="M33,66 L34.7,70.3 L39,72 L34.7,73.7 L33,78 L31.3,73.7 L27,72 L31.3,70.3 Z" />
</vector>
"""
with open(os.path.join(DRAWABLE, "ic_launcher_foreground.xml"), "w", encoding="utf-8") as f:
    f.write(fg)

MIPMAP = os.path.join(ROOT, "mipmap-anydpi-v26")
os.makedirs(MIPMAP, exist_ok=True)
ADAPTIVE = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_bg" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
</adaptive-icon>
"""
for n in ("ic_launcher.xml", "ic_launcher_round.xml"):
    with open(os.path.join(MIPMAP, n), "w", encoding="utf-8") as f:
        f.write(ADAPTIVE)

print("generated", len(SHAPES) + 4 + len(ICONS) + 3, "files")
