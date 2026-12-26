package com.josywtf.aiscaler;

// A zero occlusion result proves that every RGB texel in the two original
// ring images matches. Never infer identity from timestamps or downsampled luma.
final class FrameIdentity {
    static final long UNKNOWN=Long.MIN_VALUE;
    static final String FRAGMENT="precision highp float;uniform highp sampler2D a,b;uniform vec2 uStep;"+
        "void main(){vec2 p=gl_FragCoord.xy*uStep;if(all(equal(texture2D(a,p).rgb,texture2D(b,p).rgb)))discard;gl_FragColor=vec4(1.);}";
    // Each fragment checks a 2x2 block with exact texel reads, including odd edges.
    // The query is still exact: zero samples means every RGB texel matches.
    static final String TILED_VERTEX="#version 300 es\nin vec2 aPos;void main(){gl_Position=vec4(aPos,0.,1.);}";
    static final String TILED_FRAGMENT="#version 300 es\nprecision highp float;precision highp int;"+
        "uniform highp sampler2D a,b;out vec4 color;"+
        "void main(){ivec2 base=ivec2(gl_FragCoord.xy)*2,n=textureSize(a,0);"+
        "for(int y=0;y<2;y++)for(int x=0;x<2;x++){ivec2 p=base+ivec2(x,y);"+
        "if(all(lessThan(p,n))){if(any(notEqual(texelFetch(a,p,0).rgb,texelFetch(b,p,0).rgb))){color=vec4(1.);return;}}}discard;}";
    private FrameIdentity(){}
    static int cooldown(int misses){return Math.min(12,3*Math.max(1,Math.min(4,misses)));}
    static boolean same(long[] stamps,long[] equalPrevious,long a,long b){
        if(a==UNKNOWN||b==UNKNOWN)return false;
        long older=Math.min(a,b),newer=Math.max(a,b);
        for(int hops=0;hops<=stamps.length;hops++){
            if(newer==older)return true;
            if(newer<older)return false;
            int i=0;while(i<stamps.length&&stamps[i]!=newer)i++;
            if(i==stamps.length)return false;
            long previous=equalPrevious[i];
            if(previous==UNKNOWN||previous>=newer)return false;
            newer=previous;
        }
        return false;
    }
}
