"""Generate neutral third-party earbud artwork for the native popup (dev asset generator)."""
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
RAW = ROOT / "app" / "src" / "main" / "res" / "raw"
RAW.mkdir(parents=True, exist_ok=True)

BODY = (218, 222, 229, 255)
EDGE = (122, 128, 141, 255)
CORE = (160, 167, 181, 255)
HI = (244, 246, 250, 255)


def canvas(w, h):
    s = 3
    img = Image.new("RGBA", (w * s, h * s), (0, 0, 0, 0))
    return img, ImageDraw.Draw(img), s


def finish(img, w, h, name):
    img.resize((w, h), Image.LANCZOS).save(RAW / name, "PNG", optimize=True)


def draw_case(d, s, ox=0, oy=0, scale=1.0):
    def box(x, y):
        return ((ox + x * scale) * s, (oy + y * scale) * s)
    x0, y0 = box(88, 110); x1, y1 = box(352, 382)
    d.rounded_rectangle((x0, y0, x1, y1), radius=82 * s * scale, fill=BODY,
                        outline=EDGE, width=9 * s)
    d.line((*box(104, 172), *box(336, 172)), fill=EDGE, width=7 * s)
    d.rounded_rectangle((*box(122, 190), *box(318, 344)), radius=52 * s * scale,
                        fill=(198, 204, 214, 255), outline=EDGE, width=6 * s)
    d.ellipse((*box(160, 240), *box(230, 312)), fill=HI, outline=EDGE, width=6 * s)
    d.ellipse((*box(214, 240), *box(284, 312)), fill=HI, outline=EDGE, width=6 * s)
    d.ellipse((*box(216, 150), *box(224, 158)), fill=(90, 96, 110, 255))


def draw_bud(d, s, ox=0, oy=0, scale=1.0, mirror=False):
    def box(x, y):
        if mirror:
            x = 218 - x
        return ((ox + x * scale) * s, (oy + y * scale) * s)
    def xy(x0, y0, x1, y1):
        a = box(x0, y0); b = box(x1, y1)
        return (min(a[0], b[0]), min(a[1], b[1]), max(a[0], b[0]), max(a[1], b[1]))
    d.ellipse(xy(62, 62, 156, 156), fill=BODY, outline=EDGE, width=8 * s)
    d.ellipse(xy(82, 82, 136, 136), fill=CORE, outline=EDGE, width=5 * s)
    d.rounded_rectangle(xy(101, 140, 137, 286), radius=17 * s * scale,
                        fill=BODY, outline=EDGE, width=8 * s)
    d.ellipse(xy(106, 62, 120, 76), fill=EDGE)
    d.ellipse(xy(64, 64, 74, 74), fill=HI)


# Case
img, d, s = canvas(440, 440)
draw_case(d, s, 0, 0, 1.0)
finish(img, 440, 440, "generic_case.png")

# Left bud
img, d, s = canvas(220, 320)
draw_bud(d, s, 0, 0, 1.0, mirror=False)
finish(img, 220, 320, "generic_bud_left.png")

# Right bud
img, d, s = canvas(220, 320)
draw_bud(d, s, 0, 0, 1.0, mirror=True)
finish(img, 220, 320, "generic_bud_right.png")

# Pair artwork
img, d, s = canvas(720, 500)
draw_bud(d, s, -10, 110, 0.8, mirror=False)
draw_bud(d, s, 470, 110, 0.8, mirror=True)
draw_case(d, s, 175, 30, 0.8)
finish(img, 720, 500, "generic_art.png")

print("generated generic artwork:", ", ".join(p.name for p in sorted(RAW.glob("generic_*.png"))))