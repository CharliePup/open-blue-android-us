"""Takes the N off the IONIQ 5 model, in place: the badges (front, tailgate, steering wheel) and the
N on the plate. Works on car.glb directly, without Blender; run once after rig.py.

  python3 debadge.py car.glb
"""
import io, json, struct, sys
import numpy as np
from PIL import Image

path = sys.argv[1]
d = bytearray(open(path, "rb").read())
n = struct.unpack("<I", d[12:16])[0]
g = json.loads(d[20:20 + n])
B = 28 + n  # start of the binary chunk
CT = {5123: np.uint16, 5125: np.uint32, 5126: np.float32}
NC = {"SCALAR": 1, "VEC2": 2, "VEC3": 3}

def view(i):
    a = g["accessors"][i]; b = g["bufferViews"][a["bufferView"]]
    c = NC[a["type"]]
    return np.frombuffer(d, CT[a["componentType"]], a["count"] * c, B + b.get("byteOffset", 0) + a.get("byteOffset", 0)).reshape(-1, c)

badge = next(i for i, m in enumerate(g["materials"]) if "BadgeA" in m["name"])
# Boxes around the N badges only, in the car's own axes; the H logos and "IONIQ 5" stay.
BOXES = [((-0.40, 0.66, 2.24), (-0.30, 0.72, 2.27)), ((-0.58, 0.64, -2.26), (-0.48, 0.70, -2.21)), ((0.33, 0.94, 0.43), (0.42, 0.99, 0.47))]
gone = 0
for node in g["nodes"]:
    if "mesh" not in node: continue
    for p in g["meshes"][node["mesh"]]["primitives"]:
        if p["material"] != badge: continue
        pos = view(p["attributes"]["POSITION"]) + np.array(node.get("translation", [0, 0, 0]))
        idx = view(p["indices"]).reshape(-1, 3)
        inside = np.zeros(len(idx), bool)
        for lo, hi in BOXES:
            inside |= ((pos[idx] >= lo) & (pos[idx] <= hi)).all((1, 2))
        idx[inside] = idx[inside][:, :1]  # collapse to nothing; the file layout stays as it is
        gone += int(inside.sum())

# The plate's texture is mirrored; its N is the last letter. Blank it and re-centre the rest.
img = next(i for i, m in enumerate(g["images"]) if "ManufacturerPlateA" in m["name"])
b = g["bufferViews"][g["images"][img]["bufferView"]]
o = B + b.get("byteOffset", 0)
im = np.array(Image.open(io.BytesIO(bytes(d[o:o + b["byteLength"]]))).convert("RGB"))
if (im[80:180, 390:470] < 150).any():
    bg = im[10, 10]; out = np.empty_like(im); out[:] = bg
    out[70:190, 95:420] = im[70:190, 53:378]
    buf = io.BytesIO(); Image.fromarray(out).quantize(48).save(buf, "PNG", optimize=True); png = buf.getvalue()
    assert len(png) <= b["byteLength"], "new plate is larger than the space for the old one"
    d[o:o + b["byteLength"]] = png + b"\0" * (b["byteLength"] - len(png))
open(path, "wb").write(d)
print("badge triangles removed:", gone)
