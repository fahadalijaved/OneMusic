#!/usr/bin/env python3
"""Builds the two open fonts OneMusic ships in place of fonts its libraries bring that may not be redistributed.

  app/src/main/assets/sesl_indexscroll_group_font.ttf
      The SESL index scroller (sesl.androidx.indexscroll) loads a font of this name from the app's assets for its "group" mark
      (U+1F465). The library's own copy is all rights reserved; the app's asset of the same name replaces it in the APK. This one
      holds a single glyph drawn from the group outline icon of the One UI icons (io.github.oneuiproject:icons, MIT License, by Yanndroid
      and BlackMesa123), sized like the original glyph.

  app/src/main/res/font/roboto_bold_latin.ttf
      Roboto Bold 2.138 (Christian Robertson for Google, Apache License 2.0; the copy in AOSP's external/roboto-fonts), cut down to
      Latin characters. res/font/samsungsharpsans_bold.xml points the font resource of that name, which oneui-design's (unused)
      splash layout uses and whose library file is all rights reserved, at it.

Needs fontTools and skia-pathops (pip install fonttools skia-pathops). Usage:
  tools/fonts/build_fonts.py ROBOTO_BOLD_TTF
"""
import sys
from pathlib import Path

import pathops

from fontTools.fontBuilder import FontBuilder
from fontTools.pens.cu2quPen import Cu2QuPen
from fontTools.pens.transformPen import TransformPen
from fontTools.pens.ttGlyphPen import TTGlyphPen
from fontTools.subset import Options, Subsetter
from fontTools.svgLib.path import parse_path
from fontTools.ttLib import TTFont

ROOT = Path(__file__).resolve().parents[2]

# ic_oui_group_outline (One UI icons 1.1.0, MIT License, Copyright (c) Yanndroid and BlackMesa123): a 24 x 24 viewport, y pointing
# down, drawn as a stroke with round caps and joins.
GROUP_ICON = (
    "M14.223,17.337c0,-2.432 -2.43,-4.69 -5.428,-4.69 -2.997,0 -5.426,2.258 -5.426,4.69v1.027a1,1 0,0 0,1 1h8.854a1,1 0,0 0,1 "
    "-1v-1.027zM11.67,7.51a2.876,2.876 0,0 1,-2.875 2.876A2.875,2.875 0,1 1,11.67 7.51zM18.415,8.664a2.119,2.119 0,1 1,-4.237 "
    "-0.001,2.119 2.119,0 0,1 4.237,0.001zM13.223,19.364h6.408a1,1 0,0 0,1 -1L20.631,16.98c0,-1.943 -1.94,-3.745 -4.334,-3.745"
    "a4.62,4.62 0,0 0,-3.22 1.288"
)
STROKE = 1.0  # thinner than the icon's 1.5: the glyph is drawn at text size, and the replaced one is as light
ADVANCE, GLYPH_HEIGHT = 879, 724  # where the replaced font put its glyph (units per em 1000)


def group_font(out: Path) -> None:
    # The stroke as filled outlines, in viewport units.
    stroked = pathops.Path()
    parse_path(GROUP_ICON, stroked.getPen())
    stroked.stroke(STROKE, pathops.LineCap.ROUND_CAP, pathops.LineJoin.ROUND_JOIN, 4)
    stroked.convertConicsToQuads(0.01)
    stroked.simplify(fix_winding=True)
    left, top, right, bottom = stroked.bounds
    scale = GLYPH_HEIGHT / (bottom - top)
    x0 = (ADVANCE - (right - left) * scale) / 2
    # Viewport (x, y down) -> font units (x, y up), the icon's bottom on the baseline.
    transform = (scale, 0, 0, -scale, x0 - left * scale, bottom * scale)
    pen = TTGlyphPen(None)
    stroked.draw(TransformPen(Cu2QuPen(pen, max_err=0.5, reverse_direction=True), transform))
    glyph = pen.glyph()

    fb = FontBuilder(1000, isTTF=True)
    fb.setupGlyphOrder([".notdef", "group"])
    fb.setupCharacterMap({0x1F465: "group"})
    fb.setupGlyf({".notdef": TTGlyphPen(None).glyph(), "group": glyph})
    fb.setupHorizontalMetrics({".notdef": (500, 0), "group": (ADVANCE, round(x0))})
    fb.setupHorizontalHeader(ascent=928, descent=-244)
    fb.setupNameTable({
        "copyright": "Glyph from the One UI icons, Copyright (c) Yanndroid and BlackMesa123. Font made for OneMusic by "
                     "fahadalijaved, 2026.",
        "familyName": "OneMusic Index Group",
        "styleName": "Regular",
        "uniqueFontIdentifier": "OneMusic Index Group Regular 1.000",
        "fullName": "OneMusic Index Group Regular",
        "version": "Version 1.000",
        "psName": "OneMusicIndexGroup-Regular",
        "licenseDescription": "Licensed under the MIT License.",
        "licenseInfoURL": "https://opensource.org/license/mit",
    })
    fb.setupOS2(sTypoAscender=750, sTypoDescender=-250, sTypoLineGap=0, usWinAscent=928, usWinDescent=244)
    fb.setupPost()
    fb.font["head"].fontRevision = 1.0
    fb.save(str(out))


def roboto_latin(source: Path, out: Path) -> None:
    font = TTFont(str(source))
    options = Options()
    options.name_IDs = ["*"]  # keeps the copyright and the licence lines
    options.name_languages = ["*"]
    options.layout_features = ["*"]
    options.notdef_outline = True
    subsetter = Subsetter(options)
    latin = list(range(0x20, 0x7F)) + list(range(0xA0, 0x100)) + list(range(0x2010, 0x2028)) + \
        list(range(0x2030, 0x203B)) + [0x20AC, 0x2122]
    subsetter.populate(unicodes=latin)
    subsetter.subset(font)
    font.save(str(out))


def main() -> None:
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    group_font(ROOT / "app/src/main/assets/sesl_indexscroll_group_font.ttf")
    roboto_latin(Path(sys.argv[1]), ROOT / "app/src/main/res/font/roboto_bold_latin.ttf")


if __name__ == "__main__":
    main()
