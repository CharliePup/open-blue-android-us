#include <math.h>
// v: per vertex x,y(px),z(ndc),w ; attr 5 (n3,uv2). out attr6 per pixel
void ras(int nt,const double*v,const double*a,const int*m,int W,int H,float*z,float*o,int*mo){
 for(int t=0;t<nt;t++){const double*p=v+t*12,*q=a+t*15; if(p[3]<=0||p[7]<=0||p[11]<=0)continue;
  double x0=p[0],y0=p[1],x1=p[4],y1=p[5],x2=p[8],y2=p[9],A=(x1-x0)*(y2-y0)-(x2-x0)*(y1-y0); if(fabs(A)<1e-9)continue;
  int a0=fmax(0,floor(fmin(x0,fmin(x1,x2)))),a1=fmin(W-1,ceil(fmax(x0,fmax(x1,x2)))),b0=fmax(0,floor(fmin(y0,fmin(y1,y2)))),b1=fmin(H-1,ceil(fmax(y0,fmax(y1,y2))));
  for(int y=b0;y<=b1;y++)for(int x=a0;x<=a1;x++){double X=x+.5,Y=y+.5;
   double u=((x1-X)*(y2-Y)-(x2-X)*(y1-Y))/A,w=((x2-X)*(y0-Y)-(x0-X)*(y2-Y))/A,s=1-u-w; if(u<0||w<0||s<0)continue;
   double Z=u*p[2]+w*p[6]+s*p[10]; int k=y*W+x; if(Z>=z[k])continue; z[k]=Z; mo[k]=m[t];
   double i0=u/p[3],i1=w/p[7],i2=s/p[11],S=i0+i1+i2; for(int c=0;c<5;c++)o[k*5+c]=(i0*q[c]+i1*q[5+c]+i2*q[10+c])/S;}}}
