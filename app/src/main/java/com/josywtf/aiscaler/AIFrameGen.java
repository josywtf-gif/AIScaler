package com.josywtf.aiscaler;

/** Pair-only GPU frame interpolation. Spatial quality remains in AIQuality. */
final class AIFrameGen {
    private AIFrameGen(){}
    static final int RING=3,LUMA_DIVISOR=4,COARSE_BLOCK=24,FINE_BLOCK=8,RATE_WINDOW=24;
    static final long DEFAULT_PERIOD=33_333_333L,RATE_MIN_INTERVAL=5_000_000L,
        RATE_MAX_INTERVAL=150_000_000L,PULSE_TOLERANCE=2_000_000L,
        MIN_DELAY=16_000_000L,MAX_DELAY=55_000_000L,MAX_PAIR=60_000_000L,
        STALE_ORIGINAL=60_000_000L,HISTORY_MIN_GAP=100_000_000L;
    // Reject pairs outside the current cadence rather than changing the display pipeline.
    static final double PAIR_GAP_FACTOR=1.65,MIN_SYNTH_RATIO=1.10;
    static final float MIN_PHASE=.08f,MAX_PHASE=.92f;
    private static final String P=
        "#define FG_RANGE 30.\n"+
        "#define FG_COARSE_STATIC .012\n"+
        "#define FG_REFINE_STATIC .008\n"+
        "#define FG_RECIP_LOW .75\n"+
        "#define FG_RECIP_HIGH 3.5\n"+
        "#define FG_AGREE_LOW .035\n"+
        "#define FG_AGREE_HIGH .14\n"+
        "#define FG_CONF_LOW .10\n"+
        "#define FG_CONF_HIGH .60\n";
    static final String LUMA=P+"precision highp float;varying vec2 vUV;uniform sampler2D image;uniform vec2 uStep;"+
        "float y(vec2 p){return dot(texture2D(image,p).rgb,vec3(.2126,.7152,.0722));}"+
        "void main(){vec2 s=uStep;float l=.25*(y(vUV+vec2(-s.x,-s.y))+y(vUV+vec2(s.x,-s.y))+y(vUV+vec2(-s.x,s.y))+y(vUV+s));gl_FragColor=vec4(l,l,l,1.);}";
    // Every field is anchored in a and points to b. d is in luma texels.
    private static final String FLOW_COMMON=
        "vec2 decode(vec3 m){return (m.rg*255.-128.)*.25;}"+
        "vec3 packFlow(vec2 d,float c){return vec3((d*4.+128.)/255.,clamp(c,0.,1.));}"+
        "float inside(vec2 p){return step(0.,p.x)*step(0.,p.y)*step(p.x,1.)*step(p.y,1.);}";
    static final String MOTION=P+"precision highp float;varying vec2 vUV;uniform sampler2D a,b;uniform vec2 uStep;"+FLOW_COMMON+
        "float e(vec2 p,vec2 d){vec2 z=p+d*uStep;return abs(texture2D(a,p).r-texture2D(b,z).r)+.18*(1.-inside(z));}"+
        "float cost(vec2 d){vec2 s=uStep*2.;return .32*e(vUV,d)+.17*(e(vUV+vec2(s.x,0.),d)+e(vUV-vec2(s.x,0.),d)+e(vUV+vec2(0.,s.y),d)+e(vUV-vec2(0.,s.y),d));}"+
        "float score(vec2 d){return cost(d)+.00045*(abs(d.x)+abs(d.y));}"+
        "void main(){vec2 best=vec2(0.);float zero=cost(best),v=zero;"+
        "if(zero>FG_COARSE_STATIC){for(int level=0;level<5;level++){float stepSize=level==0?16.:(level==1?8.:(level==2?4.:(level==3?2.:1.)));vec2 center=best;"+
        "for(int y=-1;y<=1;y++){for(int x=-1;x<=1;x++){vec2 d=clamp(center+vec2(float(x),float(y))*stepSize,vec2(-FG_RANGE),vec2(FG_RANGE));float c=score(d);if(c<v){v=c;best=d;}}}}}"+
        "float residual=cost(best);float good=1.-smoothstep(.028,.12,residual);"+
        "if(length(best)>.5){float alt=min(min(cost(best+vec2(2.,0.)),cost(best-vec2(2.,0.))),min(cost(best+vec2(0.,2.)),cost(best-vec2(0.,2.))));"+
        "good*=smoothstep(.004,.035,zero-residual)*mix(.35,1.,smoothstep(.002,.025,alt-residual));}"+
        "gl_FragColor=vec4(packFlow(best,good),1.);}";
    // Full-resolution RGB refinement, no recurrent state or post-filter history.
    static final String REFINE=P+"precision highp float;varying vec2 vUV;uniform sampler2D a,b,seed;uniform vec2 uStep,uPixel;"+FLOW_COMMON+
        "float e(vec2 p,vec2 d){vec2 z=p+d*uStep;vec3 c=abs(texture2D(a,p).rgb-texture2D(b,z).rgb);return dot(c,vec3(.25,.5,.25))+.18*(1.-inside(z));}"+
        "float cost(vec2 d){vec2 s=uPixel*2.;return .32*e(vUV,d)+.17*(e(vUV+vec2(s.x,0.),d)+e(vUV-vec2(s.x,0.),d)+e(vUV+vec2(0.,s.y),d)+e(vUV-vec2(0.,s.y),d));}"+
        "void main(){vec3 coarse=texture2D(seed,vUV).rgb;vec2 best=decode(coarse);float zero=cost(vec2(0.)),v=cost(best);"+
        "if(zero<=v){best=vec2(0.);v=zero;}"+
        "if(v>FG_REFINE_STATIC){vec2 center=best;for(int y=-1;y<=1;y++){for(int x=-1;x<=1;x++){vec2 d=clamp(center+vec2(float(x),float(y))*.75,vec2(-FG_RANGE),vec2(FG_RANGE));float c=cost(d)+.0004*length(d);if(c<v){best=d;v=c;}}}}"+
        "float err=cost(best);float good=1.-smoothstep(.018,.105,err);"+
        "if(length(best)>.5)good*=smoothstep(.002,.025,zero-err)*mix(.55,1.,coarse.b);"+
        "gl_FragColor=vec4(packFlow(best,good),1.);}";
    // Recover unchanged pixels from the real original, not from a lower-resolution neural reconstruction.
    static final String NPU_STATIC_GUARD="precision highp float;varying vec2 vUV;uniform sampler2D a,b,mid;uniform vec4 uModel;uniform vec2 uStep;"+
        "float delta(vec2 p){vec3 d=abs(texture2D(a,p).rgb-texture2D(b,p).rgb);return max(d.r,max(d.g,d.b));}"+
        "void main(){vec2 p=vUV;vec3 original=texture2D(a,p).rgb;vec3 predicted=texture2D(mid,p*uModel.xy+uModel.zw).rgb;"+
        "float motion=max(delta(p),max(delta(p+uStep*2.),delta(p-uStep*2.)));"+
        "float preserve=1.-smoothstep(.006,.022,motion);gl_FragColor=vec4(mix(predicted,original,preserve),1.);}";
    // Local occlusion rejection. Never blend an entire frame or accumulate history.
    static final String SYNTH=P+"precision highp float;varying vec2 vUV;uniform sampler2D a,b,forwardFlow,backwardFlow;uniform vec2 uStep;uniform float uPhase;"+FLOW_COMMON+
        "float diff(vec3 x,vec3 y){vec3 d=abs(x-y);return max(d.r,max(d.g,d.b));}"+
        "void main(){vec2 z=vUV;float t=clamp(uPhase,0.,1.);vec3 old=texture2D(a,z).rgb,now=texture2D(b,z).rgb;"+
        "vec3 base=t<=.55?old:now;float localDelta=diff(old,now);"+
        "vec2 pa=z-t*decode(texture2D(forwardFlow,z).rgb)*uStep,pb=z-(1.-t)*decode(texture2D(backwardFlow,z).rgb)*uStep;"+
        "vec3 f=texture2D(forwardFlow,pa).rgb,g=texture2D(backwardFlow,pb).rgb;"+
        "pa=z-t*decode(f)*uStep;pb=z-(1.-t)*decode(g)*uStep;"+
        "f=texture2D(forwardFlow,pa).rgb;g=texture2D(backwardFlow,pb).rgb;"+
        "vec3 ca=texture2D(a,pa).rgb,cb=texture2D(b,pb).rgb;"+
        "vec2 df=decode(f),dg=decode(g);vec2 matchB=pa+df*uStep,matchA=pb+dg*uStep;"+
        "vec3 rev=texture2D(backwardFlow,matchB).rgb,fwd=texture2D(forwardFlow,matchA).rgb;"+
        "float err=max(length(df+decode(rev)),length(dg+decode(fwd)));"+
        // Reciprocal vectors alone do not prove both samples describe the same moving surface.
        "float meeting=max(length((matchB-pb)/uStep),length((matchA-pa)/uStep));"+
        "float convergence=1.-smoothstep(.75,2.,meeting);"+
        "float reciprocal=(1.-smoothstep(FG_RECIP_LOW,FG_RECIP_HIGH,err))*inside(matchA)*inside(matchB);"+
        "float agreement=1.-smoothstep(FG_AGREE_LOW,FG_AGREE_HIGH,diff(ca,cb));"+
        "float confidence=min(min(f.b,g.b),min(rev.b,fwd.b))*reciprocal*agreement*convergence*inside(pa)*inside(pb);"+
        "float w=smoothstep(FG_CONF_LOW,FG_CONF_HIGH,confidence);"+
        // Do not turn small endpoint changes into an alternating hard per-pixel decision.
        "w*=smoothstep(.004,.035,max(localDelta,max(diff(base,ca),diff(base,cb))));"+
        // A single warped anchor preserves detail. The other image validates motion,
        // it must not be averaged into a second differently positioned texture.
        "vec3 fallback=base;"+
        "vec3 warped=t<=.55?ca:cb;"+
        "gl_FragColor=vec4(clamp(mix(fallback,warped,w),0.,1.),1.);}";
}
