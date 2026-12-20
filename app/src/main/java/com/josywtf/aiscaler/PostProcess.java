package com.josywtf.aiscaler;

/** Mild, pointwise color grades; no extra taps, render targets or sharpening. */
final class PostProcess {
    private PostProcess(){}
    static final String KEY="postPreset";
    static final String[] NAMES={"Выкл.","Filmic","Technicolor","Bleach Bypass","Teal & Orange","Monochrome"};
    static final String[] DETAILS={"Исходные цвета","Мягкая тональная кривая","Тёплый кинематографический тон","Приглушённые цвета, мягкий контраст","Прохладные тени, тёплый свет","Чёрно-белое изображение"};
    static int normalize(int v){return v>=0&&v<NAMES.length?v:0;}
    static final String GLSL=
        "uniform float uPost;"+
        "vec3 postGrade(vec3 c){if(uPost<.5)return c;"+
        "c=clamp(c,0.,1.);float y=dot(c,vec3(.2126,.7152,.0722));vec3 g=vec3(y);"+
        "float mid=4.*y*(1.-y);vec3 outColor=c;"+
        "if(uPost<1.5){outColor=c+vec3(.12*(y-.5)*mid);outColor=mix(g,outColor,.96);}"+
        "else if(uPost<2.5){outColor=mix(g,c,.95)+mid*vec3(.025,.007,-.018);}"+
        "else if(uPost<3.5){outColor=mix(g,c,.72)+vec3(.16*(y-.5)*mid);}"+
        "else if(uPost<4.5){outColor=mix(g,c,.93)+mid*mix(vec3(-.018,.012,.023),vec3(.028,.008,-.020),smoothstep(.2,.8,y));}"+
        "else{outColor=g+vec3(.10*(y-.5)*mid);}return clamp(outColor,0.,1.);}";
    static String inject(String source){return source.replace("void main(){",GLSL+"void main(){");}
    static String quality(String source){
        return inject(source).replace("vec4(c,1.)","vec4(postGrade(c),1.)")
            .replace("vec4(enhance(c,c,p,uStep,uQuality,uSat),1.)","vec4(postGrade(enhance(c,c,p,uStep,uQuality,uSat)),1.)");
    }
    static String easu(String source){return inject(source).replace("vec4(clamp(col/max(total,1e-6),lo,hi),1.)","vec4(postGrade(clamp(col/max(total,1e-6),lo,hi)),1.)");}
    static String rcas(String source){return inject(source).replace("vec4(clamp(result,0.,1.),1.)","vec4(postGrade(clamp(result,0.,1.)),1.)")
        .replace("vec4(clamp(mix(vec3(gray),result,uSat),0.,1.),1.)","vec4(postGrade(clamp(mix(vec3(gray),result,uSat),0.,1.)),1.)");}
}
