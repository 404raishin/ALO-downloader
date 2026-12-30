#!/usr/bin/env python3
"""Makes alo.ico, every size Windows asks for, from the phone's logo. Needs Pillow."""
from pathlib import Path

from PIL import Image

here = Path(__file__).parent
logo = Image.open(here.parents[1] / "app/src/main/res/drawable-nodpi/alo_logo.png").convert("RGBA")
logo = logo.crop(logo.getbbox())
side = max(logo.size)
square = Image.new("RGBA", (side, side))
square.paste(logo, ((side - logo.width) // 2, (side - logo.height) // 2))
square.resize((256, 256), Image.LANCZOS).save(
    here / "alo.ico", bitmap_format="bmp", sizes=[(n, n) for n in (16, 20, 24, 32, 40, 48, 64, 96, 128, 256)])
