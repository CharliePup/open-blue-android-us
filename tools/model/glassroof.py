#!/usr/bin/env python3
"""Turns the middle of car.glb's painted roof into dark glass (the fixed glass roof), in place.

    python3 glassroof.py car.glb

Triangles of the "paint" material that cross the outline are cut along it, so the edge is clean.
Needs only numpy.
"""
import json
import struct
import sys

import numpy as np

REAR, FRONT = -1.24, 0.385


def half_width(z):  # just inside the roof's two side mouldings
    return 0.540 + (z + 1.28) * 0.028


def distances(v):
    """How far inside each edge of the glass a point is (negative = outside)."""
    x, z = v[0], v[2]
    return (half_width(z) - x, half_width(z) + x, z - REAR, FRONT - 0.05 * (x / 0.6) ** 2 - z)


def split(tri):
    """Cuts one triangle (3 rows of position, normal, uv) into (glass polygon, paint polygons)."""
    inside, outside = list(tri), []
    for edge in range(4):
        d = [distances(v)[edge] for v in inside]
        keep, drop = [], []
        for i, a in enumerate(inside):
            b, da, db = inside[(i + 1) % len(inside)], d[i], d[(i + 1) % len(inside)]
            (keep if da >= 0 else drop).append(a)
            if (da >= 0) != (db >= 0):
                cut = a + (b - a) * (da / (da - db))
                keep.append(cut)
                drop.append(cut)
        if len(drop) >= 3:
            outside.append(drop)
        inside = keep
        if len(inside) < 3:
            break
    return (inside if len(inside) >= 3 else []), outside


def main(path):
    data = open(path, "rb").read()
    size = struct.unpack("<I", data[12:16])[0]
    gltf = json.loads(data[20:20 + size])
    binary = bytearray(data[28 + size:])
    materials = gltf["materials"]
    if any(m.get("name") == "roof_glass" for m in materials):
        sys.exit("already has a glass roof")
    paint = next(i for i, m in enumerate(materials) if m.get("name") == "paint")
    glass = len(materials)
    materials.append({"name": "roof_glass", "doubleSided": True,
                      "pbrMetallicRoughness": {"baseColorFactor": [0.006, 0.008, 0.011, 1], "metallicFactor": 0.0, "roughnessFactor": 0.07}})

    def read(i):
        a = gltf["accessors"][i]
        view = gltf["bufferViews"][a["bufferView"]]
        kind = {5126: np.float32, 5123: np.uint16, 5125: np.uint32}[a["componentType"]]
        width = {"SCALAR": 1, "VEC2": 2, "VEC3": 3, "VEC4": 4}[a["type"]]
        start = view.get("byteOffset", 0) + a.get("byteOffset", 0)
        stride = view.get("byteStride") or width * kind().itemsize
        return np.array([np.frombuffer(binary, kind, width, start + k * stride) for k in range(a["count"])])

    def write(array, kind, target, bounds=False):
        while len(binary) % 4:
            binary.append(0)
        raw = array.astype(np.float32 if kind != "SCALAR" else np.uint32).tobytes()
        gltf["bufferViews"].append({"buffer": 0, "byteOffset": len(binary), "byteLength": len(raw), "target": target})
        binary.extend(raw)
        accessor = {"bufferView": len(gltf["bufferViews"]) - 1, "componentType": 5126 if kind != "SCALAR" else 5125,
                    "count": len(array), "type": kind}
        if bounds:
            accessor["min"] = [float(v) for v in array.astype(np.float32).min(0)]
            accessor["max"] = [float(v) for v in array.astype(np.float32).max(0)]
        gltf["accessors"].append(accessor)
        return len(gltf["accessors"]) - 1

    for node in gltf["nodes"]:
        # The roof is part of the body, whose node isn't moved or turned.
        if "mesh" not in node or any(k in node for k in ("matrix", "rotation", "scale", "translation")):
            continue
        primitives = gltf["meshes"][node["mesh"]]["primitives"]
        for prim in list(primitives):
            if prim.get("material") != paint:
                continue
            names = sorted(prim["attributes"], key=lambda n: n != "POSITION")
            if any(gltf["accessors"][prim["attributes"][n]]["componentType"] != 5126 for n in names):
                sys.exit("expected float attributes")
            parts = [read(prim["attributes"][n]) for n in names]
            widths = [p.shape[1] for p in parts]
            verts = np.hstack(parts).astype(np.float64)
            index = read(prim["indices"]).ravel().astype(int).reshape(-1, 3)
            corners = verts[index]
            high = (corners[:, :, 1].mean(1) > 1.40) & (np.abs(corners[:, :, 0]).min(1) < 0.65) & \
                   (corners[:, :, 2].max(1) > REAR) & (corners[:, :, 2].min(1) < FRONT) & \
                   (np.cross(corners[:, 1, :3] - corners[:, 0, :3], corners[:, 2, :3] - corners[:, 0, :3])[:, 1] > 0)
            if not high.any():
                continue
            new = {paint: [], glass: []}
            for tri in corners[high]:
                inner, outer = split(tri)
                for polygons, material in (([inner] if inner else [], glass), (outer, paint)):
                    for poly in polygons:
                        for i in range(1, len(poly) - 1):
                            new[material] += [poly[0], poly[i], poly[i + 1]]
            if not new[glass]:
                continue
            prim["indices"] = write(index[~high].reshape(-1, 1), "SCALAR", 34963)
            for material, rows in new.items():
                if not rows:
                    continue
                rows = np.array(rows)
                attributes, at = {}, 0
                for name, width in zip(names, widths):
                    attributes[name] = write(rows[:, at:at + width], f"VEC{width}", 34962, bounds=name == "POSITION")
                    at += width
                primitives.append({"attributes": attributes, "material": material,
                                   "indices": write(np.arange(len(rows)).reshape(-1, 1), "SCALAR", 34963)})
            print(node.get("name"), "glass triangles:", len(new[glass]) // 3)

    while len(binary) % 4:
        binary.append(0)
    gltf["buffers"][0]["byteLength"] = len(binary)
    text = json.dumps(gltf, separators=(",", ":")).encode()
    text += b" " * (-len(text) % 4)
    out = struct.pack("<III", 0x46546C67, 2, 28 + len(text) + len(binary))
    out += struct.pack("<II", len(text), 0x4E4F534A) + text + struct.pack("<II", len(binary), 0x004E4942) + bytes(binary)
    open(path, "wb").write(out)


if __name__ == "__main__":
    main(sys.argv[1])
