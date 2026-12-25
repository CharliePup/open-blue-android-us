"""The white pictures of the IONIQ 5 (from above, the cabin cutaway and the still) in every paint.

The paint panels are found by drawing the model's triangles, far to near, over each picture, and
only those pixels are recoloured, keeping their light and shade. Also takes the N marks off the
pictures. Run from the repository root: python3 $PWD/tools/model/sideview/tint.py
"""
import sys, os, ctypes
here = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [here, os.path.dirname(here)]
import numpy as np, cv2
from PIL import Image
from glb import G
import appcam

R = 'app/src/main/res/drawable-nodpi/'
C = dict(white=(.78,.78,.75), silver=(.42,.43,.44), grey=(.12,.125,.13), black=(.012,.012,.014), blue=(.02,.07,.22),
         lucid_blue=(.085,.175,.265), cosmic_blue=(.012,.045,.13), digital_teal=(.03,.075,.075), red=(.35,.012,.012),
         green=(.05,.11,.07), sand=(.42,.36,.26))
EV6 = '--ev6' in sys.argv  # the Kia EV6's pictures, from car_*_ev6.webp
if EV6:
    C = {n: c for n, c in C.items() if n not in ('lucid_blue', 'cosmic_blue', 'digital_teal')}
    C['yacht_blue'] = (.016, .040, .21)
g = G('app/src/main/assets/models/car_ev6.glb' if EV6 else 'app/src/main/assets/models/car.glb')
P, N, U, M = g.tris(('charge_cable', 'ground_shadow'))
tri = P.reshape(-1, 3, 3)
paint_ids = [i for i, m in enumerate(g.g['materials']) if m['name'] == 'paint']
lib = ctypes.CDLL(os.path.join(here, 'ras.so'))

# The badge is a see-through sticker over paint: leave it out so the paint behind it is recoloured.
sticker = np.array([g.g['materials'][m]['name'].endswith('BadgeA_Material1') for m in M])

def mask(v, keep, size):
    """Paint coverage (0..1) from a depth-tested draw at 4x, for smooth edges.
    v: per corner x, y (0..1 of the picture), depth (nearer is smaller) and w."""
    w, h = size
    keep = keep & ~sticker
    k = np.repeat(keep, 3)
    T = [x[k] for x in (P, N, U)] + [M[keep]]
    c = v[k]
    # buf() projects with a matrix, so hand it corners that are already in clip space.
    T[0] = np.c_[c[:, 0] * 2 - 1, 1 - c[:, 1] * 2, c[:, 2]] * c[:, 3:4]
    _, _, mo = buf_clip(T, c[:, 3], w * 4, h * 4)
    out = np.isin(mo, paint_ids).astype(np.uint8) * 255
    return cv2.resize(out, size, interpolation=cv2.INTER_AREA) / 255.0

def buf_clip(T, w, W, H):
    """render.buf with the clip-space w given per corner."""
    xyz, Nn, Uu, Mm = T
    v = np.c_[(xyz[:, 0] / w * .5 + .5) * W, (.5 - xyz[:, 1] / w * .5) * H, xyz[:, 2] / w, w].astype(np.float64).copy()
    a = np.c_[Nn, Uu].astype(np.float64).copy()
    Mm = Mm.astype(np.int32)
    z = np.full(W * H, 1e9, np.float32); o = np.zeros((W * H, 5), np.float32); mo = np.full(W * H, -1, np.int32)
    p = lambda x: x.ctypes.data_as(ctypes.c_void_p)
    lib.ras(len(Mm), p(v), p(a), p(Mm), W, H, p(z), p(o), p(mo))
    return z.reshape(H, W), o, mo.reshape(H, W)

def above(img, cut):
    """Orthographic from above, nose up, fitted to the picture's outline."""
    keep = tri[:, :, 1].mean(1) <= cut
    flat = np.c_[-P[:, 0], -P[:, 2]]
    used = flat[np.repeat(keep, 3)]
    lo, hi = used.min(0), used.max(0)
    x0, y0, x1, y1 = img.getchannel('A').point(lambda a: 255 if a > 128 else 0).getbbox()
    xy = ((flat - lo) / (hi - lo) * [x1 - x0, y1 - y0] + [x0, y0]) / img.size
    return mask(np.c_[xy, (10 - P[:, 1]) / 20, np.ones(len(P))], keep, img.size)

def still(img):
    """The app's camera, as appview.py framed car_still.webp."""
    w, h = img.size
    vp = appcam.perspective(appcam.FOV_Y, w / h) @ appcam.look_at(appcam.eye(40, 12, appcam.fit_distance(w / h)), appcam.TARGET)
    c = np.c_[P, np.ones(len(P))] @ vp.T
    ndc = c[:, :3] / c[:, 3:4]
    return mask(np.c_[ndc[:, 0] * .5 + .5, .5 - ndc[:, 1] * .5, ndc[:, 2], c[:, 3]], np.ones(len(tri), bool), img.size)

lin = lambda c: np.where(c <= .04045, c / 12.92, ((c + .055) / 1.055) ** 2.4)
srgb = lambda c: np.where(c <= .0031308, c * 12.92, 1.055 * np.clip(c, 0, 1) ** (1 / 2.4) - .055)

def tint(img, m, colour):
    a = np.asarray(img, np.float64) / 255
    l = lin(a[..., :3]) @ [.2126, .7152, .0722]
    # Only light pixels are paint: trim and glass that a panel's edge runs over stay as they are.
    m = m * np.clip((l - .08) / .12, 0, 1)
    shade = l / .66
    new = np.array(colour) * shade[..., None] * .95 + (.035 * shade ** 4 + .35 * np.clip(l - .72, 0, 1))[..., None]
    out = a.copy()
    out[..., :3] = a[..., :3] * (1 - m[..., None]) + srgb(new) * m[..., None]
    return Image.fromarray((out * 255 + .5).astype(np.uint8), 'RGBA')

def erase(img, spots):
    """Fill small round marks (x, y, radius) from what surrounds them."""
    a = np.asarray(img).copy()
    hole = np.zeros(a.shape[:2], np.uint8)
    for x, y, r in spots:
        cv2.circle(hole, (x, y), r, 255, -1)
    a[..., :3] = cv2.inpaint(a[..., :3].copy(), hole, 3, cv2.INPAINT_TELEA)
    return Image.fromarray(a, 'RGBA')

def load(name):
    return Image.open(R + name + '.webp').convert('RGBA')

if __name__ == '__main__':
    pictures = dict(car_top=(load('car_top'), lambda i: above(i, 9)), cabin_top=(load('cabin_top'), lambda i: above(i, 1.08)),
                    car_still=(load('car_still'), still))
    # The N's marks: the wheel's logo and coloured buttons, the grille badge, the wheel cap.
    spots = dict(cabin_top=[(231, 609, 9), (200, 595, 9), (265, 595, 9)], car_still=[(124, 426, 9), (450, 524, 8)])
    if EV6:
        pictures = dict(car_top_ev6=(load('car_top_ev6'), lambda i: above(i, 9)), cabin_top_ev6=(load('cabin_top_ev6'), lambda i: above(i, 1.08)),
                        car_still_ev6=(load('car_still_ev6'), still))
        spots = {}
    os.makedirs('/tmp/tint', exist_ok=True)
    for name, (img, find) in pictures.items():
        img = erase(img, spots.get(name, []))
        m = find(img)
        if EV6:  # the thinned mesh falls a hair short of the outline
            m = cv2.dilate(m, np.ones((7, 7), np.uint8))
        Image.fromarray((m * 255).astype(np.uint8)).save(f'/tmp/tint/{name}-mask.png')
        for paint_name, colour in C.items():
            tint(img, m, colour).save(R + f'{name}_{paint_name}.webp', quality=88, method=6)
