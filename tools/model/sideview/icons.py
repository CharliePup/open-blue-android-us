"""Launcher icons: the car from the front three-quarter, one per paint colour.
Run from the repository root after building ras.so next to render.py."""
from render import *
import numpy as np
from PIL import Image
R = 'app/src/main/'
g = G(R + 'assets/models/car.glb'); T = g.tris(('charge_cable', 'ground_shadow'))
C = dict(white=(.78,.78,.75), silver=(.42,.43,.44), grey=(.12,.125,.13), black=(.012,.012,.014), blue=(.02,.07,.22),
         lucid_blue=(.085,.175,.265), cosmic_blue=(.012,.045,.13), digital_teal=(.03,.075,.075), red=(.35,.012,.012),
         green=(.05,.11,.07), sand=(.42,.36,.26))
for n, c in C.items():
    im = frame(g, T, (-7.6, 2.5, 8.6), (0, .72, 0), 900, 900, fov=26, paint=c, ss=2)
    im = im.crop(im.getbbox())
    w = 300  # inside the adaptive icon's safe circle
    im = im.resize((w, round(im.height * w / im.width)), Image.LANCZOS)
    out = Image.new('RGBA', (432, 432))
    out.alpha_composite(im, ((432 - im.width) // 2, (432 - im.height) // 2 + 6))
    out.save(R + f'res/drawable-nodpi/icon_car_{n}.webp', quality=90, method=6)
