import sys,ctypes,math,numpy as np
from PIL import Image
from glb import G
L=ctypes.CDLL(__file__.rsplit('/',1)[0]+'/ras.so')
def look(eye,tgt):
    f=np.array(tgt,float)-eye; f/=np.linalg.norm(f); s=np.cross(f,(0,1,0)); s/=np.linalg.norm(s); u=np.cross(s,f); m=np.eye(4); m[0,:3],m[1,:3],m[2,:3]=s,u,-f; m[:3,3]=-m[:3,:3]@eye; return m
def buf(T,VP,W,H):
    P,N,U,M=T; c=np.c_[P,np.ones(len(P))]@VP.T; w=c[:,3]; v=np.c_[(c[:,0]/w*.5+.5)*W,(.5-c[:,1]/w*.5)*H,c[:,2]/w,w].astype(np.float64).copy(); a=np.c_[N,U].astype(np.float64).copy(); M=M.astype(np.int32)
    z=np.full(W*H,1e9,np.float32); o=np.zeros((W*H,5),np.float32); mo=np.full(W*H,-1,np.int32); p=lambda x:x.ctypes.data_as(ctypes.c_void_p)
    L.ras(len(M),p(v),p(a),p(M),W,H,p(z),p(o),p(mo)); return z.reshape(H,W),o.reshape(H,W,5),mo.reshape(H,W)
def env(d,soft):
    # studio: dark floor, bright overhead softbox, horizon glow
    y=d[...,1]; k=lambda a,b:np.clip((y-a)/(b-a),0,1)
    e=0.10+0.45*k(-.05-soft,.35+soft)+1.5*k(.45-soft,.75+soft)
    return e
def shade(g,z,o,mo,eye_dir,paint=None):
    H,W=mo.shape; N=o[...,:3]; N=N/np.maximum(np.linalg.norm(N,axis=-1,keepdims=True),1e-6); V=np.array(eye_dir)/np.linalg.norm(eye_dir)
    f=(N@V); N=np.where(f[...,None]<0,-N,N); f=np.abs(f); R=2*f[...,None]*N-V
    col=np.zeros((H,W,3)); al=np.zeros((H,W))
    amb=0.35+0.45*np.clip(N[...,1]*.5+.5,0,1)+0.55*np.clip(N@(np.array([.0,.75,0])+.65*V),0,1)
    for m in np.unique(mo):
        if m<0: continue
        k=mo==m; mt=g.g['materials'][m]; pb=mt.get('pbrMetallicRoughness',{}); bc=np.array(pb.get('baseColorFactor',[1,1,1,1]),float)
        c=np.tile(bc,(k.sum(),1))
        if 'baseColorTexture' in pb:
            im=np.asarray(g.img(g.g['textures'][pb['baseColorTexture']['index']]['source']).convert('RGBA'))/255.; h,w=im.shape[:2]; uv=o[k][:,3:]
            t=im[(np.floor(uv[:,1]*h).astype(int))%h,(np.floor(uv[:,0]*w).astype(int))%w]; c=c*np.c_[t[:,:3]**2.2,t[:,3]]
        if mt['name']=='paint' and paint is not None: c[:,:3]=paint
        gloss=mt['name']=='paint' or 'Window' in mt['name'] or mt['name'].endswith('glass')
        F=(.04+.96*(1-f[k])**5) if gloss else .03
        rough=pb.get('roughnessFactor',.5); me=pb.get('metallicFactor',0) if 'metallicRoughnessTexture' not in pb else 0
        sp=env(R[k],.05 if gloss else .35)
        col[k]=c[:,:3]*amb[k][:,None]*(.72 if mt['name']=='paint' else 1)*(1-me*.5)+(F*sp)[:,None]*(.42 if gloss else .5)+c[:,:3]*me*sp[:,None]*.5
        al[k]=1 if mt.get('alphaMode')!='BLEND' else (1 if gloss else c[:,3])
    return col,al
def frame(g,T,eye,tgt,W,H,fov=None,ortho=None,paint=None,ss=3,bg=None):
    w,h=W*ss,H*ss; V=look(np.array(eye,float),tgt); P=np.zeros((4,4)); n,fa=.1,60
    if ortho: P[0,0]=2/ortho;P[1,1]=2/(ortho*h/w);P[2,2]=-2/(fa-n);P[2,3]=-(fa+n)/(fa-n);P[3,3]=1
    else:
        q=1/math.tan(math.radians(fov)/2);P[0,0]=q*h/w;P[1,1]=q;P[2,2]=(fa+n)/(n-fa);P[2,3]=2*fa*n/(n-fa);P[3,2]=-1
    # opaque first, then blended decals on top
    P_,N_,U_,M_=T; bl=np.array([m.get('alphaMode')=='BLEND' for m in g.g['materials']])[M_]; r3=np.repeat(bl,3)
    ed=np.array(eye,float)-tgt
    z,o,mo=buf((P_[~r3],N_[~r3],U_[~r3],M_[~bl]),P@V,w,h); col,al=shade(g,z,o,mo,ed,paint)
    z2,o2,m2=buf((P_[r3],N_[r3],U_[r3],M_[bl]),P@V,w,h); c2,a2=shade(g,z2,o2,m2,ed); vis=(m2>=0)&(z2<z)
    g2=np.array([ (g.g['materials'][m]['pbrMetallicRoughness'].get('baseColorFactor',[1,1,1,1])[3] if m>=0 else 0) for m in range(-1,len(g.g['materials']))])[m2+1]
    a2=np.where(vis,a2*g2,0); 
    glass=vis&(g2<1); a2=np.where(glass,.9,a2)
    col=col*(1-a2)[...,None]+c2*a2[...,None]; al=np.maximum(al,a2)
    pm=np.dstack([col*al[...,None],al]).reshape(H,ss,W,ss,4).mean((1,3)); a=pm[...,3:]; c=pm[...,:3]/np.maximum(a,1e-6); c=c/(1+c*.18)
    c=np.clip(c,0,1)**(1/2.2)
    out=np.dstack([c,a]); 
    if bg is not None: out=np.dstack([c*a+np.array(bg)*(1-a),np.ones_like(a)])
    return Image.fromarray((out*255+.5).astype(np.uint8))
