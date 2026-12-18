#!/usr/bin/env python3
"""Generates 30 plain 4K (3840x2160) subtle-gradient wallpapers for themes/daily-nature-4k.

Each image uses a 5x3 colour mesh upscaled with bicubic interpolation and subtle
micro-dithering so gradients stay smooth on 4K TVs without colour banding.
"""
from pathlib import Path
from PIL import Image, ImageChops

WIDTH, HEIGHT = 3840, 2160
OUT_DIR = Path(__file__).resolve().parent
WALLPAPERS_DIR = OUT_DIR / "wallpapers"


def lerp_rgb(c1, c2, t):
    """Linearly interpolate between two RGB tuples."""
    return tuple(int(round(a + (b - a) * t)) for a, b in zip(c1, c2))


def build_mesh(c_edge, c_mid, c_glow, style):
    """Return 15 RGB stops for a 5x3 control mesh in the given subtle gradient style."""
    if style == "center_glow":
        e, m, g = c_edge, c_mid, c_glow
        return [
            e, lerp_rgb(e, m, 0.5), m, lerp_rgb(e, m, 0.5), e,
            lerp_rgb(e, m, 0.6), m, g, m, lerp_rgb(e, m, 0.6),
            e, lerp_rgb(e, m, 0.5), m, lerp_rgb(e, m, 0.5), e,
        ]
    if style == "diagonal_sweep":
        return [
            c_edge, lerp_rgb(c_edge, c_mid, 0.35), lerp_rgb(c_edge, c_mid, 0.7), c_mid, lerp_rgb(c_mid, c_glow, 0.4),
            lerp_rgb(c_edge, c_mid, 0.3), c_mid, lerp_rgb(c_mid, c_glow, 0.65), c_glow, lerp_rgb(c_mid, c_glow, 0.5),
            lerp_rgb(c_edge, c_mid, 0.5), lerp_rgb(c_mid, c_glow, 0.35), c_glow, lerp_rgb(c_mid, c_glow, 0.6), c_mid,
        ]
    if style == "horizon_wash":
        top = c_edge
        upper = lerp_rgb(c_edge, c_mid, 0.65)
        hor = c_glow
        low = lerp_rgb(c_mid, c_edge, 0.55)
        return [
            top, top, lerp_rgb(top, upper, 0.4), top, top,
            upper, lerp_rgb(upper, hor, 0.6), hor, lerp_rgb(upper, hor, 0.6), upper,
            low, lerp_rgb(low, c_mid, 0.5), c_mid, lerp_rgb(low, c_mid, 0.5), low,
        ]
    if style == "corner_aura":
        return [
            c_edge, lerp_rgb(c_edge, c_mid, 0.3), lerp_rgb(c_edge, c_mid, 0.7), c_mid, lerp_rgb(c_mid, c_glow, 0.5),
            lerp_rgb(c_edge, c_mid, 0.2), lerp_rgb(c_edge, c_mid, 0.6), c_mid, c_glow, lerp_rgb(c_mid, c_glow, 0.8),
            c_edge, lerp_rgb(c_edge, c_mid, 0.4), lerp_rgb(c_mid, c_glow, 0.4), lerp_rgb(c_mid, c_glow, 0.7), c_mid,
        ]
    # soft_vignette: nearly uniform rich plain tone with a gentle edge vignette
    edge = lerp_rgb(c_edge, c_mid, 0.35)
    core = lerp_rgb(c_mid, c_glow, 0.65)
    ring = lerp_rgb(c_mid, c_glow, 0.3)
    return [
        edge, ring, ring, ring, edge,
        ring, core, c_glow, core, ring,
        edge, ring, ring, ring, edge,
    ]


# (name, style, edge_rgb, mid_rgb, glow_rgb)
# Calibrated so every shade is vivid and clearly visible at 0% dim while keeping white UI text crisp.
PALETTES = [
    ("Midnight Cobalt",    "center_glow",    (14, 42, 102),  (28, 86, 174),  (48, 128, 218)),
    ("Emerald Abyss",      "diagonal_sweep", (10, 56, 48),   (20, 108, 84),  (38, 154, 114)),
    ("Crimson Velvet",     "center_glow",    (76, 14, 28),   (134, 24, 46),  (178, 42, 66)),
    ("Amethyst Dusk",      "horizon_wash",   (44, 20, 82),   (86, 42, 146),  (124, 68, 190)),
    ("Oceanic Teal",       "corner_aura",    (10, 62, 78),   (18, 114, 136), (34, 158, 178)),
    ("Amber Sunset",       "horizon_wash",   (78, 36, 12),   (146, 76, 20),  (196, 112, 32)),
    ("Indigo Horizon",     "soft_vignette",  (24, 30, 86),   (44, 56, 142),  (66, 82, 178)),
    ("Jade Lagoon",        "center_glow",    (14, 68, 56),   (26, 122, 96),  (44, 162, 128)),
    ("Terracotta Glow",    "diagonal_sweep", (84, 34, 24),   (146, 64, 44),  (188, 92, 62)),
    ("Arctic Sapphire",    "horizon_wash",   (16, 54, 96),   (32, 104, 166), (56, 144, 208)),
    ("Mulberry Wine",      "center_glow",    (68, 18, 56),   (122, 32, 98),  (162, 52, 128)),
    ("Olive Moss",         "soft_vignette",  (44, 58, 24),   (78, 104, 40),  (104, 136, 56)),
    ("Peacock Cyan",       "diagonal_sweep", (10, 68, 94),   (18, 122, 156), (34, 166, 198)),
    ("Obsidian Slate",     "soft_vignette",  (32, 38, 48),   (56, 66, 82),   (76, 88, 108)),
    ("Copper Bronze",      "corner_aura",    (72, 40, 20),   (132, 76, 36),  (174, 104, 52)),
    ("Violet Nebula",      "center_glow",    (52, 22, 92),   (96, 44, 158),  (136, 72, 202)),
    ("Pacific Marine",     "diagonal_sweep", (14, 48, 94),   (26, 92, 162),  (42, 132, 206)),
    ("Rosewood Dusk",      "horizon_wash",   (82, 30, 46),   (142, 56, 80),  (184, 82, 108)),
    ("Alpine Spruce",      "soft_vignette",  (16, 60, 42),   (30, 106, 72),  (48, 142, 96)),
    ("Golden Ochre",       "center_glow",    (76, 54, 14),   (138, 98, 24),  (182, 132, 36)),
    ("Stormy Steel",       "corner_aura",    (28, 46, 68),   (52, 84, 118),  (74, 114, 154)),
    ("Garnet Ember",       "diagonal_sweep", (78, 18, 18),   (142, 34, 30),  (188, 56, 44)),
    ("Turquoise Mist",     "soft_vignette",  (12, 74, 76),   (22, 128, 128), (38, 168, 164)),
    ("Twilight Lavender",  "horizon_wash",   (42, 42, 92),   (78, 76, 154),  (112, 108, 194)),
    ("Espresso Mocha",     "center_glow",    (56, 36, 26),   (102, 68, 48),  (138, 94, 68)),
    ("Cobalt Sky",         "corner_aura",    (18, 60, 122),  (32, 110, 192), (56, 150, 226)),
    ("Plum Orchid",        "diagonal_sweep", (62, 22, 76),   (112, 42, 136), (154, 66, 178)),
    ("Lagoon Mint",        "horizon_wash",   (14, 72, 64),   (26, 126, 108), (44, 168, 142)),
    ("Sunset Coral",       "center_glow",    (86, 32, 36),   (152, 60, 58),  (198, 88, 76)),
    ("Nordic Aurora",      "diagonal_sweep", (16, 48, 76),   (24, 106, 118), (40, 158, 142)),
]


def render_wallpaper(c_edge, c_mid, c_glow, style):
    """Render a smooth, dithered 4K RGB image."""
    mesh = Image.new("RGB", (5, 3))
    mesh.putdata(build_mesh(c_edge, c_mid, c_glow, style))
    img = mesh.resize((WIDTH, HEIGHT), Image.Resampling.BICUBIC)

    noise = Image.effect_noise((WIDTH, HEIGHT), 1.3)
    pos = noise.point(lambda x: x - 128 if x > 128 else 0)
    neg = noise.point(lambda x: 128 - x if x < 128 else 0)
    img = ImageChops.add(img, Image.merge("RGB", (pos, pos, pos)))
    img = ImageChops.subtract(img, Image.merge("RGB", (neg, neg, neg)))
    return img


def main():
    WALLPAPERS_DIR.mkdir(parents=True, exist_ok=True)
    captions = []
    credits = [
        "# Daily Plain 4K Theme Credits",
        "",
        "A 30-day collection of plain 4K (`3840x2160`) subtle-gradient wallpapers generated from code by `make_wallpapers.py`, released CC0 1.0.",
        "",
    ]

    for idx, (name, style, c_edge, c_mid, c_glow) in enumerate(PALETTES, 1):
        filename = f"{idx:03d}.jpg"
        filepath = WALLPAPERS_DIR / filename
        img = render_wallpaper(c_edge, c_mid, c_glow, style)
        img.save(filepath, "JPEG", quality=92, subsampling=0, optimize=True)
        size_kb = filepath.stat().st_size / 1024.0
        print(f"[{idx:02d}/30] {filename} ({name}, {style}) -> {size_kb:.1f} KB")
        captions.append(f"{filename}\tDay {idx:02d} \u00b7 {name}")
        credits.append(f"- `{filename}`: {name} (4K plain {style.replace('_', ' ')} gradient), CC0 1.0")

    credits.extend([
        "",
        "CC0 1.0: https://creativecommons.org/publicdomain/zero/1.0/",
        "",
    ])

    (WALLPAPERS_DIR / "captions.txt").write_text("\n".join(captions) + "\n", encoding="utf-8")
    (OUT_DIR / "CREDITS.md").write_text("\n".join(credits), encoding="utf-8")
    print("Generated all 30 4K plain wallpapers, captions.txt, and CREDITS.md.")


if __name__ == "__main__":
    main()
