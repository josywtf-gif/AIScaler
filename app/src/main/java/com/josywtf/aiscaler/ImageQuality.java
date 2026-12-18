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
        "if(q>0.){vec3 nw=qualitySample(p+px*vec2(-1.,1.)),ne=qualitySample(p+px),sw=qualitySample(p-px),se=qualitySample(p+px*vec2(1.,-1.));"+
        "float y=lum(center),a=lum(nw),b=lum(ne),d=lum(sw),e=lum(se);"+
        "float lo=min(y,min(min(a,b),min(d,e))),hi=max(y,max(max(a,b),max(d,e))),span=hi-lo;"+
        "float edge=smoothstep(.025,.15,span);"+
        "if(span>max(.025,hi*.075)){vec2 dir=vec2(-((a+b)-(d+e)),(a+d)-(b+e));"+
        "float reduce=max((a+b+d+e)*.018,.006);dir=clamp(dir/(min(abs(dir.x),abs(dir.y))+reduce),vec2(-3.),vec2(3.))*px;"+
        "vec3 aa=.5*(qualitySample(p-dir*.1667)+qualitySample(p+dir*.1667));"+
        "vec3 wide=.5*aa+.25*(qualitySample(p-dir*.5)+qualitySample(p+dir*.5));"+
        "float wy=lum(wide);vec3 smoothColor=(wy<lo||wy>hi)?aa:wide;"+
        "float sub=clamp(abs(.25*(a+b+d+e)-y)/(span+.001),0.,1.);"+
        "vec3 avg=.25*(nw+ne+sw+se);smoothColor=mix(smoothColor,avg,.32*sub);"+
        "result+= (smoothColor-center)*q*(.45+.50*edge);}"+
        "float detail=clamp(y-.25*(a+b+d+e),-.10,.10)*q*(1.15-.95*edge);"+
        "result+=vec3(detail);}"+
        "return clamp(mix(vec3(lum(result)),result,sat),0.,1.);}";
    static int clamp(int value,int min,int max){return Math.max(min,Math.min(max,value));}
    static float amount(SharedPreferences p){float q=(clamp(p.getInt("qualityLevel",MIN),MIN,MAX)-MIN)/(float)(MAX-MIN);return (float)Math.pow(q,.82);}
    static String levelLabel(int level){return level==0?"Выкл.":Integer.toString(level);}
    static float saturation(SharedPreferences p){return clamp(p.getInt("sat",100),0,200)/100f;}
}
