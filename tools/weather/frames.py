"""Writes the widget's rain, snow and sleet frames (vector drawables) and the layouts that flip through them.

A widget can't run its own drawing loop, so each effect is a few still frames a ViewFlipper cycles.
The particles repeat every PERIOD units down the picture and move PERIOD / frames each step, so
the last frame leads back into the first. Run from the repository root.
"""
import math
import random

W, H, PERIOD = 360, 170, 85
RES = 'app/src/main/res'
# name: (frames, milliseconds each)
EFFECTS = {'rain': (5, 80), 'snow': (10, 130), 'sleet': (6, 90)}


def streak(x, y, length, alpha):
    return (f'    <path android:strokeColor="#{alpha:02X}D6E8FF" android:strokeWidth="1.4" android:strokeLineCap="round"\n'
            f'        android:pathData="M{x:.1f},{y:.1f}l{-length * .22:.1f},{length:.1f}" />\n')


def dot(x, y, r, alpha):
    return (f'    <path android:fillColor="#{alpha:02X}FFFFFF"\n'
            f'        android:pathData="M{x - r:.1f},{y:.1f}a{r},{r} 0 1,0 {2 * r},0a{r},{r} 0 1,0 {-2 * r},0z" />\n')


def particles(name):
    rnd = random.Random(name)
    count = {'rain': 34, 'snow': 26, 'sleet': 30}[name]
    out = []
    for i in range(count):
        kind = name if name != 'sleet' else ('rain' if i % 2 else 'pellet')
        # Spread across the width in even slots so there are no bare patches.
        out.append((kind, (i + rnd.random()) * W / count, rnd.random() * PERIOD, rnd.random()))
    return out


def frame(name, f, frames):
    body = ''
    for kind, x, y0, k in particles(name):
        for row in range(-1, H // PERIOD + 1):
            y = row * PERIOD + (y0 + f * PERIOD / frames) % PERIOD
            if kind == 'rain':
                body += streak(x, y, 9 + 6 * k, int(130 + 100 * k))
            elif kind == 'snow':
                sway = 3 * math.sin(2 * math.pi * (f / frames + k))
                body += dot(x + sway, y, round(1.3 + 1.6 * k, 1), int(170 + 80 * k))
            else:
                body += dot(x, y, round(1.0 + 0.8 * k, 1), 230)
    return ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Made by tools/weather/frames.py -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            f'    android:width="{W}dp" android:height="{H}dp" android:viewportWidth="{W}" android:viewportHeight="{H}">\n'
            f'{body}</vector>\n')


for name, (frames, ms) in EFFECTS.items():
    for f in range(frames):
        open(f'{RES}/drawable/wx_{name}_{f}.xml', 'w').write(frame(name, f, frames))
    images = ''.join(
        '    <ImageView android:layout_width="match_parent" android:layout_height="match_parent"\n'
        f'        android:scaleType="fitXY" android:src="@drawable/wx_{name}_{f}" android:importantForAccessibility="no" />\n'
        for f in range(frames))
    open(f'{RES}/layout/wx_{name}.xml', 'w').write(
        '<?xml version="1.0" encoding="utf-8"?>\n<!-- Made by tools/weather/frames.py -->\n'
        '<ViewFlipper xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:layout_width="match_parent" android:layout_height="match_parent"\n'
        f'    android:autoStart="true" android:flipInterval="{ms}">\n{images}</ViewFlipper>\n')
