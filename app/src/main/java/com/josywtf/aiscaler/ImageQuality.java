package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class ImageQuality {
    static final int MIN=0,MAX=5;
    // Adapted from Snapdragon Game Super Resolution 1, mobile edge-direction shader.
    // Copyright (c) 2023, 2025, Qualcomm Innovation Center, Inc. All rights reserved.
    // SPDX-License-Identifier: BSD-3-Clause
    // See assets/third_party_licenses/snapdragon-gsr.txt. GLES2 explicit texel
    // samples replace textureGather; both OES and 2D use the same source grid.
    // One output pass, no history, no intermediate full-resolution texture.
    static final String SHADER=
        "float lum(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}"+
        "float gsrY(vec2 p){return qualitySample(p).g;}"+
        "float lanczos(float x){float a=x-4.;return (x*a-a)*a*a;}"+
        "vec2 gsrWeight(vec2 d,float c,float scale,vec2 normal){"+
        "float n=dot(d,normal);float x=dot(d,d)+n*n*(.7*clamp(c*c*scale,0.,1.)-1.);"+
        "float w=lanczos(clamp(x,0.,4.));return vec2(w,w*c);}"+
        "vec3 enhance(vec3 c,vec3 center,vec2 p,vec2 px,float q,float sat){"+
        "q=clamp(q,0.,1.);vec3 result=c;"+
        "if(q>0.){vec2 grid=p/px-.5;vec2 f=fract(grid);vec2 o=(floor(grid)+.5)*px;"+
        "float a=gsrY(o),b=gsrY(o+vec2(px.x,0.)),d=gsrY(o+vec2(0.,px.y)),e=gsrY(o+px);"+
        "float lo=min(min(a,b),min(d,e)),hi=max(max(a,b),max(d,e));"+
        "if(hi-lo>.012){"+
        "float l0=gsrY(o+vec2(-px.x,0.)),l1=gsrY(o+vec2(-px.x,px.y)),r0=gsrY(o+vec2(2.*px.x,0.)),r1=gsrY(o+vec2(2.*px.x,px.y));"+
        "float t0=gsrY(o+vec2(0.,-px.y)),t1=gsrY(o+vec2(px.x,-px.y)),b0=gsrY(o+vec2(0.,2.*px.y)),b1=gsrY(o+vec2(px.x,2.*px.y));"+
        "float mean=.25*(a+b+d+e);"+
        "a-=mean;b-=mean;d-=mean;e-=mean;l0-=mean;l1-=mean;r0-=mean;r1-=mean;t0-=mean;t1-=mean;b0-=mean;b1-=mean;"+
        "float sum=abs(a)+abs(b)+abs(d)+abs(e)+abs(l0)+abs(l1)+abs(r0)+abs(r1)+abs(t0)+abs(t1)+abs(b0)+abs(b1);"+
        "float scale=10.14185/max(sum,.035);scale*=scale;"+
        "vec2 grad=vec2(b+e-a-d,d+e-a-b);vec2 normal=grad*inversesqrt(dot(grad,grad)+.0000307574);"+
        "vec2 w=gsrWeight(f,a,scale,normal);w+=gsrWeight(f-vec2(1.,0.),b,scale,normal);w+=gsrWeight(f-vec2(0.,1.),d,scale,normal);w+=gsrWeight(f-vec2(1.,1.),e,scale,normal);"+
        "w+=gsrWeight(f-vec2(-1.,0.),l0,scale,normal);w+=gsrWeight(f-vec2(-1.,1.),l1,scale,normal);w+=gsrWeight(f-vec2(2.,0.),r0,scale,normal);w+=gsrWeight(f-vec2(2.,1.),r1,scale,normal);"+
        "w+=gsrWeight(f-vec2(0.,-1.),t0,scale,normal);w+=gsrWeight(f-vec2(1.,-1.),t1,scale,normal);w+=gsrWeight(f-vec2(0.,2.),b0,scale,normal);w+=gsrWeight(f-vec2(1.,2.),b1,scale,normal);"+
        "float reconstructed=abs(w.x)>.001?w.y/w.x:c.g-mean;"+
        "float target=clamp(mean+reconstructed*(1.+q),lo,hi);"+
        "float delta=clamp(target-c.g,-.15,.15);result=clamp(c+vec3(delta*q),0.,1.);}}"+
        "return clamp(mix(vec3(lum(result)),result,sat),0.,1.);}";
    static int clamp(int value,int min,int max){return Math.max(min,Math.min(max,value));}
    static float amount(SharedPreferences p){float q=(clamp(p.getInt("qualityLevel",MIN),MIN,MAX)-MIN)/(float)(MAX-MIN);return (float)Math.pow(q,.82);}
    static String levelLabel(int level){return level==0?"Выкл.":Integer.toString(level);}
    static float saturation(SharedPreferences p){return clamp(p.getInt("sat",100),0,200)/100f;}
}
