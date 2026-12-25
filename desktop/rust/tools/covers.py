# Yuma Desktop: unofficial desktop port of YumaPlayer.
# GPL-3.0 License | Contributors: see git history
"""Twenty made-up covers for the colour test: fixtures/covers/c01.png to c20.png.

Run once (needs Pillow). The test `tests/colours.rs` holds the colours the old app picked from
exactly these files, so new pictures mean writing those again (see that file)."""

import colorsys
import pathlib
import random

from PIL import Image, ImageDraw, ImageFilter

OUT = pathlib.Path(__file__).resolve().parent.parent / "fixtures" / "covers"


def stripes(colours, size=128):
    image = Image.new("RGB", (size, size))
    draw = ImageDraw.Draw(image)
    width = size / len(colours)
    for index, colour in enumerate(colours):
        draw.rectangle([round(index * width), 0, round((index + 1) * width) - 1, size], fill=colour)
    return image


def gradient(top, bottom, size=128):
    image = Image.new("RGB", (size, size))
    draw = ImageDraw.Draw(image)
    for y in range(size):
        part = y / (size - 1)
        draw.line([0, y, size, y], fill=tuple(round(a + (b - a) * part) for a, b in zip(top, bottom)))
    return image


def hsv(hue, saturation, value):
    return tuple(round(c * 255) for c in colorsys.hsv_to_rgb(hue % 1.0, saturation, value))


def blobs(seed, saturation, value, size=128, height=None, count=14):
    """Soft round patches over a ground, like a photograph in its colours."""
    random.seed(seed)
    height = height or size
    hue = random.random()

    def colour():
        return hsv(hue + random.uniform(-0.3, 0.3), random.uniform(*saturation), random.uniform(*value))

    image = Image.new("RGB", (size, height), colour())
    draw = ImageDraw.Draw(image)
    for _ in range(count):
        x, y = random.uniform(0, size), random.uniform(0, height)
        r = random.uniform(size * 0.08, size * 0.35)
        draw.ellipse([x - r, y - r, x + r, y + r], fill=colour())
    return image.filter(ImageFilter.GaussianBlur(size / 40))


def covers():
    yield stripes([(21, 101, 192), (21, 101, 192), (255, 160, 0)])
    yield gradient((200, 30, 40), (20, 40, 160))
    random.seed(3)
    blocks = Image.new("RGB", (16, 16))
    blocks.putdata([tuple(random.randrange(256) for _ in range(3)) for _ in range(256)])
    yield blocks.resize((128, 128), Image.NEAREST)
    yield gradient((230, 230, 230), (25, 25, 25))
    dark = Image.new("RGB", (128, 128), (6, 6, 8))
    ImageDraw.Draw(dark).ellipse([50, 50, 80, 80], fill=(180, 20, 30))
    yield dark
    light = Image.new("RGB", (128, 128), (250, 250, 250))
    ImageDraw.Draw(light).rectangle([20, 20, 56, 56], fill=(40, 160, 70))
    yield light
    skin = gradient((224, 172, 140), (190, 130, 100))
    ImageDraw.Draw(skin).rectangle([80, 80, 116, 116], fill=(0, 128, 128))
    yield skin
    random.seed(8)
    dots = Image.new("RGB", (128, 128), (40, 40, 48))
    draw = ImageDraw.Draw(dots)
    for _ in range(40):
        x, y, r = random.randrange(128), random.randrange(128), random.randrange(4, 18)
        draw.ellipse([x - r, y - r, x + r, y + r], fill=hsv(random.random(), 0.9, 0.95))
    yield dots
    pair = Image.new("RGB", (128, 128), (90, 20, 120))
    ImageDraw.Draw(pair).ellipse([24, 24, 104, 104], fill=(120, 230, 200))
    yield pair
    yield stripes([(110, 100, 90), (90, 105, 110), (100, 110, 95), (120, 100, 105)])
    sweep = Image.new("RGB", (128, 128))
    sweep.putdata([hsv(x / 128, 0.75, 1 - y / 200) for y in range(128) for x in range(128)])
    yield sweep
    yield blobs(12, (0.5, 0.9), (0.4, 0.9))
    yield blobs(13, (0.4, 1.0), (0.3, 1.0))
    yield blobs(14, (0.5, 1.0), (0.05, 0.4))
    yield blobs(15, (0.1, 0.5), (0.7, 1.0))
    yield blobs(16, (0.25, 0.5), (0.3, 0.6))
    # As large as the covers the brain saves, so that the shrinking is part of the test.
    yield blobs(17, (0.5, 1.0), (0.4, 1.0), size=544)
    yield blobs(18, (0.3, 0.8), (0.2, 0.8), size=544, count=40)
    yield blobs(19, (0.6, 1.0), (0.3, 0.9), size=544, height=306)
    yield blobs(20, (0.0, 0.1), (0.1, 0.9), size=544)


if __name__ == "__main__":
    OUT.mkdir(parents=True, exist_ok=True)
    for number, image in enumerate(covers(), 1):
        image.save(OUT / f"c{number:02}.png", optimize=True)
    print(f"written to {OUT}")
