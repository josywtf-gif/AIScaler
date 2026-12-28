package com.josywtf.aiscaler;

/** Mild, pointwise color grades; no extra taps, render targets or sharpening. */
final class PostProcess {
    private PostProcess(){}
    static final String KEY="postPreset";
    static final String[] NAMES={"Выкл.","Filmic","Technicolor","Bleach Bypass","Teal & Orange","Monochrome"};
    static final String[] DETAILS={"Исходные цвета","Мягкая тональная кривая","Тёплый кинематографический тон","Приглушённые цвета, мягкий контраст","Прохладные тени, тёплый свет","Чёрно-белое изображение"};
    static final int RESHADE=6;
    // Old standalone presets are no longer selectable; migrate them to Off.
    static int normalize(int v){return v==RESHADE?RESHADE:0;}
    static final String GLSL=
        "uniform float uPost;"+
        "vec3 postGrade(vec3 c){if(uPost<.5)return c;"+
        "c=clamp(c,0.,1.);float y=dot(c,vec3(.2126,.7152,.0722));vec3 g=vec3(y);"+
        "float mid=4.*y*(1.-y);vec3 outColor=c;"+
        "if(uPost<1.5){outColor=c+vec3(.12*(y-.5)*mid);outColor=mix(g,outColor,.96);}"+
        "else if(uPost<2.5){outColor=mix(g,c,.95)+mid*vec3(.025,.007,-.018);}"+
        "else if(uPost<3.5){outColor=mix(g,c,.72)+vec3(.16*(y-.5)*mid);}"+
        "else if(uPost<4.5){outColor=mix(g,c,.93)+mid*mix(vec3(-.018,.012,.023),vec3(.028,.008,-.020),smoothstep(.2,.8,y));}"+
        "else if(uPost<5.5){outColor=g+vec3(.10*(y-.5)*mid);}"+
        // Independent, SDR pointwise grade inspired by the Curves, Lift Gamma Gain
        // and Vibrance effects in SweetFX. No depth, neighbor reads or temporal state.
        // Fixed black/white endpoints, smooth contrast and protected color gamut.
        "else{float t=clamp(y+mid*(.20*(y-.40)+.025),0.,1.);"+
        "vec3 chroma=c-g;float mx=max(c.r,max(c.g,c.b)),mn=min(c.r,min(c.g,c.b));"+
        "float span=mx-mn;float blue=smoothstep(.03,.20,c.b-max(c.r,c.g));"+
        "float warm=smoothstep(.025,.18,min(c.r,c.g)-c.b);"+
        "float vibrance=1.+(.16+.075*blue+.035*warm)*(1.-smoothstep(.20,.75,span))*smoothstep(.025,.16,y);"+
        "float scale=min(vibrance,min(t/max(y-mn,1e-5),(1.-t)/max(mx-y,1e-5)));"+
        "outColor=vec3(t)+chroma*scale;}return clamp(outColor,0.,1.);}";
}
