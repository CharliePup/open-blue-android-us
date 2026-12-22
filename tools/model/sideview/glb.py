import json,struct,io,numpy as np
from PIL import Image
CT={5121:np.uint8,5123:np.uint16,5125:np.uint32,5126:np.float32}; NC={'SCALAR':1,'VEC2':2,'VEC3':3,'VEC4':4}
class G:
    def __init__(s,path):
        d=open(path,'rb').read(); n=struct.unpack('<I',d[12:16])[0]; s.g=json.loads(d[20:20+n]); s.bin=d[28+n:28+n+struct.unpack('<I',d[20+n:24+n])[0]]
    def acc(s,i):
        a=s.g['accessors'][i]; b=s.g['bufferViews'][a['bufferView']]; o=b.get('byteOffset',0)+a.get('byteOffset',0); c=NC[a['type']]; t=CT[a['componentType']]
        assert b.get('byteStride') in (None,c*np.dtype(t).itemsize)
        return np.frombuffer(s.bin,t,a['count']*c,o).reshape(-1,c)
    def off(s,i): a=s.g['accessors'][i]; b=s.g['bufferViews'][a['bufferView']]; return b.get('byteOffset',0)+a.get('byteOffset',0)
    def img(s,i):
        b=s.g['bufferViews'][s.g['images'][i]['bufferView']]; o=b.get('byteOffset',0); return Image.open(io.BytesIO(s.bin[o:o+b['byteLength']]))
    def tris(s,skip=()):
        P=[];N=[];U=[];M=[]
        for x in s.g['nodes']:
            if x.get('mesh') is None or x['name'] in skip: continue
            assert 'rotation' not in x and 'scale' not in x
            t=np.array(x.get('translation',[0,0,0]))
            for p in s.g['meshes'][x['mesh']]['primitives']:
                i=s.acc(p['indices']).ravel().astype(int); a=p['attributes']
                P.append((s.acc(a['POSITION'])+t)[i]); N.append(s.acc(a['NORMAL'])[i]); U.append(s.acc(a['TEXCOORD_0'])[i] if 'TEXCOORD_0' in a else np.zeros((len(i),2))); M.append(np.full(len(i)//3,p['material']))
        return [np.concatenate(z) for z in (P,N,U)]+[np.concatenate(M)]
