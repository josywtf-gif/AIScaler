package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class ImageQuality {
    static final int MIN=0,MAX=5;
    // Shared spatial filter, for both original and synthesized frames. The caller
    // provides qualitySample(p) in source-pixel coordinates. No extra FBO/pass.
    static final String SHADER=
        "float lum(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}"+
        "vec3 enhance(vec3 c,vec3 center,vec2 p,vec2 px,float q,float sat){"+
        "q=clamp(q,0.,1.);vec3 result=c;"+
        "if(q>0.){vec3 l=qualitySample(p-vec2(px.x,0.)),r=qualitySample(p+vec2(px.x,0.)),t=qualitySample(p+vec2(0.,px.y)),b=qualitySample(p-vec2(0.,px.y));"+
        "float y=lum(center),yl=lum(l),yr=lum(r),yt=lum(t),yb=lum(b);"+
        "float lo=min(y,min(min(yl,yr),min(yt,yb))),hi=max(y,max(max(yl,yr),max(yt,yb))),span=hi-lo;"+
        "float dx=yr-yl,dy=yt-yb,gx=abs(dx),gy=abs(dy),gmax=max(gx,gy);"+
        "float edge=smoothstep(.035,.18,span)*smoothstep(.025,.11,gmax);"+
        "float diagonal=min(gx,gy)/(gmax+.001);float aa=q*edge*(.23+.40*smoothstep(.10,.80,diagonal));"+
        "if(aa>.025){vec2 tangent=vec2(-dy,dx)/(gmax+.001);"+
        "vec3 s=.5*(qualitySample(p+tangent*px*.75)+qualitySample(p-tangent*px*.75));"+
        "result+=clamp(s-center,vec3(-.25),vec3(.25))*aa;}"+
        "float wx=(gy+.025)/(gx+gy+.05);float local=mix((yt+yb)*.5,(yl+yr)*.5,wx);"+
        "float limit=min(.26,.018+span*(.32+.52*q));"+
        "float detail=clamp((y-local)*(3.1*q+1.1*q*q),-limit,limit)*(1.-.78*edge*q);"+
        "result+=vec3(detail);result=mix(result,clamp((result-.5)*(1.+.06*q)+.5,0.,1.),q);}"+
        "return clamp(mix(vec3(lum(result)),result,sat),0.,1.);}";
    static int clamp(int value,int min,int max){return Math.max(min,Math.min(max,value));}
    static float amount(SharedPreferences p){float q=(clamp(p.getInt("qualityLevel",MIN),MIN,MAX)-MIN)/(float)(MAX-MIN);return (float)Math.pow(q,.82);}
    static String levelLabel(int level){return level==0?"Выкл.":Integer.toString(level);}
    static float saturation(SharedPreferences p){return clamp(p.getInt("sat",100),0,200)/100f;}
}
