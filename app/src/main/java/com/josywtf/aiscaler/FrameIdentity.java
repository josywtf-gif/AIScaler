package com.josywtf.aiscaler;

// A zero occlusion result proves that every RGB texel in the two original
// ring images matches. Never infer identity from timestamps or downsampled luma.
final class FrameIdentity {
    static final long UNKNOWN=Long.MIN_VALUE;
    static final String FRAGMENT="precision highp float;uniform highp sampler2D a,b;uniform vec2 uStep;"+
        "void main(){vec2 p=gl_FragCoord.xy*uStep;if(all(equal(texture2D(a,p).rgb,texture2D(b,p).rgb)))discard;gl_FragColor=vec4(1.);}";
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
