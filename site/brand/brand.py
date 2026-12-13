#!/usr/bin/env -S uv run --script
# /// script
# requires-python = ">=3.11"
# dependencies = ["fonttools[woff]==4.69.1"]
# ///
"""Draws the SVG files of the brand: mark, lockups and avatar. Run it with `make site/brand`.

The arch is the one of the app icon. The name is set in the display font of the site and
outlined to paths, so that no file needs a font.
"""
from pathlib import Path

from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

HERE = Path(__file__).parent
COAL, PAPER, RED, CREAM = "#141412", "#f6f3ea", "#e23a22", "#fffbf2"

# The arch on its own grid, 24 wide and 30 high, as in ../favicon.svg.
ARCH = (
    f'<path fill="{RED}" d="M0 30V12a12 12 0 0 1 24 0v18z"/>'
    f'<path fill="{CREAM}" d="M8 17h8v2.5H8zM8 22.5h8V25H8z"/>'
)


def number(value):
    return f"{value:.2f}".rstrip("0").rstrip(".")


def name(height, x, baseline):
    """CABOOSE as a path, with capitals of this height. Returns the path and its right edge."""
    font = TTFont(HERE.parent / "assets/fonts/archivo-display.woff2")
    glyphs, letters = font.getGlyphSet(), font.getBestCmap()
    flat = BoundsPen(glyphs)
    glyphs[letters[ord("B")]].draw(flat)
    scale = height / flat.bounds[3]
    path, ink = SVGPathPen(glyphs, ntos=number), BoundsPen(glyphs)
    for i, letter in enumerate("CABOOSE"):
        glyph = glyphs[letters[ord(letter)]]
        if i == 0:
            first = BoundsPen(glyphs)
            glyph.draw(first)
            x -= first.bounds[0] * scale
        for pen in (path, ink):
            glyph.draw(TransformPen(pen, (scale, 0, 0, -scale, x, baseline)))
        x += glyph.width * scale
    return path.getCommands(), ink.bounds[2]


def write(file, box, body):
    size = " ".join(number(v) for v in box)
    (HERE / file).write_text(
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{size}" '
        f'width="{number(box[2])}" height="{number(box[3])}" role="img" aria-label="Caboose">'
        f"<title>Caboose</title>{body}</svg>\n"
    )


write("mark.svg", (0, 0, 24, 30), ARCH)
for ground, ink in (("light", COAL), ("dark", PAPER)):
    path, right = name(84, 124, 102)
    write(
        f"lockup-on-{ground}.svg",
        (0, 0, round(right), 120),
        f'<g transform="scale(4)">{ARCH}</g><path fill="{ink}" d="{path}"/>',
    )
write(
    "avatar.svg",
    (0, 0, 512, 512),
    f'<path fill="{COAL}" d="M0 0h512v512H0z"/><g transform="translate(112 76) scale(12)">{ARCH}</g>',
)
