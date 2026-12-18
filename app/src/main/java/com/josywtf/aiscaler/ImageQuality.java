package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class ImageQuality {
    static final int MIN=0,MAX=5;
    // EASU adapted from AMD FidelityFX FSR 1 (MIT, 2021 Advanced Micro Devices).
    // See assets/third_party_licenses/amd-fsr1.txt. Explicit GLES2 texel fetches
    // replace textureGather. Local detail restoration is our own bounded filter.
    static final String SHADER=
        "float lum(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}"+
        "void edgeSet(inout vec2 dir,inout float strength,float w,float a,float b,float c,float d,float e){"+
        "vec2 g=vec2(d-b,e-a);dir+=g*w;"+
        "vec2 m=max(abs(vec2(d-c,e-c)),abs(vec2(c-b,c-a)));"+
        "vec2 l=clamp(abs(g)/max(m,vec2(.0001)),0.,1.);strength+=dot(l,l)*w;}"+
        "void tap(inout vec3 sum,inout float weight,vec2 off,vec2 dir,vec2 scale,float lob,vec3 color){"+
        "vec2 v=vec2(dot(off,dir),dot(off,vec2(-dir.y,dir.x)))*scale;"+
        "float d=min(dot(v,v),1./lob);float a=.4*d-1.,b=lob*d-1.;"+
        "float w=(1.5625*a*a-.5625)*b*b;sum+=color*w;weight+=w;}"+
        "vec3 enhance(vec3 c,vec3 center,vec2 p,vec2 px,float q,float sat){"+
        "vec3 result=c;q=clamp(q,0.,1.);"+
        "if(q>0.){vec2 grid=p/px-.5,pp=fract(grid),o=(floor(grid)+.5)*px;"+
        "vec3 b=qualitySample(o+vec2(0.,-1.)*px),cc=qualitySample(o+vec2(1.,-1.)*px),e=qualitySample(o+vec2(-1.,0.)*px),f=qualitySample(o),g=qualitySample(o+vec2(1.,0.)*px),h=qualitySample(o+vec2(2.,0.)*px),i=qualitySample(o+vec2(-1.,1.)*px),j=qualitySample(o+vec2(0.,1.)*px),k=qualitySample(o+px),l=qualitySample(o+vec2(2.,1.)*px),n=qualitySample(o+vec2(0.,2.)*px),oo=qualitySample(o+vec2(1.,2.)*px);"+
        "vec2 dir=vec2(0.);float edge=0.;"+
        "edgeSet(dir,edge,(1.-pp.x)*(1.-pp.y),lum(b),lum(e),lum(f),lum(g),lum(j));"+
        "edgeSet(dir,edge,pp.x*(1.-pp.y),lum(cc),lum(f),lum(g),lum(h),lum(k));"+
        "edgeSet(dir,edge,(1.-pp.x)*pp.y,lum(f),lum(i),lum(j),lum(k),lum(n));"+
        "edgeSet(dir,edge,pp.x*pp.y,lum(g),lum(j),lum(k),lum(l),lum(oo));"+
        "float mag=dot(dir,dir);dir=mag<.00003?vec2(1.,0.):dir*inversesqrt(mag);"+
        "edge=clamp(.5*edge,0.,1.);edge*=edge;float stretch=1./max(abs(dir.x),abs(dir.y));"+
        "vec2 scale=vec2(1.+(stretch-1.)*edge,1.-mix(.50,.65,q)*edge);float lob=.5-.29*edge;"+
        "vec3 sum=vec3(0.);float w=0.;"+
        "tap(sum,w,vec2(0.,-1.)-pp,dir,scale,lob,b);tap(sum,w,vec2(1.,-1.)-pp,dir,scale,lob,cc);"+
        "tap(sum,w,vec2(-1.,0.)-pp,dir,scale,lob,e);tap(sum,w,-pp,dir,scale,lob,f);"+
        "tap(sum,w,vec2(1.,0.)-pp,dir,scale,lob,g);tap(sum,w,vec2(2.,0.)-pp,dir,scale,lob,h);"+
        "tap(sum,w,vec2(-1.,1.)-pp,dir,scale,lob,i);tap(sum,w,vec2(0.,1.)-pp,dir,scale,lob,j);"+
        "tap(sum,w,vec2(1.,1.)-pp,dir,scale,lob,k);tap(sum,w,vec2(2.,1.)-pp,dir,scale,lob,l);"+
        "tap(sum,w,vec2(0.,2.)-pp,dir,scale,lob,n);tap(sum,w,vec2(1.,2.)-pp,dir,scale,lob,oo);"+
        "vec3 lo=min(min(f,g),min(j,k)),hi=max(max(f,g),max(j,k));"+
        "vec3 sr=abs(w)>.01?clamp(sum/w,lo,hi):c;"+
        "float contrast=max(max(hi.r-lo.r,hi.g-lo.g),hi.b-lo.b);"+
        "float coherent=smoothstep(.15,.65,edge)*smoothstep(.035,.18,contrast);"+
        "vec2 tangent=vec2(-dir.y,dir.x);"+
        "vec3 along=.5*(qualitySample(p+tangent*px*.72)+qualitySample(p-tangent*px*.72));"+
        "vec3 across=.5*(qualitySample(p+dir*px*.75)+qualitySample(p-dir*px*.75));"+
        "float lumaRange=lum(hi-lo);float sub=clamp((lum(sr)-lum(lo))/max(lumaRange,.001),0.,1.);"+
        "float shaped=smoothstep(.12,.88,sub);"+
        "vec3 contour=clamp(sr+(shaped-sub)*lumaRange,lo,hi);"+
        "vec3 edgeFit=clamp(contour+.30*q*(sr-across),lo,hi);"+
        "sr=mix(sr,mix(edgeFit,clamp(along,lo,hi),.32),coherent*q*.92);"+
        "vec3 surround=.25*(mix(b,cc,pp.x)+mix(n,oo,pp.x)+mix(e,i,pp.y)+mix(h,l,pp.y));"+
        "float detail=clamp(lum(sr-surround),-.20,.20);"+
        "float fine=lum(sr-.5*(along+across));"+
        "detail=mix(detail,clamp(fine*1.6,-.20,.20),.25*q);"+
        "float gain=(.55+1.65*q)*(1.-.65*coherent)*smoothstep(.008,.045,abs(detail));"+
        "vec3 margin=min(vec3(.11),.24*(hi-lo)+vec3(.015));"+
        "vec3 enhanced=clamp(sr+vec3(detail*gain),lo-margin,hi+margin);"+
        "result=mix(c,enhanced,q);}"+
        "return clamp(mix(vec3(lum(result)),result,sat),0.,1.);}";
    static int clamp(int value,int min,int max){return Math.max(min,Math.min(max,value));}
    static float amount(SharedPreferences p){float q=(clamp(p.getInt("qualityLevel",MIN),MIN,MAX)-MIN)/(float)(MAX-MIN);return (float)Math.pow(q,.65);}
    static String levelLabel(int level){return level==0?"Выкл.":Integer.toString(level);}
    static float saturation(SharedPreferences p){return clamp(p.getInt("sat",100),0,200)/100f;}
}
