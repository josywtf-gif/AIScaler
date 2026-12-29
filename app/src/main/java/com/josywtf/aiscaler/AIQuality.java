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
    static final int PERCENT_MAX=100, NORMAL=0, FSR1=2;
    static final String MODE_KEY="qualityMode", NORMAL_KEY="qualityNormalPercent", FSR1_KEY="qualityFsr1Percent";
    static int percent(int value){return Math.max(0,Math.min(PERCENT_MAX,value));}
    static int mode(int value){return value==FSR1?FSR1:NORMAL;} // old Mali=1 must not become FSR1
    static String percentKey(int mode){return mode(mode)==FSR1?FSR1_KEY:NORMAL_KEY;}
    private static int integer(java.util.Map<String,?> p,String key,int fallback){Object v=p.get(key);return v instanceof Integer?(Integer)v:fallback;}
    static int selectedMode(java.util.Map<String,?> p){return mode(integer(p,MODE_KEY,NORMAL));}
    static int selectedPercent(java.util.Map<String,?> p,int mode){
        Object stored=p.get(percentKey(mode));
        if(stored instanceof Integer)return percent((Integer)stored);
        if(mode(mode)==FSR1)return 0;
        Object legacy=p.get("qualityEnabled");
        Boolean enabled=legacy instanceof Boolean?(Boolean)legacy:null;
        return 20*selectedLevel(integer(p,"qualityLevel",Boolean.TRUE.equals(enabled)?MIN:OFF),enabled);
    }
    // Standard slider: restore six legacy strength anchors; round stored Normal percentages.
    static int standardLevel(java.util.Map<String,?> p){return Math.round(selectedPercent(p,NORMAL)/20f);}
    static int standardPercent(int level){return 20*Math.max(OFF,Math.min(MAX,level));}
    // Continuous interpolation, preserving legacy strengths at 20/40/60/80/100%.
    static float strength(int value){
        int p=percent(value),start=p/20;
        if(p==100)return 1.50f;
        float a=anchor(start),b=anchor(start+1);
        return a+(b-a)*((p%20)/20f);
    }
    private static float anchor(int level){return switch(level){case 1->.20f;case 2->.40f;case 3->.78f;case 4->1.10f;case 5->1.50f;default->0f;};}
    static float fsrStrength(int value){return percent(value)/100f;}
    static boolean fsrActive(int mode,int value){return mode(mode)==FSR1&&percent(value)>0;}
    static boolean needsEasu(int w,int h,float sw,float sh){return w>=sw-.01f&&h>=sh-.01f&&(w>sw+.01f||h>sh+.01f);}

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
            // Luma is linear: one dot product after the RGB high-pass.
            float high=luma(c-.25*(a+b+d+e));
            float gain=uQuality*2.1*smoothstep(.006,.04,range)*(1.-smoothstep(.16,.42,range));
            float delta=clamp(high*gain,-.050,.050);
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
    static final String OUTPUT_BYPASS=OUTPUT.replace("if(uQuality>0.)c=detail(c,p);","");
}
