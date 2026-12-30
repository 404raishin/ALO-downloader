#!/usr/bin/env python3
"""Makes alo.ico, every size Windows asks for, and the installer's two pictures from the phone's logo.
Needs Pillow."""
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


def picture(name, size, logo_size, at):
    page = Image.new("RGB", size, "white")
    small = square.resize((logo_size, logo_size), Image.LANCZOS)
    page.paste(small, at, small)
    page.save(here.parent / "installer" / name)


# The sizes WiX asks for; the texts are to the right of the first and to the left of the second.
picture("dialog.bmp", (493, 312), 124, (20, 90))
picture("banner.bmp", (493, 58), 46, (438, 6))
