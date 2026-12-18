package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class ImageQuality {
    static final int MIN=0,MAX=5;
    // Full RGB spatial reconstruction on the actual source texel grid.
    // Level zero is the untouched hardware bilinear scaler.
    static final String SHADER=
        "float lum(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}"+
        "float cubic(float x){x=abs(x);if(x<1.)return 1.5*x*x*x-2.5*x*x+1.;if(x<2.)return -.5*x*x*x+2.5*x*x-4.*x+2.;return 0.;}"+
        "vec3 enhance(vec3 c,vec3 center,vec2 p,vec2 px,float q,float sat){"+
        "vec3 result=c;q=clamp(q,0.,1.);"+
        "if(q>0.){vec2 grid=p/px-.5,f=fract(grid),o=(floor(grid)+.5)*px;"+
        "vec3 a=qualitySample(o),b=qualitySample(o+vec2(px.x,0.)),d=qualitySample(o+vec2(0.,px.y)),e=qualitySample(o+px);"+
        "vec3 lo=min(min(a,b),min(d,e)),hi=max(max(a,b),max(d,e));"+
        "vec2 grad=vec2(lum(b+e-a-d),lum(d+e-a-b));float contrast=length(grad);"+
        "vec2 n=grad/max(contrast,.0001);float edge=smoothstep(.04,.40,contrast);"+
        "vec3 sum=vec3(0.);float total=0.;"+
        "for(int y=-1;y<=2;y++){for(int x=-1;x<=2;x++){vec2 off=vec2(float(x),float(y)),z=off-f;"+
        "float w=cubic(z.x)*cubic(z.y);"+
        "float crossEdge=abs(dot(z,n));w*=1.-.24*edge*smoothstep(.5,1.8,crossEdge);"+
        "sum+=qualitySample(o+off*px)*w;total+=w;}}"+
        "vec3 reconstructed=sum/max(total,.25);"+
        "vec3 allowance=(hi-lo)*(.06*q);reconstructed=clamp(reconstructed,lo-allowance,hi+allowance);"+
        "result=mix(c,reconstructed,q);}"+
        "return clamp(mix(vec3(lum(result)),result,sat),0.,1.);}";
    static int clamp(int value,int min,int max){return Math.max(min,Math.min(max,value));}
    static float amount(SharedPreferences p){float q=(clamp(p.getInt("qualityLevel",MIN),MIN,MAX)-MIN)/(float)(MAX-MIN);return (float)Math.pow(q,.82);}
    static String levelLabel(int level){return level==0?"Выкл.":Integer.toString(level);}
    static float saturation(SharedPreferences p){return clamp(p.getInt("sat",100),0,200)/100f;}
}
