"""Draws the Yuma Desktop icon candidates (task 8.1) with Pillow, at 1024 px, then shrinks them.

Usage: python -I make_icons.py <out folder> [name]
 - no name: writes candidate-A/B/C.png and a contact sheet
 - name (A, B or C): writes that design as icon.png (1024) and icon.ico (16-256)
"""
import math
import os
import sys

from PIL import Image, ImageDraw

S = 1024
SS = 2  # draw at twice the size, then shrink: smooth edges
CORAL = (237, 85, 100)  # the app's own default colour, 0xED5564
CORAL_LIGHT = (246, 116, 128)
CORAL_DARK = (214, 58, 76)
INK = (28, 28, 30)
WHITE = (255, 255, 255)


def gradient(top, bottom):
    img = Image.new("RGB", (S * SS, S * SS))
    px = ImageDraw.Draw(img)
    for y in range(S * SS):
        t = y / (S * SS - 1)
        px.line([(0, y), (S * SS, y)], fill=tuple(round(a + (b - a) * t) for a, b in zip(top, bottom)))
    return img


def squircle_mask(margin=48, radius=230):
    mask = Image.new("L", (S * SS, S * SS), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [margin * SS, margin * SS, (S - margin) * SS - 1, (S - margin) * SS - 1], radius=radius * SS, fill=255
    )
    return mask


def rounded_polygon(draw, points, fill, r):
    """A polygon with rounded corners: filled, then outlined with a round pen of radius r."""
    pts = [(x * SS, y * SS) for x, y in points]
    draw.polygon(pts, fill=fill)
    for i in range(len(pts)):
        a, b = pts[i], pts[(i + 1) % len(pts)]
        draw.line([a, b], fill=fill, width=int(2 * r * SS))
        draw.ellipse([a[0] - r * SS, a[1] - r * SS, a[0] + r * SS, a[1] + r * SS], fill=fill)


def inset_triangle(cx, cy, size, inset):
    """A right-pointing triangle centred (by its middle of mass) at cx, cy; corners pulled in by inset."""
    h = size
    w = size * 0.87
    left, right = cx - w / 3, cx + 2 * w / 3
    pts = [(left, cy - h / 2), (right, cy), (left, cy + h / 2)]
    out = []
    mx = sum(p[0] for p in pts) / 3
    my = sum(p[1] for p in pts) / 3
    for x, y in pts:
        d = math.hypot(x - mx, y - my)
        out.append((x + (mx - x) * inset / d, y + (my - y) * inset / d))
    return out


def base(top, bottom):
    img = gradient(top, bottom)
    out = Image.new("RGBA", img.size, (0, 0, 0, 0))
    out.paste(img, (0, 0), squircle_mask())
    return out


def finish(img):
    return img.resize((S, S), Image.LANCZOS)


def design_a():
    """Coral square with one big white play button."""
    img = base(CORAL_LIGHT, CORAL_DARK)
    d = ImageDraw.Draw(img)
    rounded_polygon(d, inset_triangle(512 + 12, 512, 470, 60), WHITE, 60)
    return finish(img)


def design_b():
    """Dark square with five sound bars that read as a Y-shaped crown: coral and white, no play button."""
    img = base((46, 46, 50), (20, 20, 22))
    d = ImageDraw.Draw(img)
    heights = [300, 520, 700, 520, 300]
    colours = [CORAL, CORAL_LIGHT, WHITE, CORAL_LIGHT, CORAL]
    bar, gap = 96, 38
    total = 5 * bar + 4 * gap
    x0 = (S - total) / 2
    for i, (h, c) in enumerate(zip(heights, colours)):
        x = x0 + i * (bar + gap)
        y0, y1 = 512 - h / 2, 512 + h / 2
        d.rounded_rectangle([x * SS, y0 * SS, (x + bar) * SS, y1 * SS], radius=bar / 2 * SS, fill=c)
    return finish(img)


def design_c():
    """Coral square with a bold white Y."""
    img = base(CORAL_LIGHT, CORAL_DARK)
    d = ImageDraw.Draw(img)
    w = 138 * SS
    top_l, top_r, join, foot = (292, 258), (732, 258), (512, 548), (512, 786)
    for a, b in ((top_l, join), (top_r, join), (join, foot)):
        a = (a[0] * SS, a[1] * SS)
        b = (b[0] * SS, b[1] * SS)
        d.line([a, b], fill=WHITE, width=w)
        for p in (a, b):
            d.ellipse([p[0] - w / 2, p[1] - w / 2, p[0] + w / 2, p[1] + w / 2], fill=WHITE)
    return finish(img)


DESIGNS = {"A": design_a, "B": design_b, "C": design_c}


def save_ico(img, path):
    sizes = [(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)]
    img.save(path, format="ICO", sizes=sizes)


if __name__ == "__main__":
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    if len(sys.argv) > 2:
        img = DESIGNS[sys.argv[2].upper()]()
        img.save(os.path.join(out, "icon.png"))
        save_ico(img, os.path.join(out, "icon.ico"))
        print("wrote icon.png and icon.ico for", sys.argv[2])
    else:
        sheet = Image.new("RGBA", (3 * 420 + 40, 420 + 130), (244, 244, 246, 255))
        for i, (name, make) in enumerate(DESIGNS.items()):
            img = make()
            img.save(os.path.join(out, f"candidate-{name}.png"))
            x = 20 + i * 420
            sheet.alpha_composite(img.resize((380, 380), Image.LANCZOS), (x, 10))
            for j, size in enumerate((64, 32, 16)):
                small = img.resize((size, size), Image.LANCZOS)
                sheet.alpha_composite(small, (x + 20 + j * 100, 410 + (64 - size) // 2))
        sheet.save(os.path.join(out, "candidates.png"))
        print("wrote candidates")
