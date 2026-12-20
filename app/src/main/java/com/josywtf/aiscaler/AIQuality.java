package com.josywtf.aiscaler;

/** Bilinear resampling, bounded adaptive texture detail and color in one draw. */
final class AIQuality {
    private AIQuality(){}
    static final int MIN=0,MAX=5;
    static final double SLIDER_CURVE=1.0;
    static int saturationLevel(int percent){return Math.max(1,Math.min(5,Math.round((percent-100)/5f)));}
    static int saturationPercent(int level){return 100+5*Math.max(1,Math.min(5,level));}

    // Hardware linear filtering supplies subpixel interpolation. Four neighboring
    // bilinear samples serve both edge protection and sharpening; no extra target.
    static final String SHADER="""
        float lum(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}
        vec3 enhance(vec3 c,vec2 p,vec2 px,float q,float sat){
            vec3 result=c;
            if(q>0.){
                vec3 l=qualitySample(p-vec2(px.x,0.)),r=qualitySample(p+vec2(px.x,0.));
                vec3 d=qualitySample(p-vec2(0.,px.y)),u=qualitySample(p+vec2(0.,px.y));
                vec3 blur=.25*(l+r+d+u);
                vec3 lo=min(c,min(min(l,r),min(d,u))),hi=max(c,max(max(l,r),max(d,u)));
                vec3 range=hi-lo;
                float contrast=max(range.r,max(range.g,range.b));
                vec3 directional=max(abs(r-l),abs(u-d));
                float gradient=max(directional.r,max(directional.g,directional.b));
                // Protect strong contours, but retain low- and mid-contrast texture detail.
                float edge=max(smoothstep(.30,.58,contrast),smoothstep(.08,.24,gradient));
                vec3 base=mix(c,blur,.12*q*edge);
                float gate=smoothstep(.003,.018,contrast)*(1.-edge);
                vec3 delta=clamp((c-blur)*(2.8*q*gate),vec3(-.10),vec3(.10));
                // A small texture-only headroom restores contrast at local extrema.
                // Per-channel bounds avoid one saturated channel disabling all detail.
                float balance=1.-smoothstep(.45,.95,gradient/max(contrast,.001));
                vec3 margin=min(range*.45,vec3(.045))*q*gate*balance;
                result=clamp(base+delta,lo-margin,hi+margin);
            }
            if(sat==1.)return clamp(result,0.,1.);
            return clamp(mix(vec3(lum(result)),result,sat),0.,1.);
        }
        """;
    static final String OUTPUT="""
        #extension GL_OES_EGL_image_external : require
        precision highp float;
        varying vec2 vUV;
        uniform highp samplerExternalOES image;
        uniform mat4 uMatrix,uCrop;
        uniform vec2 uStep;
        uniform float uQuality,uSat;
        vec3 qualitySample(vec2 p){
            // Do not sample black padding around a cropped game or outside the producer crop.
            vec2 lo=uCrop[3].xy+.5*uStep;
            vec2 hi=uCrop[3].xy+vec2(uCrop[0].x,uCrop[1].y)-.5*uStep;
            return texture2D(image,(uMatrix*vec4(clamp(p,lo,max(lo,hi)),0.,1.)).xy).rgb;
        }
        """+SHADER+PostProcess.GLSL+"""
        void main(){
            vec2 p=(uCrop*vec4(vUV,0.,1.)).xy;
            vec3 c=qualitySample(p);
            gl_FragColor=vec4(postGrade(enhance(c,p,uStep,uQuality,uSat)),1.);
        }
        """;
}
