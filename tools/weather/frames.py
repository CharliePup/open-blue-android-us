"""Writes the widget's rain, snow and sleet frames (vector drawables) and the layouts that flip through them.

A widget can't run its own drawing loop, so each effect is a few still frames a ViewFlipper cycles.
The particles repeat down the picture and move 1 / frames of a repeat each step, so
the last frame leads back into the first. Run from the repository root.
"""
import math
import random

W, H = 360, 170
RES = 'app/src/main/res'
# name: (frames, milliseconds each, repeat distance, particles per repeat)
# Gentle on purpose: rain falls about 60 units a second, sleet 55 and snow 19.
EFFECTS = {'rain': (10, 140, 85, 26), 'snow': (10, 220, 42.5, 11), 'sleet': (10, 155, 85, 22)}


def streak(x, y, length, alpha):
    return (f'    <path android:strokeColor="#{alpha:02X}D6E8FF" android:strokeWidth="1.4" android:strokeLineCap="round"\n'
            f'        android:pathData="M{x:.1f},{y:.1f}l{-length * .22:.1f},{length:.1f}" />\n')


def dot(x, y, r, alpha):
    return (f'    <path android:fillColor="#{alpha:02X}FFFFFF"\n'
            f'        android:pathData="M{x - r:.1f},{y:.1f}a{r},{r} 0 1,0 {2 * r},0a{r},{r} 0 1,0 {-2 * r},0z" />\n')


def particles(name):
    rnd = random.Random(name)
    period, count = EFFECTS[name][2:]
    out = []
    for i in range(count):
        kind = name if name != 'sleet' else ('rain' if i % 2 else 'pellet')
        # Spread across the width in even slots so there are no bare patches.
        out.append((kind, (i + rnd.random()) * W / count, rnd.random() * period, rnd.random()))
    return out


def frame(name, f, frames):
    body = ''
    period = EFFECTS[name][2]
    for kind, x, y0, k in particles(name):
        for row in range(-1, int(H // period) + 1):
            y = row * period + (y0 + f * period / frames) % period
            if kind == 'rain':
                body += streak(x, y, 9 + 6 * k, int(100 + 90 * k))
            elif kind == 'snow':
                sway = 3 * math.sin(2 * math.pi * (f / frames + k))
                body += dot(x + sway, y, round(1.3 + 1.6 * k, 1), int(170 + 80 * k))
            else:
                body += dot(x, y, round(1.0 + 0.8 * k, 1), 230)
    return ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Made by tools/weather/frames.py -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            f'    android:width="{W}dp" android:height="{H}dp" android:viewportWidth="{W}" android:viewportHeight="{H}">\n'
            f'{body}</vector>\n')


for name, (frames, ms, _, _) in EFFECTS.items():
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
