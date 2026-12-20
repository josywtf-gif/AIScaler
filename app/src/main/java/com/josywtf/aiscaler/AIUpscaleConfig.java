package com.josywtf.aiscaler;

// OpenGL ES adaptation of AMD FidelityFX FSR 1 EASU and RCAS.
// https://github.com/GPUOpen-Effects/FidelityFX-FSR/blob/master/ffx-fsr/ffx_fsr1.h
// Copyright (c) 2021 Advanced Micro Devices, Inc. All rights reserved.
// Permission is hereby granted, free of charge, to any person obtaining a copy
// of this software and associated documentation files (the "Software"), to deal
// in the Software without restriction, including without limitation the rights
// to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
// copies of the Software, and to permit persons to whom the Software is
// furnished to do so, subject to the following conditions:
// The above copyright notice and this permission notice shall be included in
// all copies or substantial portions of the Software.
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
// IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
// FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
// AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
// LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
// OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
// THE SOFTWARE.

// Profile geometry and both FSR1 shader kernels are deliberately kept here.
final class AIUpscaleConfig {
    static final int OUTPUT_RESOLUTION=720;
    static final int DEFAULT_MODE=50;
    static final int[] MODES={70,60,50,40};
    static final String[] LABELS={"Ультра качество","Качество","Баланс","Производительность"};
    static final float RCAS_STRENGTH=.45f;
    static int normalize(int mode){
        switch(mode){case 83:case 75:case 67:case 70:return 70;case 60:case 50:case 40:return mode;default:return DEFAULT_MODE;}
    }
    static double ratio(int mode){
        // Keep stored profile IDs stable; use the standard FSR 1 scale factors.
        switch(normalize(mode)){case 70:return 1.0/1.3;case 60:return 1.0/1.5;case 50:return 1.0/1.7;default:return 1.0/2.0;}
    }
    static int[] targetSize(int resolution,boolean landscape){
        if(resolution!=720&&resolution!=1080)throw new IllegalArgumentException("Invalid output resolution");
        int width=resolution==720?1280:1920;
        return landscape?new int[]{width,resolution}:new int[]{resolution,width};
    }
    static int[] size(int width,int height,int density,boolean enabled,int mode){
        width=Math.max(1,width);height=Math.max(1,height);
        double cap=Math.min(1.0,Math.min(1440.0/Math.min(width,height),2560.0/Math.max(width,height)));
        // Apply profile relative to the actual no-FSR virtual display baseline, not the physical screen.
        double scale=cap*(enabled?ratio(mode):1.0);
        int w=Math.max(240,(int)Math.round(width*scale)),h=Math.max(240,(int)Math.round(height*scale));
        if(Math.max(w,h)<320){if(w>=h)w=320;else h=320;}
        return new int[]{w,h,Math.max(72,Math.min(480,(int)Math.round(density*scale)))};
    }
    static final String EASU="""
        #extension GL_OES_EGL_image_external : require
        precision highp float;
        varying vec2 vUV;
        uniform highp samplerExternalOES image;
        uniform mat4 uMatrix,uCrop;
        uniform vec2 uSize;
        float lum(vec3 c){return .5*c.r+c.g+.5*c.b;}
        vec3 tap(float x,float y){
            vec2 uv=vec2(x,y);
            return texture2D(image,(uMatrix*vec4(uv,0.,1.)).xy).rgb;
        }
        void edge(inout vec2 dir,inout float len,float w,float a,float b,float c,float d,float e){
            vec2 delta=vec2(d-b,e-a);
            vec2 den=max(vec2(abs(d-c),abs(e-c)),vec2(abs(c-b),abs(c-a)));
            vec2 k=clamp(abs(delta)/max(den,vec2(1e-6)),0.,1.);
            dir+=delta*w;len+=dot(k,k)*w;
        }
        void accum(inout vec3 col,inout float total,vec2 off,vec2 dir,vec2 len,float lob,vec3 c){
            vec2 v=vec2(dot(off,dir),dot(off,vec2(-dir.y,dir.x)))*len;
            float d=min(dot(v,v),1./lob);
            float wb=.4*d-1.,wa=lob*d-1.;
            float w=(1.5625*wb*wb-.5625)*wa*wa;
            col+=c*w;total+=w;
        }
        void main(){
            vec2 pos=(uCrop*vec4(vUV,0.,1.)).xy*uSize-.5;
            vec2 fp=floor(pos),p=pos-fp;
            // Four distinct columns and rows cover all twelve reconstruction taps.
            vec2 cropLo=floor(uCrop[3].xy*uSize+.5);
            vec2 cropHi=floor((uCrop[3].xy+vec2(uCrop[0].x,uCrop[1].y))*uSize+.5)-1.;
            cropHi=min(max(cropLo,cropHi),uSize-1.);cropLo=max(cropLo,vec2(0.));
            const vec4 offsets=vec4(-1.,0.,1.,2.);
            vec4 x=(clamp(fp.x+offsets,cropLo.x,cropHi.x)+.5)/uSize.x;
            vec4 y=(clamp(fp.y+offsets,cropLo.y,cropHi.y)+.5)/uSize.y;
            vec3 b=tap(x.y,y.x),c=tap(x.z,y.x);
            vec3 e=tap(x.x,y.y),f=tap(x.y,y.y),g=tap(x.z,y.y),h=tap(x.w,y.y);
            vec3 i=tap(x.x,y.z),j=tap(x.y,y.z),k=tap(x.z,y.z),l=tap(x.w,y.z);
            vec3 n=tap(x.y,y.w),o=tap(x.z,y.w);
            float lf=lum(f),lg=lum(g),lj=lum(j),lk=lum(k);
            vec2 dir=vec2(0.);float len=0.;
            edge(dir,len,(1.-p.x)*(1.-p.y),lum(b),lum(e),lf,lg,lj);
            edge(dir,len,p.x*(1.-p.y),lum(c),lf,lg,lum(h),lk);
            edge(dir,len,(1.-p.x)*p.y,lf,lum(i),lj,lk,lum(n));
            edge(dir,len,p.x*p.y,lg,lj,lk,lum(l),lum(o));
            float d2=dot(dir,dir);dir=d2<1./32768.?vec2(1.,0.):dir*inversesqrt(d2);
            len*=.5;len*=len;
            float stretch=1./max(abs(dir.x),abs(dir.y));
            vec2 aniso=vec2(1.+(stretch-1.)*len,1.-.5*len);
            float lob=.5-.29*len;
            vec3 col=vec3(0.);float total=0.;
            accum(col,total,vec2(0.,-1.)-p,dir,aniso,lob,b);
            accum(col,total,vec2(1.,-1.)-p,dir,aniso,lob,c);
            accum(col,total,vec2(-1.,0.)-p,dir,aniso,lob,e);
            accum(col,total,-p,dir,aniso,lob,f);
            accum(col,total,vec2(1.,0.)-p,dir,aniso,lob,g);
            accum(col,total,vec2(2.,0.)-p,dir,aniso,lob,h);
            accum(col,total,vec2(-1.,1.)-p,dir,aniso,lob,i);
            accum(col,total,vec2(0.,1.)-p,dir,aniso,lob,j);
            accum(col,total,vec2(1.,1.)-p,dir,aniso,lob,k);
            accum(col,total,vec2(2.,1.)-p,dir,aniso,lob,l);
            accum(col,total,vec2(0.,2.)-p,dir,aniso,lob,n);
            accum(col,total,vec2(1.,2.)-p,dir,aniso,lob,o);
            vec3 lo=min(min(f,g),min(j,k)),hi=max(max(f,g),max(j,k));
            // Subpixel AA from the existing four central taps; no extra texture reads.
            vec3 aa=mix(mix(f,g,p.x),mix(j,k,p.x),p.y);
            col=mix(clamp(col/max(total,1e-6),lo,hi),aa,.20+.12*len);total=1.;
            gl_FragColor=vec4(clamp(col/max(total,1e-6),lo,hi),1.);
        }
        """;
    // A cached final FSR image is already at output size; preserve pixel centers.
    static final String BLIT="""
        precision highp float;
        varying vec2 vUV;
        uniform highp sampler2D image;
        void main(){gl_FragColor=texture2D(image,vUV);}
        """;
    static final String RCAS="""
        precision highp float;
        varying vec2 vUV;
        uniform highp sampler2D image;
        uniform vec2 uStep;
        uniform float uSharp,uSat;
        float lum(vec3 c){return .5*c.r+c.g+.5*c.b;}
        void main(){
            vec3 e=texture2D(image,vUV).rgb;
            vec3 result=e;
            if(uSharp>0.){
            vec3 b=texture2D(image,vUV-vec2(0.,uStep.y)).rgb;
            vec3 h=texture2D(image,vUV+vec2(0.,uStep.y)).rgb;
            vec3 d=texture2D(image,vUV-vec2(uStep.x,0.)).rgb;
            vec3 f=texture2D(image,vUV+vec2(uStep.x,0.)).rgb;
            vec3 mn=min(min(b,d),min(f,h)),mx=max(max(b,d),max(f,h));
            vec3 hitMin=min(mn,e)/max(4.*mx,vec3(1e-6));
            vec3 hitMax=-(1.-max(mx,e))/max(4.*(1.-mn),vec3(1e-6));
            vec3 lobes=max(-hitMin,hitMax);
            float lobe=clamp(max(lobes.r,max(lobes.g,lobes.b)),-.1875,0.)*uSharp;
            float bl=lum(b),dl=lum(d),el=lum(e),fl=lum(f),hl=lum(h);
            float range=max(el,max(max(bl,dl),max(fl,hl)))-min(el,min(min(bl,dl),min(fl,hl)));
            lobe*=1.-.5*clamp(abs(.25*(bl+dl+fl+hl)-el)/max(range,1e-6),0.,1.);
            result=(e+lobe*(b+d+f+h))/(1.+4.*lobe);
            }
            if(uSat==1.){gl_FragColor=vec4(clamp(result,0.,1.),1.);return;}
            float gray=dot(result,vec3(.2126,.7152,.0722));
            gl_FragColor=vec4(clamp(mix(vec3(gray),result,uSat),0.,1.),1.);
        }
        """;
}
