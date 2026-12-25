"""Makes the app icon layers from the logo artwork.

Run from the repository root: python3 -I tools/icon/logo.py ARTWORK SUFFIX [preview.png]
SUFFIX is "" for the plain icon (tools/icon/logo-art.jpg) or "_emblem" for the one the app offers as a choice;
"_ev6" (tools/icon/logo-art-ev6.jpg) and "_ev6_emblem" are the same pair for the Kia EV6.
"""
import os, sys
import cv2
import numpy as np

SIZE = 432                  # 108 dp at xxxhdpi
CENTRE = (514, 426)         # middle of the car in the 1024 px artwork
SPAN = 1180                 # artwork pixels across the 108 dp canvas (the car is then about 52 dp wide)

SUFFIX = sys.argv[2]
art = cv2.imread(sys.argv[1])
assert art.shape[:2] == (1024, 1024)

# Take out the small sparkle in the bottom right corner.
mask = np.zeros(art.shape[:2], np.uint8)
cv2.circle(mask, (966, 966), 36, 255, -1)
art = cv2.inpaint(art, mask, 5, cv2.INPAINT_TELEA)

# Centre on the car, mirroring the hexagons where the canvas runs past the artwork.
pad = 260
big = cv2.copyMakeBorder(art, pad, pad, pad, pad, cv2.BORDER_REFLECT_101)
x, y = CENTRE[0] + pad - SPAN // 2, CENTRE[1] + pad - SPAN // 2
full = cv2.resize(big[y:y + SPAN, x:x + SPAN], (SIZE, SIZE), interpolation=cv2.INTER_AREA)

# Themed icons use only the lines: the bright pixels of the artwork.
bright = full.max(axis=2).astype(np.float32)
alpha = np.clip((bright - 90) * 255 / 110, 0, 255).astype(np.uint8)
mono = np.dstack([np.full((SIZE, SIZE, 3), 255, np.uint8), alpha])

for module in (("app",) if SUFFIX in ("_emblem", "_ev6_emblem") else ("app", "wear")):
    out = f"{module}/src/main/res/drawable-nodpi"
    os.makedirs(out, exist_ok=True)
    cv2.imwrite(f"{out}/ic_logo_art{SUFFIX}.webp", full, [cv2.IMWRITE_WEBP_QUALITY, 92])
    cv2.imwrite(f"{out}/ic_logo_mono{SUFFIX}.png", mono)

if len(sys.argv) > 3:
    crop = full[72:360, 72:360]     # the 72 dp a launcher shows
    sheet = np.full((520, 900, 3), 12, np.uint8)
    for px, left in ((460, 40), (150, 620)):
        icon = cv2.resize(crop, (px, px), interpolation=cv2.INTER_AREA).astype(np.float32)
        t = np.linspace(-1, 1, px)
        inside = ((np.abs(t)[None, :] ** 4 + np.abs(t)[:, None] ** 4) <= 1).astype(np.uint8) * 255
        a = cv2.GaussianBlur(inside, (3, 3), 0)[..., None] / 255.0
        region = sheet[30:30 + px, left:left + px]
        sheet[30:30 + px, left:left + px] = (icon * a + region * (1 - a)).astype(np.uint8)
    cv2.imwrite(sys.argv[3], sheet)
