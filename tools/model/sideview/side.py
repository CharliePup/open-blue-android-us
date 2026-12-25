from render import *; import numpy as np
from PIL import Image,ImageFilter
R='app/src/main/'
import sys
EV6='--ev6' in sys.argv
g=G(R+('assets/models/car_ev6.glb' if EV6 else 'assets/models/car.glb')); T=g.tris(('charge_cable','ground_shadow'))
C=dict(white=(.78,.78,.75),silver=(.42,.43,.44),grey=(.12,.125,.13),black=(.012,.012,.014),blue=(.02,.07,.22),lucid_blue=(.085,.175,.265),cosmic_blue=(.012,.045,.13),digital_teal=(.03,.075,.075),red=(.35,.012,.012),green=(.05,.11,.07),sand=(.42,.36,.26))
if EV6:
    C={n:c for n,c in C.items() if n not in ('lucid_blue','cosmic_blue','digital_teal')}; C['yacht_blue']=(.016,.040,.21)
W,H=960,356; sh=[]
for n,c in C.items():
    im=frame(g,T,(-12,.72,0),(0,.72,0),W,H,ortho=4.86,paint=c,ss=3)
    a=np.zeros((H,W)); yy,xx=np.mgrid[:H,:W]; a=np.exp(-(((xx-W/2)/(W*.44))**6))*np.exp(-((yy-H*.915)/7.)**2)*.6
    s=Image.fromarray(np.dstack([np.zeros((H,W,3)),a*255]).astype(np.uint8)); s.alpha_composite(im)
    s.save(R+f'res/drawable-nodpi/car_side_{'ev6_' if EV6 else ''}{n}.webp',quality=86,method=6); sh.append((n,s))
o=Image.new('RGB',(W,H*6//2*1+0+H*3),(20,23,27))
for i,(n,s) in enumerate(sh):
    t=s.resize((W//2,H//2)); o.paste(t,((i%2)*W//2,(i//2)*H//2),t)
o.save('sides.png')
