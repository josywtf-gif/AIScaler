package com.josywtf.aiscaler;

/**
 * AMD FidelityFX FSR 1.0, GLES 2/3 fragment adaptation of the full-precision
 * EASU and RCAS algorithms from GPUOpen's ffx_fsr1.h (MIT).
 * Copyright (c) 2021 Advanced Micro Devices, Inc. All rights reserved.
 * See assets/third_party_licenses/amd-fsr1.txt.
 * SDR, display-encoded RGB as required by FSR1, not linear-light HDR.
 */
final class AIQuality {
    private AIQuality(){}
    static final int MIN=0,MAX=5;
    static int saturationLevel(int percent){return Math.max(1,Math.min(5,Math.round((percent-100)/5f)));}
    static int saturationPercent(int level){return 100+5*Math.max(1,Math.min(5,level));}
    // Same 1..5 stops as GameNative; zero is a true bypass.
    static float stops(int level){return .5f*(5-Math.max(1,Math.min(5,level)));}
    static float strength(int level){return level<=0?0f:(float)Math.pow(2.,-stops(level));}
    static boolean needsEasu(int level,int w,int h,float sourceW,float sourceH){
        return level>0&&w>=sourceW-.01f&&h>=sourceH-.01f&&(w>sourceW+.01f||h>sourceH+.01f);
    }

    // Cap reconstruction at a 900p pixel budget, preserving aspect ratio
    // and never downscaling the captured content.
    static float easuScale(int w,int h,float sw,float sh){
        double budget=1600.0*900.0;
        return (float)Math.min(1.,Math.max(Math.sqrt(budget/Math.max(1.,(double)w*h)),Math.max(sw/w,sh/h)));
    }

    static float sgsrScale(int w,int h,float sw,float sh,boolean hot){
        if(!hot)return easuScale(w,h,sw,sh);
        return (float)Math.min(1.,Math.max(Math.sqrt(1280.0*720.0/Math.max(1.,(double)w*h)),Math.max(sw/w,sh/h)));
    }

    private static final String INPUT="""
        #extension GL_OES_EGL_image_external : require
        precision highp float;
        varying vec2 vUV;
        uniform highp samplerExternalOES image;
        uniform mat4 uMatrix,uCrop;
        uniform vec2 uStep;
        vec3 sampleSource(vec2 p){
            vec2 lo=uCrop[3].xy+.5*uStep;
            vec2 hi=uCrop[3].xy+vec2(uCrop[0].x,uCrop[1].y)-.5*uStep;
            vec2 q=clamp(p,lo,max(lo,hi));
            return texture2D(image,uMatrix[0].xy*q.x+uMatrix[1].xy*q.y+uMatrix[3].xy).rgb;
        }
        float fsrLuma(vec3 c){return .5*(c.r+c.b)+c.g;}
        """;


    // SGSR1 edge-direction filter, adapted from Qualcomm's BSD-3-Clause
    // sgsr/v1/include/glsl/sgsr1_shader_mobile_edge_direction.frag.
    // Copyright (c) 2025, Qualcomm Innovation Center, Inc.
    // See assets/third_party_licenses/snapdragon-gsr.txt.
    // Explicit center taps replace textureGather for GLES2/OES compatibility.
    // Crop and producer transforms are applied independently to every tap.
    private static final String SGSR_CORE=INPUT+"""
        uniform float uQuality,uSat,uGenerated;
        float gsrLuma(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}
        float gsrTap(vec2 base,vec2 offset){return gsrLuma(sampleSource(base+offset*uStep));}
        vec2 gsrWeight(vec2 d,float c,vec3 data){
            float ed=d.x*data.z+d.y*data.y;
            float x=dot(d,d)+ed*ed*(clamp(c*c*data.x,0.,1.)*.7-1.);
            float a=x-4.,b=x*a-a,w=b*a*a;
            return vec2(w,w*c);
        }
        vec3 gsr(vec2 p){
            vec3 color=sampleSource(p);
            if(uQuality<=0.)return color;
            vec2 pos=p/uStep-.5,pl=fract(pos),base=(floor(pos)+.5)*uStep;
            float m=gsrTap(base,vec2(0.,0.)),j=gsrTap(base,vec2(0.,1.));
            float g=gsrTap(base,vec2(1.,0.)),k=gsrTap(base,vec2(1.,1.));
            float lo=min(min(m,j),min(g,k)),hi=max(max(m,j),max(g,k));
            if(hi-lo<4./255.)return color;
            vec4 left=vec4(gsrTap(base,vec2(-1.,1.)),j,m,gsrTap(base,vec2(-1.,0.)));
            vec4 right=vec4(k,gsrTap(base,vec2(2.,1.)),gsrTap(base,vec2(2.,0.)),g);
            vec4 ud=vec4(gsrTap(base,vec2(0.,-1.)),gsrTap(base,vec2(1.,-1.)),gsrTap(base,vec2(1.,2.)),gsrTap(base,vec2(0.,2.)));
            float mean=.25*(m+j+g+k);
            left-=mean;right-=mean;ud-=mean;
            float total=dot(abs(left)+abs(right)+abs(ud),vec4(1.));
            float norm=10.14185/max(total,1e-5);
            vec2 d=vec2(right.x-left.z+right.w-left.y,right.x-left.z-right.w+left.y);
            d*=inversesqrt(dot(d,d)+3.075740e-5);
            vec3 data=vec3(norm*norm,d);
            vec2 w=gsrWeight(pl+vec2(0.,1.),ud.x,data);
            w+=gsrWeight(pl+vec2(-1.,1.),ud.y,data);
            w+=gsrWeight(pl+vec2(-1.,-2.),ud.z,data);
            w+=gsrWeight(pl+vec2(0.,-2.),ud.w,data);
            w+=gsrWeight(pl+vec2(1.,-1.),left.x,data);
            w+=gsrWeight(pl+vec2(0.,-1.),left.y,data);
            w+=gsrWeight(pl,left.z,data);
            w+=gsrWeight(pl+vec2(1.,0.),left.w,data);
            w+=gsrWeight(pl+vec2(-1.,-1.),right.x,data);
            w+=gsrWeight(pl+vec2(-2.,-1.),right.y,data);
            w+=gsrWeight(pl+vec2(-2.,0.),right.z,data);
            w+=gsrWeight(pl+vec2(-1.,0.),right.w,data);
            if(abs(w.x)<1e-5)return color;
            float y=gsrLuma(color);
            float reconstructed=clamp(mean+w.y/w.x,lo,hi);
            // Reuse SGSR's existing taps for bounded adaptive sharpening.
            float detail=reconstructed-mean;
            float gain=uQuality*mix(1.05,.25,uGenerated);
            float boost=gain*detail*smoothstep(4./255.,20./255.,hi-lo);
            float margin=min((hi-lo)*.12,12./255.)*uQuality*(1.-uGenerated);
            float enhanced=clamp(reconstructed+boost,lo-margin,hi+margin);
            float limit=mix(42.,18.,uGenerated)/255.;
            return color+clamp(mix(y,enhanced,uQuality)-y,-limit,limit);
        }
        """;
    static final String SGSR=SGSR_CORE+PostProcess.GLSL+"""
        void main(){
            vec2 p=(uCrop*vec4(vUV,0.,1.)).xy;
            vec3 c=gsr(p);
            if(uSat!=1.)c=mix(vec3(dot(c,vec3(.2126,.7152,.0722))),c,uSat);
            gl_FragColor=vec4(postGrade(clamp(c,0.,1.)),1.);
        }
        """;
    static final String SGSR_PROBE=SGSR_CORE+"""
        void main(){
            vec2 p=(uCrop*vec4(vUV,0.,1.)).xy;
            vec3 c=sampleSource(p),s=gsr(p),d=abs(s-c);
            float peak=max(d.r,max(d.g,d.b));
            float clipped=(min(s.r,min(s.g,s.b))<0.||max(s.r,max(s.g,s.b))>1.)?1.:0.;
            gl_FragColor=vec4(clamp(peak,0.,1.),clipped,step(.02,peak),1.);
        }
        """;

    // AMD's 12-tap anisotropic Lanczos approximation. Sample actual source
    // texel centers, after the crop/producer transform, not interpolated taps.
    static final String EASU=INPUT+"""
        void edge(inout vec2 dir,inout float len,float w,float a,float b,float c,float d,float e){
            vec2 g=vec2(d-b,e-a);
            vec2 denom=max(abs(vec2(d,e)-c),abs(c-vec2(b,a)));
            vec2 reversal=clamp(abs(g)/max(denom,vec2(1e-6)),0.,1.);
            dir+=g*w;
            len+=dot(reversal,reversal)*w;
        }
        void tap(inout vec3 color,inout float weight,vec2 delta,vec2 dir,vec2 len,float lob,float limit,vec3 rgb){
            vec2 v=vec2(dot(delta,dir),dot(delta,vec2(-dir.y,dir.x)))*len;
            float d2=min(dot(v,v),limit);
            float a=lob*d2-1.,b=.4*d2-1.;
            float w=(1.5625*b*b-.5625)*a*a;
            color+=w*rgb;
            weight+=w;
        }
        void main(){
            vec2 source=(uCrop*vec4(vUV,0.,1.)).xy/uStep-.5;
            vec2 f=fract(source),base=(floor(source)+.5)*uStep;
            vec3 b=sampleSource(base+vec2(0.,-1.)*uStep);
            vec3 c=sampleSource(base+vec2(1.,-1.)*uStep);
            vec3 e=sampleSource(base+vec2(-1.,0.)*uStep);
            vec3 m=sampleSource(base);
            vec3 g=sampleSource(base+vec2(1.,0.)*uStep);
            vec3 h=sampleSource(base+vec2(2.,0.)*uStep);
            vec3 i=sampleSource(base+vec2(-1.,1.)*uStep);
            vec3 j=sampleSource(base+vec2(0.,1.)*uStep);
            vec3 k=sampleSource(base+vec2(1.,1.)*uStep);
            vec3 l=sampleSource(base+vec2(2.,1.)*uStep);
            vec3 n=sampleSource(base+vec2(0.,2.)*uStep);
            vec3 o=sampleSource(base+vec2(1.,2.)*uStep);
            vec2 dir=vec2(0.);float len=0.;
            float lm=fsrLuma(m),lg=fsrLuma(g),lj=fsrLuma(j),lk=fsrLuma(k);
            edge(dir,len,(1.-f.x)*(1.-f.y),fsrLuma(b),fsrLuma(e),lm,lg,lj);
            edge(dir,len,f.x*(1.-f.y),fsrLuma(c),lm,lg,fsrLuma(h),lk);
            edge(dir,len,(1.-f.x)*f.y,lm,fsrLuma(i),lj,lk,fsrLuma(n));
            edge(dir,len,f.x*f.y,lg,lj,lk,fsrLuma(l),fsrLuma(o));
            float mag=dot(dir,dir);
            dir=mag<1./32768.?vec2(1.,0.):dir*inversesqrt(max(mag,1e-6));
            len*=.5;len*=len;
            float stretch=1./max(abs(dir.x),abs(dir.y));
            vec2 anisotropy=vec2(1.+(stretch-1.)*len,1.-.5*len);
            float lob=.5+(.21-.5)*len,limit=1./lob;
            vec3 lo=min(min(m,g),min(j,k)),hi=max(max(m,g),max(j,k));
            vec3 sum=vec3(0.);float weight=0.;
            tap(sum,weight,vec2(0.,-1.)-f,dir,anisotropy,lob,limit,b);
            tap(sum,weight,vec2(1.,-1.)-f,dir,anisotropy,lob,limit,c);
            tap(sum,weight,vec2(-1.,1.)-f,dir,anisotropy,lob,limit,i);
            tap(sum,weight,vec2(0.,1.)-f,dir,anisotropy,lob,limit,j);
            tap(sum,weight,-f,dir,anisotropy,lob,limit,m);
            tap(sum,weight,vec2(-1.,0.)-f,dir,anisotropy,lob,limit,e);
            tap(sum,weight,vec2(1.,1.)-f,dir,anisotropy,lob,limit,k);
            tap(sum,weight,vec2(2.,1.)-f,dir,anisotropy,lob,limit,l);
            tap(sum,weight,vec2(2.,0.)-f,dir,anisotropy,lob,limit,h);
            tap(sum,weight,vec2(1.,0.)-f,dir,anisotropy,lob,limit,g);
            tap(sum,weight,vec2(1.,2.)-f,dir,anisotropy,lob,limit,o);
            tap(sum,weight,vec2(0.,2.)-f,dir,anisotropy,lob,limit,n);
            gl_FragColor=vec4(clamp(sum/max(weight,1e-6),lo,hi),1.);
        }
        """;

    // RCAS 5-tap cross, AMD range limiters and optional RCAS_DENOISE.
    // The final draw also applies the existing independent color controls.
    static final String OUTPUT=INPUT+"""
        uniform float uQuality,uSat,uGenerated;
        uniform vec2 uOutputStep;
        vec3 rcas(vec3 e,vec2 p){
            vec3 b=sampleSource(p-vec2(0.,uOutputStep.y));
            vec3 d=sampleSource(p-vec2(uOutputStep.x,0.));
            vec3 f=sampleSource(p+vec2(uOutputStep.x,0.));
            vec3 h=sampleSource(p+vec2(0.,uOutputStep.y));
            vec3 mn=min(min(b,d),min(f,h)),mx=max(max(b,d),max(f,h));
            vec3 hitMin=min(mn,e)/max(4.*mx,vec3(1e-6));
            vec3 hitMax=(1.-max(mx,e))/min(4.*mn-4.,vec3(-1e-6));
            vec3 lobes=max(-hitMin,hitMax);
            float lobe=clamp(max(lobes.r,max(lobes.g,lobes.b)),-.1875,0.)*uQuality;
            float bl=fsrLuma(b),dl=fsrLuma(d),el=fsrLuma(e),fl=fsrLuma(f),hl=fsrLuma(h);
            float range=max(el,max(max(bl,dl),max(fl,hl)))-min(el,min(min(bl,dl),min(fl,hl)));
            float noise=clamp(abs(.25*(bl+dl+fl+hl)-el)/max(range,1e-6),0.,1.);
            // Strong contrast already has a clear edge: suppress extra ringing without extra taps.
            lobe*=(1.-.5*noise)*(1.-.35*smoothstep(.35,1.4,range));
            // Avoid amplifying double edges in interpolated frames.
            lobe*=1.-uGenerated*.45*max(noise,smoothstep(.08,.55,range));
            return (e+lobe*(b+d+f+h))/(1.+4.*lobe);
        }
        """+PostProcess.GLSL+"""
        void main(){
            vec2 p=(uCrop*vec4(vUV,0.,1.)).xy;
            vec3 c=sampleSource(p);
            if(uQuality>0.)c=rcas(c,p);
            if(uSat!=1.)c=mix(vec3(dot(c,vec3(.2126,.7152,.0722))),c,uSat);
            gl_FragColor=vec4(postGrade(clamp(c,0.,1.)),1.);
        }
        """;
    // Dedicated bypass: no RCAS branch or neighbor texture reads when disabled.
    static final String OUTPUT_BYPASS=OUTPUT.replace("if(uQuality>0.)c=rcas(c,p);", "");
    // Sparse diagnostic: measure RCAS change and pre-clamp excursions,
    // before color grading. Not a ground-truth quality score.
    static final String QUALITY_PROBE=OUTPUT.substring(0,OUTPUT.lastIndexOf("void main(){"))+"""
        void main(){
            vec2 p=(uCrop*vec4(vUV,0.,1.)).xy;
            vec3 c=sampleSource(p),s=uQuality>0.?rcas(c,p):c;
            vec3 d=abs(s-c);
            float peak=max(d.r,max(d.g,d.b));
            float clipped=(min(s.r,min(s.g,s.b))<0.||max(s.r,max(s.g,s.b))>1.)?1.:0.;
            gl_FragColor=vec4(clamp(peak,0.,1.),clipped,step(.02,peak),1.);
        }
        """;
}
