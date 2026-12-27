package com.josywtf.aiscaler;

/** Single-pass, source-resolution adaptive detail enhancement. */
final class AIQuality {
    private AIQuality(){}
    static final int MIN=1,MAX=5,OFF=0;
    // The old switch wins only while migrating preferences from previous versions.
    static int selectedLevel(int stored,Boolean legacyEnabled){
        if(Boolean.FALSE.equals(legacyEnabled))return OFF;
        return Math.max(Boolean.TRUE.equals(legacyEnabled)?MIN:OFF,Math.min(MAX,stored));
    }
    static int saturationLevel(int percent){return Math.max(1,Math.min(5,Math.round((percent-100)/5f)));}
    static int saturationPercent(int level){return 100+5*Math.max(1,Math.min(5,level));}
    static float strength(int level){return switch(Math.max(0,Math.min(MAX,level))){case 1->.20f;case 2->.40f;case 3->.78f;case 4->1.10f;case 5->1.50f;default->0f;};}

    static final int ADRENO=0, UNIVERSAL=1;
    static int mode(int value){return value==UNIVERSAL?UNIVERSAL:ADRENO;}
    static float universalStrength(int level){return Math.max(0,Math.min(MAX,level))/5f;}

    private static final String HEADER="""
        #extension GL_OES_EGL_image_external : require
        precision highp float;
        varying vec2 vUV;
        uniform highp samplerExternalOES image;
        uniform mat4 uMatrix,uCrop;
        uniform vec2 uStep;
        uniform float uQuality,uSat;
        vec3 sampleSource(vec2 p){
            vec2 lo=uCrop[3].xy+.5*uStep;
            vec2 hi=uCrop[3].xy+vec2(uCrop[0].x,uCrop[1].y)-.5*uStep;
            vec2 q=clamp(p,lo,max(lo,hi));
            return texture2D(image,uMatrix[0].xy*q.x+uMatrix[1].xy*q.y+uMatrix[3].xy).rgb;
        }
        float luma(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}
        """;
    private static final String ADRENO_DETAIL="""
        vec3 detail(vec3 c,vec2 p){
            vec3 a=sampleSource(p-vec2(uStep.x,0.));
            vec3 b=sampleSource(p+vec2(uStep.x,0.));
            vec3 d=sampleSource(p-vec2(0.,uStep.y));
            vec3 e=sampleSource(p+vec2(0.,uStep.y));
            vec3 lo=min(c,min(min(a,b),min(d,e)));
            vec3 hi=max(c,max(max(a,b),max(d,e)));
            vec3 span=hi-lo;
            float range=max(span.r,max(span.g,span.b));
            float high=luma(c)-.25*(luma(a)+luma(b)+luma(d)+luma(e));
            float gain=uQuality*2.1*smoothstep(.006,.04,range)*(1.-smoothstep(.16,.42,range));
            float delta=clamp(high*gain,-.050,.050);
            return clamp(c+vec3(delta),lo,hi);
        }
        """;
    // Portable five-tap luminance sharpening; preserve bilinear edge coverage.
    private static final String UNIVERSAL_DETAIL="""
        vec3 detail(vec3 c,vec2 p){
            vec3 a=sampleSource(p-vec2(uStep.x,0.));
            vec3 b=sampleSource(p+vec2(uStep.x,0.));
            vec3 d=sampleSource(p-vec2(0.,uStep.y));
            vec3 e=sampleSource(p+vec2(0.,uStep.y));
            vec3 lo=min(c,min(min(a,b),min(d,e)));
            vec3 hi=max(c,max(max(a,b),max(d,e)));
            float lc=luma(c),la=luma(a),lb=luma(b),ld=luma(d),le=luma(e);
            float range=max(lc,max(max(la,lb),max(ld,le)))-min(lc,min(min(la,lb),min(ld,le)));
            float edge=max(abs(la-lb),abs(ld-le));
            float high=lc-.25*(la+lb+ld+le);
            float gain=uQuality*1.65*smoothstep(.004,.035,range)*(1.-smoothstep(.10,.30,edge));
            float delta=clamp(high*gain,-.045,.045);
            return clamp(c+vec3(delta),lo,hi);
        }
        """;
    private static final String FOOTER=PostProcess.GLSL+"""
        void main(){
            vec2 p=(uCrop*vec4(vUV,0.,1.)).xy;
            vec3 c=sampleSource(p);
            if(uQuality>0.)c=detail(c,p);
            if(uSat!=1.)c=mix(vec3(luma(c)),c,uSat);
            gl_FragColor=vec4(postGrade(clamp(c,0.,1.)),1.);
        }
        """;
    static final String OUTPUT=HEADER+ADRENO_DETAIL+FOOTER;
    static final String UNIVERSAL_OUTPUT=HEADER+UNIVERSAL_DETAIL+FOOTER;
    static final String OUTPUT_BYPASS=OUTPUT.replace("if(uQuality>0.)c=detail(c,p);","");
}
