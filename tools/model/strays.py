"""Gives the body back the odds and ends that rig.py put on the IONIQ 5's doors and tailgate: seals,
hinges, latches and trunk trim that hung in the air once they opened. In place, no
Blender needed; run once after rig.py.

  python3 strays.py car.glb
  python3 strays.py car_ev6.glb   (nose badge only; run after ev6finish.py)
"""
import json, struct, sys
import numpy as np

CT = {5123: np.uint16, 5125: np.uint32, 5126: np.float32}
NC = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4}
CELL = 0.004  # metres per pixel of the side silhouette

path = sys.argv[1]
d = open(path, "rb").read()
n = struct.unpack("<I", d[12:16])[0]
g = json.loads(d[20:20 + n])
blob = bytearray(d[28 + n:28 + n + struct.unpack("<I", d[20 + n:24 + n])[0]])


def read(i):
    a = g["accessors"][i]; b = g["bufferViews"][a["bufferView"]]
    c, t = NC[a["type"]], CT[a["componentType"]]
    assert b.get("byteStride") in (None, c * np.dtype(t).itemsize)
    o = b.get("byteOffset", 0) + a.get("byteOffset", 0)
    return np.frombuffer(bytes(blob[o:o + a["count"] * c * np.dtype(t).itemsize]), t).reshape(-1, c)


def write(array, like, target):
    """Appends [array] as a new accessor shaped like accessor [like]."""
    while len(blob) % 4: blob.append(0)
    a = g["accessors"][like]
    data = np.ascontiguousarray(array, CT[a["componentType"]]).tobytes()
    g["bufferViews"].append({"buffer": 0, "byteOffset": len(blob), "byteLength": len(data), "target": target})
    blob.extend(data)
    new = {"bufferView": len(g["bufferViews"]) - 1, "componentType": a["componentType"], "count": len(array), "type": a["type"]}
    if "min" in a:
        new["min"], new["max"] = array.min(0).tolist(), array.max(0).tolist()
    g["accessors"].append(new)
    return len(g["accessors"]) - 1


def islands(tris):
    """A label per triangle: which connected piece it belongs to."""
    _, inverse = np.unique(np.round(tris.reshape(-1, 3) / 0.002).astype(np.int64), axis=0, return_inverse=True)
    faces = inverse.reshape(-1, 3)
    parent = np.arange(faces.max() + 1)

    def find(x):
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x

    for a, b, c in faces:
        for other in (b, c):
            x, y = find(a), find(other)
            if x != y: parent[y] = x
    return np.array([find(a) for a in faces[:, 0]])


def silhouette(tris):
    """The side outline of [tris] as a mask over (height, length), grown by two cells."""
    mask = np.zeros((600, 1500), bool)
    for t in tris:
        p = np.stack([(t[:, 2] + 3.0) / CELL, t[:, 1] / CELL], 1)
        lo, hi = np.floor(p.min(0)).astype(int), np.ceil(p.max(0)).astype(int)
        x, y = np.meshgrid(np.arange(lo[0], hi[0] + 1), np.arange(lo[1], hi[1] + 1))
        q = np.stack([x, y], -1)
        sides = []
        for k in range(3):
            a, e = p[k], p[(k + 1) % 3] - p[k]
            sides.append(e[0] * (q[..., 1] - a[1]) - e[1] * (q[..., 0] - a[0]))
        s = np.stack(sides)
        inside = (s >= -0.5).all(0) | (s <= 0.5).all(0)
        mask[y[inside], x[inside]] = True
    for _ in range(2):
        mask = mask | np.roll(mask, 1, 0) | np.roll(mask, -1, 0) | np.roll(mask, 1, 1) | np.roll(mask, -1, 1)
    return mask


def move(source, dest, faces, gone):
    """Takes the triangles marked in [gone] (over all of [source]'s primitives) to [dest]."""
    shift = np.array(source.get("translation", [0, 0, 0]), np.float32) - np.array(dest.get("translation", [0, 0, 0]), np.float32)
    prims = g["meshes"][source["mesh"]]["primitives"]
    start = 0
    for p, f in zip(list(prims), faces):
        mine = gone[start:start + len(f)]
        start += len(f)
        if not mine.any(): continue
        used = np.unique(f[mine])
        attributes = {}
        for key, i in p["attributes"].items():
            values = read(i)[used]
            attributes[key] = write(values + shift if key == "POSITION" else values, i, 34962)
        index = np.searchsorted(used, f[mine]).reshape(-1, 1)
        extra = {"attributes": attributes, "indices": write(index, p["indices"], 34963), "material": p["material"]}
        g["meshes"][dest["mesh"]]["primitives"].append(extra)
        if mine.all():
            prims.remove(p)
        else:
            p["indices"] = write(f[~mine].reshape(-1, 1), p["indices"], 34963)


body = next(x for x in g["nodes"] if x["name"] == "body")
assert "translation" not in body
# On the EV6 (ev6.py's output) the only stray is the nose badge, left behind by the hood.
ev6 = not any("BadgeA" in m["name"] for m in g["materials"])
moved = 0
for node in g["nodes"]:
    if ev6 or not node["name"].startswith(("door_", "tailgate")): continue
    shift = np.array(node["translation"], np.float32)
    prims = g["meshes"][node["mesh"]]["primitives"]
    faces = [read(p["indices"]).reshape(-1, 3).astype(np.int64) for p in prims]
    tris = np.concatenate([(read(p["attributes"]["POSITION"]) + shift)[f] for p, f in zip(prims, faces)])
    label = islands(tris)
    names, counts = np.unique(label, return_counts=True)
    main = names[counts.argmax()]
    mask = silhouette(tris[label == main])
    stray = []
    for name in names:
        if name == main: continue
        pts = tris[label == name].reshape(-1, 3)
        hit = mask[(pts[:, 1] / CELL).astype(int), ((pts[:, 2] + 3.0) / CELL).astype(int)]
        if node["name"] == "tailgate":
            # The trim on the trunk's side walls, which only looks like part of the hatch.
            if np.abs(pts[:, 0]).min() > 0.6 and pts[:, 1].max() < 1.12 and pts[:, 2].min() > -1.95: stray.append(name)
        # Sticking out past the panel, or deep inside the cabin: seat and dashboard pieces, and the arch-shaped seal.
        elif (~hit).mean() > 0.35 or np.abs(pts[:, 0]).max() < 0.72: stray.append(name)
    gone = np.isin(label, stray)
    if node["name"] in ("door_rl", "door_rr"):
        # The wedge of sill cladding ahead of the rear wheel stays on the car.
        gone |= (tris[:, :, 1].max(1) < 0.42) & (tris[:, :, 2].mean(1) < -0.86)
    move(node, body, faces, gone)
    moved += int(gone.sum())
    print(node["name"], len(stray), "pieces,", int(gone.sum()), "triangles to the body")

# The nose emblem and its ring belong to the hood, not the bumper they were left on.
hood = next(x for x in g["nodes"] if x["name"] == "hood")
prims = g["meshes"][body["mesh"]]["primitives"]
faces = [read(p["indices"]).reshape(-1, 3).astype(np.int64) for p in prims]
emblem = []
for p, f in zip(prims, faces):
    tris = read(p["attributes"]["POSITION"])[f]
    name = g["materials"][p["material"]]["name"]
    mine = np.zeros(len(f), bool)
    if ev6 and name == "chrome":
        mine = (np.abs(tris[:, :, 0]).max(1) < 0.1) & (tris[:, :, 2].min(1) > 2.15) & (tris[:, :, 1].min(1) > 0.75)
    elif not ev6 and len(f) and ("BadgeA" in name or name == "paint"):
        label = islands(tris)
        for piece in np.unique(label):
            pts = tris[label == piece].reshape(-1, 3)
            if np.abs(pts[:, 0]).max() < 0.25 and pts[:, 1].min() > 0.71 and pts[:, 2].min() > 2.0:
                mine |= label == piece
    emblem.append(mine)
emblem = np.concatenate(emblem)
move(body, hood, faces, emblem)
print("emblem", int(emblem.sum()), "triangles to the hood")

while len(blob) % 4: blob.append(0)
g["buffers"][0]["byteLength"] = len(blob)
text = json.dumps(g, separators=(",", ":")).encode()
text += b" " * (-len(text) % 4)
with open(path, "wb") as out:
    out.write(struct.pack("<III", 0x46546C67, 2, 28 + len(text) + len(blob)))
    out.write(struct.pack("<II", len(text), 0x4E4F534A) + text)
    out.write(struct.pack("<II", len(blob), 0x004E4942) + bytes(blob))
print("moved", moved)
