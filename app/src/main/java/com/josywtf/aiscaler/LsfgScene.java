package com.josywtf.aiscaler;
final class LsfgScene {
    // Preserve hard-cut/distributed-change protection. Require spatial support
    // for the isolated center guard: one moving edge or point is not a cut.
    static final String FRAGMENT="precision highp float;uniform sampler2D a,b;"+
        "float d(vec2 p){vec3 c=abs(texture2D(a,p).rgb-texture2D(b,p).rgb);return max(c.r,max(c.g,c.b));}"+
        "void main(){float sum=0.,changed=0.;for(int y=0;y<8;y++)for(int x=0;x<8;x++){float v=d((vec2(float(x),float(y))+.5)/8.);sum+=v;changed+=step(.24,v);}"+
        "float support=step(.55,d(vec2(.5,.5)))+step(.55,d(vec2(.485,.5)))+step(.55,d(vec2(.515,.5)))+step(.55,d(vec2(.5,.485)))+step(.55,d(vec2(.5,.515)));"+
        "if(!((sum>14.&&changed>30.)||(support>=3.&&sum<4.)))discard;gl_FragColor=vec4(1.);}";
}
