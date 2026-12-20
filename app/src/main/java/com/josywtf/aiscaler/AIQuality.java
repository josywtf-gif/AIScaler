package com.josywtf.aiscaler;

/** Edge-directed resampling, bounded adaptive texture detail and color in one draw. */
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
    // Four source texels reconstruct a subpixel triangle along the most coherent
    // diagonal. On ambiguous textures use continuous, contrast-adaptive weights.
    static final String UPSCALE="""
        mediump float max3(mediump vec3 v){return max(v.r,max(v.g,v.b));}
        mediump vec3 reconstruct(vec2 p,vec2 px,mediump float q){
            vec2 grid=p/px-.5,f=fract(grid),o=(floor(grid)+.5)*px;
            mediump vec3 a=qualitySample(o),b=qualitySample(o+vec2(px.x,0.));
            mediump vec3 c=qualitySample(o+vec2(0.,px.y)),d=qualitySample(o+px);
            mediump vec3 lo=min(min(a,b),min(c,d)),hi=max(max(a,b),max(c,d));
            mediump float contrast=max3(hi-lo);
            mediump float mainDiag=max3(abs(a-d)),otherDiag=max3(abs(b-c));
            mediump float diagonal=otherDiag-mainDiag;
            mediump float direction=smoothstep(.025,.20,abs(diagonal));
            // Change the subpixel weights in texture areas without ringing.
            mediump vec2 bend=f*(1.-f)*(2.*f-1.)*(.30+.70*q);
            mediump vec3 top=mix(a,b,f.x+bend.x*(1.-smoothstep(.16,.54,max3(abs(a-b)))));
            mediump vec3 bottom=mix(c,d,f.x+bend.x*(1.-smoothstep(.16,.54,max3(abs(c-d)))));
            mediump vec3 base=mix(top,bottom,f.y+bend.y*(1.-smoothstep(.16,.54,max3(abs(top-bottom)))));
            // Triangular interpolation cancels the bilinear saddle along coherent edges.
            mediump float plus=min(f.x*(1.-f.y),f.y*(1.-f.x));
            mediump float minus=min(f.x*f.y,(1.-f.x)*(1.-f.y));
            base+=(a-b-c+d)*direction*(diagonal>0.?plus:-minus);
            // Bounded texture contrast recovery, tapered to zero on cell boundaries.
            mediump float window=4.*min(f.x*(1.-f.x),f.y*(1.-f.y));
            mediump float gate=smoothstep(.003,.018,contrast)*(1.-smoothstep(.16,.42,contrast))*(1.-direction);
            // Headroom only for alternating texture, never on a monotonic edge.
            mediump float texture=1.-smoothstep(.25,.80,max(mainDiag,otherDiag)/max(contrast,.001));
            mediump vec3 margin=min((hi-lo)*.20,vec3(.025))*q*gate*window*texture;
            mediump float gain=.30+q*(3.5-2.35*min(1.,contrast*13.));
            mediump vec3 delta=(base-.25*(a+b+c+d))*gain*gate*window;
            return clamp(base+delta,lo-margin,hi+margin);
        }
        """;
    static final String OUTPUT="""
        #extension GL_OES_EGL_image_external : require
        precision highp float;
        varying vec2 vUV;
        uniform highp samplerExternalOES image;
        uniform mat4 uMatrix,uCrop;
        uniform vec2 uStep;
        uniform float uQuality,uSat,uUpscale;
        vec3 qualitySample(vec2 p){
            // Do not sample black padding around a cropped game or outside the producer crop.
            vec2 lo=uCrop[3].xy+.5*uStep;
            vec2 hi=uCrop[3].xy+vec2(uCrop[0].x,uCrop[1].y)-.5*uStep;
            return texture2D(image,(uMatrix*vec4(clamp(p,lo,max(lo,hi)),0.,1.)).xy).rgb;
        }
        """+SHADER+UPSCALE+PostProcess.GLSL+"""
        void main(){
            vec2 p=(uCrop*vec4(vUV,0.,1.)).xy;
            vec3 c;
            if(uUpscale>.5){
                c=reconstruct(p,uStep,uQuality);
                if(uSat!=1.)c=mix(vec3(lum(c)),c,uSat);
                c=clamp(c,0.,1.);
            }else{
                c=enhance(qualitySample(p),p,uStep,uQuality,uSat);
            }
            gl_FragColor=vec4(postGrade(c),1.);
        }
        """;
}
