"""Rigs "Kia EV6 GT" by Nieve5677 (Sketchfab, CC BY 4.0) for the app: ev6.py source.glb car_ev6.glb

Splits off the doors, hood and tailgate, names the body colour "paint", adds the ground shadow and
charging cable, and writes car_ev6-anchors.json. Needs numpy and OpenCV only; ev6finish.py
(Blender) then thins the mesh and renders the pictures.

glTF axes: +X = car's left (driver side), +Y = up, +Z = front. Metres on the way out.
"""
import sys, json, struct, os
import numpy as np, cv2

SRC, OUT = sys.argv[1:3]
raw = open(SRC, 'rb').read()
n = struct.unpack('<I', raw[12:16])[0]
g = json.loads(raw[20:20 + n])
blob = raw[28 + n:]
CT = {5121: np.uint8, 5123: np.uint16, 5125: np.uint32, 5126: np.float32}
NC = {'SCALAR': 1, 'VEC2': 2, 'VEC3': 3, 'VEC4': 4}

def acc(i):
    a = g['accessors'][i]; b = g['bufferViews'][a['bufferView']]
    c, t = NC[a['type']], CT[a['componentType']]
    off = b.get('byteOffset', 0) + a.get('byteOffset', 0)
    stride = b.get('byteStride', c * np.dtype(t).itemsize)
    rows = np.frombuffer(blob, np.uint8, stride * (a['count'] - 1) + c * np.dtype(t).itemsize, off)
    idx = (np.arange(a['count'])[:, None] * stride + np.arange(c * np.dtype(t).itemsize)[None]).ravel()
    return np.frombuffer(rows[idx].tobytes(), t).reshape(-1, c)

def local(node):
    if 'matrix' in node:
        return np.array(node['matrix'], float).reshape(4, 4).T
    M = np.eye(4)
    if 'rotation' in node:
        x, y, z, w = node['rotation']
        M[:3, :3] = [[1-2*(y*y+z*z), 2*(x*y-z*w), 2*(x*z+y*w)], [2*(x*y+z*w), 1-2*(x*x+z*z), 2*(y*z-x*w)], [2*(x*z-y*w), 2*(y*z+x*w), 1-2*(x*x+y*y)]]
    if 'scale' in node:
        M[:3, :3] = M[:3, :3] * node['scale']
    if 'translation' in node:
        M[:3, 3] = node['translation']
    return M

P, N, T, M = [], [], [], []
base = 0
def walk(i, parent):
    global base
    node = g['nodes'][i]; W = parent @ local(node)
    if 'mesh' in node:
        for p in g['meshes'][node['mesh']]['primitives']:
            pos = acc(p['attributes']['POSITION']).astype(float)
            nor = acc(p['attributes']['NORMAL']).astype(float) @ np.linalg.inv(W[:3, :3])
            tri = acc(p['indices']).ravel().astype(np.int64).reshape(-1, 3)
            P.append(pos @ W[:3, :3].T + W[:3, 3]); N.append(nor); T.append(tri + base)
            M.append(np.full(len(tri), p['material'])); base += len(pos)
    for c in node.get('children', []):
        walk(c, W)
for r in g['scenes'][0]['nodes']:
    walk(r, np.eye(4))
P = np.concatenate(P) * 0.001  # the model is in millimetres
N = np.concatenate(N); N /= np.maximum(np.linalg.norm(N, axis=1, keepdims=True), 1e-9)
T = np.concatenate(T); M = np.concatenate(M)

# ------------------------------------------------------------------ separate pieces
weld = np.unique(np.round(P, 4), axis=0, return_inverse=True)[1].ravel()

def components(count, a, b):
    par = list(range(count))
    def find(x):
        while par[x] != x:
            par[x] = par[par[x]]; x = par[x]
        return x
    for x, y in zip(a.tolist(), b.tolist()):
        rx, ry = find(x), find(y)
        if rx != ry:
            par[ry] = rx
    return np.unique(np.array([find(x) for x in range(count)]), return_inverse=True)[1]

W = weld[T]
vert = components(weld.max() + 1, np.r_[W[:, 0], W[:, 0]], np.r_[W[:, 1], W[:, 2]])
isl = np.unique(vert[W[:, 0]], return_inverse=True)[1]
count = isl.max() + 1
C = P[T]
lo = np.full((count, 3), 1e9); hi = -lo
for k in range(3):
    np.minimum.at(lo, isl, C[:, k]); np.maximum.at(hi, isl, C[:, k])
mid = (lo + hi) / 2

def creased(tris, degrees):
    """Pieces of one island that meet only across a sharp edge (the panel gaps)."""
    Wt = weld[T[tris]]; V = P[T[tris]]
    fn = np.cross(V[:, 1] - V[:, 0], V[:, 2] - V[:, 0]); fn /= np.maximum(np.linalg.norm(fn, axis=1, keepdims=True), 1e-12)
    E = np.sort(np.concatenate([Wt[:, [0, 1]], Wt[:, [1, 2]], Wt[:, [2, 0]]]), axis=1)
    F = np.tile(np.arange(len(tris)), 3)
    order = np.lexsort((E[:, 1], E[:, 0])); E, F = E[order], F[order]
    same = (E[1:] == E[:-1]).all(1); a, b = F[:-1][same], F[1:][same]
    ok = (fn[a] * fn[b]).sum(1) > np.cos(np.radians(degrees))
    return components(len(tris), a[ok], b[ok])

names = ['body', 'door_fl', 'door_fr', 'door_rl', 'door_rr', 'hood', 'tailgate']
part = np.zeros(len(T), int)

# Doors: whole pieces (skin, glass, handles, mirror, trim) on a side, between the pillars.
rear_wheel = (np.abs(mid[:, 2] + 1.45) < 0.36) & (mid[:, 1] < 0.70)
door = (np.abs(mid[:, 0]) > 0.60) & (lo[:, 2] >= -1.34) & (hi[:, 2] <= 1.13) & (lo[:, 1] >= 0.19) & ~rear_wheel
front = mid[:, 2] > -0.25
# A strip running past both doors (seals, sill trim) stays on the body.
door &= np.where(front, lo[:, 2] >= -0.45, hi[:, 2] <= 0.02)
left = mid[:, 0] > 0
for name, sel in (('door_fl', door & front & left), ('door_fr', door & front & ~left),
                  ('door_rl', door & ~front & left), ('door_rr', door & ~front & ~left)):
    part[sel[isl]] = names.index(name)

# Tailgate: the lid, rear window, spoiler and badges; the quarter panels' lamps stay put.
gate = (np.maximum(np.abs(lo[:, 0]), np.abs(hi[:, 0])) <= 0.646) & (hi[:, 2] <= -1.21) & (lo[:, 1] >= 0.75)
part[gate[isl]] = names.index('tailgate')

# Hood: moulded in one piece with the nose and wings, but its shut line is a crease.
nose = np.argmax(np.bincount(isl, weights=((mid[isl, 2] > 1.2) & (M == [m['name'] for m in g['materials']].index('body'))).astype(float)))
tris = np.where(isl == nose)[0]
piece = creased(tris, 35)
best = None
for i in np.argsort(-np.bincount(piece))[:12]:
    V = P[T[tris[piece == i]]].reshape(-1, 3)
    if V[:, 2].min() > 1.0 and V[:, 1].min() > 0.70 and V[:, 0].max() - V[:, 0].min() > 1.5:
        best = i; break
assert best is not None, "hood not found"
part[tris[piece == best]] = names.index('hood')
badge = (np.abs(mid[:, 0]) < 0.15) & (mid[:, 2] > 1.9) & (mid[:, 1] > 0.78) & (hi[:, 0] - lo[:, 0] < 0.3)
part[badge[isl]] = names.index('hood')

def extent(name):
    V = P[T[part == names.index(name)]].reshape(-1, 3)
    return V.min(0), V.max(0)
hinge = {}
for name in names[1:]:
    a, b = extent(name)
    print(name, int((part == names.index(name)).sum()), a.round(2), b.round(2))
    if name.startswith('door'):
        side = 1 if name.endswith('l') else -1
        V = P[T[part == names.index(name)]].reshape(-1, 3)
        skin = V[(V[:, 1] > 0.4) & (V[:, 1] < 0.8)]
        hinge[name] = (side * (np.abs(skin[:, 0]).max() - 0.03), 0.6, skin[:, 2].max() - 0.04)
    elif name == 'hood':
        V = P[T[part == names.index(name)]].reshape(-1, 3)
        hinge[name] = (0.0, V[V[:, 2] < a[2] + 0.05, 1].max(), a[2])
    else:
        hinge[name] = (0.0, b[1], b[2])
hinge['body'] = (0.0, 0.0, 0.0)

# ------------------------------------------------------------------ materials
mats = []
for m in g['materials']:
    pbr = dict(m.get('pbrMetallicRoughness', {}))
    out = dict(name=m['name'], doubleSided=True, pbrMetallicRoughness=pbr)
    if m.get('alphaMode') == 'BLEND':
        out['alphaMode'] = 'BLEND'
    if m['name'] == 'body':
        out['name'] = 'paint'
        pbr.update(baseColorFactor=[0.78, 0.78, 0.75, 1], metallicFactor=0.14, roughnessFactor=0.11)
    if m['name'] == 'plate':  # its picture isn't in the file
        out.pop('alphaMode', None)
        pbr.update(baseColorFactor=[0.55, 0.56, 0.57, 1], metallicFactor=0.0, roughnessFactor=0.5)
    if m['name'] == 'lights':
        pbr.update(baseColorFactor=[0.75, 0.78, 0.8, 1], metallicFactor=0.6, roughnessFactor=0.15)
    if m['name'] == 'brakes1':
        pbr.update(baseColorFactor=[0.18, 0.18, 0.19, 1], metallicFactor=0.7, roughnessFactor=0.45)
    mats.append(out)

# ------------------------------------------------------------------ a tiny GLB writer
buf = bytearray()
views, accessors, meshes, nodes = [], [], [], []

def view(data, target=None):
    while len(buf) % 4:
        buf.append(0)
    v = dict(buffer=0, byteOffset=len(buf), byteLength=len(data))
    if target:
        v['target'] = target
    buf.extend(data); views.append(v)
    return len(views) - 1

def accessor(arr, kind, ctype, target):
    a = dict(bufferView=view(arr.tobytes(), target), componentType=ctype, count=len(arr), type=kind)
    if kind == 'VEC3':
        a['min'] = arr.min(0).tolist(); a['max'] = arr.max(0).tolist()
    accessors.append(a)
    return len(accessors) - 1

def add_node(name, prims, origin):
    out = []
    for pos, nor, idx, mat, uv in prims:
        at = dict(POSITION=accessor((pos - origin).astype(np.float32), 'VEC3', 5126, 34962),
                  NORMAL=accessor(nor.astype(np.float32), 'VEC3', 5126, 34962))
        if uv is not None:
            at['TEXCOORD_0'] = accessor(uv.astype(np.float32), 'VEC2', 5126, 34962)
        out.append(dict(attributes=at, indices=accessor(idx.astype(np.uint32).ravel(), 'SCALAR', 5125, 34963), material=mat))
    meshes.append(dict(name=name, primitives=out))
    node = dict(name=name, mesh=len(meshes) - 1)
    if np.any(origin):
        node['translation'] = [float(v) for v in origin]
    nodes.append(node)

for k, name in enumerate(names):
    prims = []
    for mat in np.unique(M[part == k]):
        t = T[(part == k) & (M == mat)]
        used, idx = np.unique(t, return_inverse=True)
        prims.append((P[used], N[used], idx.reshape(-1, 3), int(mat), None))
    add_node(name, prims, np.array(hinge[name]))

# ------------------------------------------------------------------ anchors
def height_at(z):
    """The top of the car on its centre line."""
    V = P[T].mean(1)
    k = (np.abs(V[:, 0]) < 0.12) & (np.abs(V[:, 2] - z) < 0.04)
    return float(P[T[k]][:, :, 1].max()) if k.any() else 0.0

a_hood, b_hood = extent('hood')
cowl = float(round(a_hood[2], 3))
ws_top = 0.1
def side_x(y, z):
    """The right-hand body side at this height and position."""
    V = P[T[(M == [m['name'] for m in g['materials']].index('body'))]].reshape(-1, 3)
    k = (np.abs(V[:, 1] - y) < 0.05) & (np.abs(V[:, 2] - z) < 0.05) & (V[:, 0] < 0)
    return float(V[k, 0].min())
port = np.array([0.0, 0.93, -1.72]); port[0] = side_x(port[1], port[2])
normal = [-0.99, 0.0, -0.14]
crossover = json.load(open(os.path.join(os.path.dirname(__file__), '../../app/src/main/assets/models/car_crossover-anchors.json')))
path = np.array(crossover['cablePath'])  # relative to the port; re-ended on the ground for this height
drop = port[1] / -path[-1][1]
path[:, 1] *= drop
everything = P[T].reshape(-1, 3)
length = float(everything[:, 2].max() - everything[:, 2].min())
anchors = dict(kind='ev6', length=round(length, 2), width=1.89, height=round(float(everything[:, 1].max()), 2),
               chargePort=[round(float(v), 3) for v in port], chargePortNormal=normal,
               hood=[[round(z, 3), round(height_at(z), 3)] for z in np.arange(length / 2 - 0.16, cowl - 0.05, -0.1)],
               cowl=[cowl, round(height_at(cowl), 3)], windshieldTop=[ws_top, round(height_at(ws_top), 3)],
               nose=round(float(everything[:, 2].max()), 3), cablePath=np.round(path, 3).tolist())
json.dump(anchors, open(os.path.splitext(OUT)[0] + '-anchors.json', 'w'), indent=1)

# ------------------------------------------------------------------ charging cable and plug
def tube(points, radius, sides=12):
    points = np.asarray(points, float)
    pos, nor, idx = [], [], []
    for i, p in enumerate(points):
        d = points[min(i + 1, len(points) - 1)] - points[max(i - 1, 0)]; d /= np.linalg.norm(d)
        u = np.cross(d, (0, 0, 1) if abs(d[2]) < 0.9 else (1, 0, 0)); u /= np.linalg.norm(u); v = np.cross(d, u)
        r = radius if np.isscalar(radius) else radius[i]
        for s in range(sides):
            o = np.cos(2 * np.pi * s / sides) * u + np.sin(2 * np.pi * s / sides) * v
            pos.append(p + o * r); nor.append(o)
    for i in range(len(points) - 1):
        for s in range(sides):
            a, b = i * sides + s, i * sides + (s + 1) % sides
            idx += [[a, b, a + sides], [b, b + sides, a + sides]]
    return np.array(pos), np.array(nor), np.array(idx)

nv = np.array(normal) / np.linalg.norm(normal)
cable_mat = len(mats)
mats.append(dict(name='charge_cable', doubleSided=True, pbrMetallicRoughness=dict(baseColorFactor=[0.012, 0.013, 0.014, 1], metallicFactor=0, roughnessFactor=0.55)))
run = tube(port + np.r_[[nv * 0.1], path[1:] + nv * 0.0], 0.013)
plug = tube([port - nv * 0.01, port + nv * 0.03, port + nv * 0.03, port + nv * 0.11], [0.045, 0.045, 0.028, 0.022], 20)
add_node('charge_cable', [(run[0], run[1], run[2], cable_mat, None), (plug[0], plug[1], plug[2], cable_mat, None)], port)

# ------------------------------------------------------------------ ground shadow (as rig.py bakes it)
HW, HL = 1.45, 2.9
SW, SH = 256, 512
def silhouette(tris):
    img = np.zeros((SH, SW), np.uint8)
    V = P[tris]
    pts = np.stack([(V[:, :, 0] + HW) / (2 * HW) * SW, (V[:, :, 2] + HL) / (2 * HL) * SH], -1)
    for t in np.round(pts * 16).astype(np.int32):
        cv2.fillConvexPoly(img, t, 255, cv2.LINE_AA, 4)
    return img.astype(np.float32) / 255
ys = P[T][:, :, 1]
body_a = silhouette(T)
wheel_a = silhouette(T[ys.max(1) < 0.12])
blur = lambda a, metres: cv2.GaussianBlur(a, (0, 0), metres / (2 * HW) * SW)
alpha = np.clip(0.42 * blur(body_a, 0.16) + 0.33 * blur(body_a, 0.05) + 0.5 * blur(wheel_a, 0.025), 0, 0.88)
png = cv2.imencode('.png', np.dstack([np.zeros((SH, SW, 3), np.uint8), (alpha * 255 + 0.5).astype(np.uint8)]))[1].tobytes()
shadow_mat = len(mats)
mats.append(dict(name='ground_shadow', doubleSided=True, alphaMode='BLEND', extensions=dict(KHR_materials_unlit={}),
                 pbrMetallicRoughness=dict(baseColorTexture=dict(index=0), metallicFactor=0, roughnessFactor=0.5)))
quad = np.array([[-HW, 0.003, -HL], [HW, 0.003, -HL], [HW, 0.003, HL], [-HW, 0.003, HL]])
add_node('ground_shadow', [(quad, np.tile([0, 1, 0], (4, 1)), np.array([[0, 2, 1], [0, 3, 2]]), shadow_mat,
                            np.array([[0, 0], [1, 0], [1, 1], [0, 1]]))], np.zeros(3))
image = view(png)

doc = dict(asset=dict(version='2.0', generator='tools/model/ev6.py', copyright='"Kia EV6 GT" by Nieve5677, CC BY 4.0, modified'),
           scene=0, scenes=[dict(nodes=list(range(len(nodes))))], nodes=nodes, meshes=meshes, materials=mats,
           accessors=accessors, bufferViews=views, buffers=[dict(byteLength=len(buf))],
           images=[dict(bufferView=image, mimeType='image/png')], samplers=[dict(wrapS=33071, wrapT=33071)],
           textures=[dict(source=0, sampler=0)], extensionsUsed=['KHR_materials_unlit'])
js = json.dumps(doc, separators=(',', ':')).encode(); js += b' ' * (-len(js) % 4)
buf.extend(b'\0' * (-len(buf) % 4))
with open(OUT, 'wb') as f:
    f.write(struct.pack('<III', 0x46546C67, 2, 28 + len(js) + len(buf)))
    f.write(struct.pack('<II', len(js), 0x4E4F534A) + js)
    f.write(struct.pack('<II', len(buf), 0x004E4942) + buf)
print('wrote', OUT, len(buf) // 1024, 'KB, triangles', len(T))
