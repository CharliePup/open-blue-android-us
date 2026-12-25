"""Thins car_ev6.glb (from ev6.py) for the phone and renders its pictures in white:
ev6finish.py split.glb studio.hdr outdir        (Blender's Python module)"""
import bpy, bmesh, sys, os, math, json, struct, shutil, subprocess, mathutils

SRC, HDR, OUT = sys.argv[-3:]
here = os.path.dirname(os.path.abspath(__file__))
os.makedirs(OUT, exist_ok=True)
glb = os.path.join(OUT, 'car_ev6.glb')

bpy.ops.wm.read_factory_settings(use_empty=True)
bpy.ops.import_scene.gltf(filepath=SRC)
for o in list(bpy.data.objects):
    if o.type != 'MESH' or o.name in ('charge_cable', 'ground_shadow'):
        continue
    bpy.ops.object.select_all(action='DESELECT'); o.select_set(True); bpy.context.view_layer.objects.active = o
    try:
        bpy.ops.mesh.customdata_custom_splitnormals_clear()
    except RuntimeError:
        pass
    bm = bmesh.new(); bm.from_mesh(o.data)
    bmesh.ops.remove_doubles(bm, verts=bm.verts, dist=0.00005)
    bm.to_mesh(o.data); bm.free()
    # Painted panels keep more of their triangles, so their reflections stay smooth.
    paint = sum(1 for p in o.data.polygons if o.data.materials[p.material_index].name == 'paint') / max(1, len(o.data.polygons))
    mod = o.modifiers.new('thin', 'DECIMATE'); mod.ratio = 0.24 + 0.2 * paint
    bpy.ops.object.modifier_apply(modifier=mod.name)
    bpy.ops.object.shade_smooth_by_angle(angle=math.radians(40))
    print(o.name, len(o.data.polygons))
bpy.ops.export_scene.gltf(filepath=glb, export_format='GLB', export_apply=True, export_extras=False,
                          export_copyright='"Kia EV6 GT" by Nieve5677, CC BY 4.0, modified')

# The shadow is baked already, so it isn't lit again.
d = open(glb, 'rb').read(); n = struct.unpack('<I', d[12:16])[0]; g = json.loads(d[20:20 + n]); rest = d[20 + n:]
for m in g['materials']:
    if m.get('name') == 'ground_shadow':
        m.setdefault('extensions', {})['KHR_materials_unlit'] = {}
        m['alphaMode'] = 'BLEND'
g['extensionsUsed'] = sorted(set(g.get('extensionsUsed', [])) | {'KHR_materials_unlit'})
js = json.dumps(g, separators=(',', ':')).encode(); js += b' ' * (-len(js) % 4)
open(glb, 'wb').write(struct.pack('<III', 0x46546C67, 2, 20 + len(js) + len(rest)) + struct.pack('<II', len(js), 0x4E4F534A) + js + rest)
shutil.copy(os.path.splitext(SRC)[0] + '-anchors.json', os.path.join(OUT, 'car_ev6-anchors.json'))

env = dict(os.environ, CAR_ANCHORS=os.path.join(OUT, 'car_ev6-anchors.json'))
def run(*a):
    subprocess.run([sys.executable] + [str(x) for x in a], check=True, env=env)
appview = os.path.join(here, 'appview.py')
run(appview, glb, HDR, os.path.join(OUT, 'still.png'), 40, 12, 0, 'none', 1100, 748)
run(appview, glb, HDR, os.path.join(OUT, 'port.png'), -120, 12, 1, 'none', 1100, 748)
run(appview, glb, HDR, os.path.join(OUT, 'open.png'), 45, 18, 0, 'door_fl,door_rl,hood', 1100, 748)
run(os.path.join(here, 'cabinview.py'), glb, HDR, os.path.join(OUT, 'cabin.png'), 1.08, 700, 1500, -2.4, 2.4)
run(os.path.join(here, 'cabinview.py'), glb, HDR, os.path.join(OUT, 'top.png'), 3.0, 700, 1500, -2.4, 2.4)
