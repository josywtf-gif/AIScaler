package com.josywtf.aiscaler;

/** Pair-only GPU frame interpolation. Spatial quality remains in AIQuality. */
final class AIFrameGen {
    private AIFrameGen(){}
    static final int RING=5,LUMA_DIVISOR=4,COARSE_BLOCK=24,FINE_BLOCK=8,RATE_WINDOW=24;
    static final long DEFAULT_PERIOD=33_333_333L,RATE_MIN_INTERVAL=5_000_000L,
        RATE_MAX_INTERVAL=150_000_000L,PULSE_TOLERANCE=2_000_000L,
        MIN_DELAY=16_000_000L,MAX_DELAY=55_000_000L,MAX_PAIR=55_000_000L,
        STALE_ORIGINAL=60_000_000L,HISTORY_MIN_GAP=100_000_000L;
    // Reject pairs outside the current cadence rather than changing the display pipeline.
    static final double PAIR_GAP_FACTOR=1.25,MIN_SYNTH_RATIO=1.10;
    static final float MIN_PHASE=.08f,MAX_PHASE=.92f;
    private static final String P=
        "#define FG_RANGE 30.\n"+
        "#define FG_COARSE_STATIC .012\n"+
        "#define FG_REFINE_STATIC .008\n"+
        "#define FG_RECIP_LOW .75\n"+
        "#define FG_RECIP_HIGH 3.5\n"+
        "#define FG_AGREE_LOW .035\n"+
        "#define FG_AGREE_HIGH .14\n"+
        "#define FG_CONF_LOW .18\n"+
        "#define FG_CONF_HIGH .65\n"+
        "#define FG_IMPROVE_LOW .006\n"+
        "#define FG_IMPROVE_HIGH .035\n";
    static final String LUMA=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D image;uniform vec2 uStep;"+
        "float y(vec2 p){return dot(texture2D(image,p).rgb,vec3(.2126,.7152,.0722));}"+
        "void main(){vec2 s=uStep;float l=.25*(y(vUV+vec2(-s.x,-s.y))+y(vUV+vec2(s.x,-s.y))+y(vUV+vec2(-s.x,s.y))+y(vUV+s));gl_FragColor=vec4(l,l,l,1.);}";
    // Every field is anchored in a and points to b. d is in luma texels.
    private static final String FLOW_COMMON=
        "vec2 decode(vec3 m){return (m.rg*255.-128.)*.25;}"+
        "vec3 packFlow(vec2 d,float c){return vec3((d*4.+128.)/255.,clamp(c,0.,1.));}"+
        "float inside(vec2 p){return step(0.,p.x)*step(0.,p.y)*step(p.x,1.)*step(p.y,1.);}"+
        "float shadowScale(float peak){return 1.+clamp((.20-peak)*5.,0.,1.);}"+
        "float peakRGB(vec3 c){return max(c.r,max(c.g,c.b));}";
    static final String MOTION=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b;uniform vec2 uStep;"+FLOW_COMMON+
        "float e(vec2 p,vec2 d){vec2 z=p+d*uStep;float x=texture2D(a,p).r,y=texture2D(b,z).r;return abs(x-y)*shadowScale(max(x,y))+.18*(1.-inside(z));}"+
        "float cost(vec2 d){vec2 s=uStep*2.;return .32*e(vUV,d)+.17*(e(vUV+vec2(s.x,0.),d)+e(vUV-vec2(s.x,0.),d)+e(vUV+vec2(0.,s.y),d)+e(vUV-vec2(0.,s.y),d));}"+
        "float score(vec2 d){return cost(d)+.00045*(abs(d.x)+abs(d.y));}"+
        "void main(){vec2 best=vec2(0.);float zero=cost(best),v=zero;"+
        "if(zero>FG_COARSE_STATIC){for(int level=0;level<5;level++){float stepSize=level==0?16.:(level==1?8.:(level==2?4.:(level==3?2.:1.)));vec2 center=best;"+
        "for(int y=-1;y<=1;y++){for(int x=-1;x<=1;x++){vec2 d=clamp(center+vec2(float(x),float(y))*stepSize,vec2(-FG_RANGE),vec2(FG_RANGE));float c=score(d);if(c<v){v=c;best=d;}}}}}"+
        "float residual=cost(best);float good=1.-smoothstep(.022,.095,residual);"+
        "if(length(best)>.5){float alt=min(min(cost(best+vec2(2.,0.)),cost(best-vec2(2.,0.))),min(cost(best+vec2(0.,2.)),cost(best-vec2(0.,2.))));"+
        "good*=smoothstep(.004,.035,zero-residual)*mix(.12,1.,smoothstep(.004,.035,alt-residual));}"+
        "gl_FragColor=vec4(packFlow(best,good),1.);}";
    // Full-resolution RGB refinement, no recurrent state or post-filter history.
    static final String REFINE=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b,seed;uniform vec2 uStep,uPixel;"+FLOW_COMMON+
        "float e(vec2 p,vec2 d){vec2 z=p+d*uStep;vec3 x=texture2D(a,p).rgb,y=texture2D(b,z).rgb;vec3 c=abs(x-y);return dot(c,vec3(.25,.5,.25))*shadowScale(max(peakRGB(x),peakRGB(y)))+.18*(1.-inside(z));}"+
        "float cost(vec2 d){vec2 s=uPixel*2.;return .32*e(vUV,d)+.17*(e(vUV+vec2(s.x,0.),d)+e(vUV-vec2(s.x,0.),d)+e(vUV+vec2(0.,s.y),d)+e(vUV-vec2(0.,s.y),d));}"+
        "void main(){vec3 coarse=texture2D(seed,vUV).rgb;vec2 best=decode(coarse);float zero=cost(vec2(0.)),residual=cost(best),v=residual+.0004*length(best);"+
        "if(zero<=v){best=vec2(0.);v=zero;residual=zero;}"+
        "if(residual>FG_REFINE_STATIC){vec2 center=best;for(int y=-1;y<=1;y++){for(int x=-1;x<=1;x++){vec2 d=clamp(center+vec2(float(x),float(y))*.75,vec2(-FG_RANGE),vec2(FG_RANGE));float c=cost(d)+.0004*length(d);if(c<v){best=d;v=c;}}}}"+
        "float err=cost(best);float good=1.-smoothstep(.015,.085,err);"+
        "if(length(best)>.5)good*=smoothstep(.004,.035,zero-err)*mix(.10,1.,coarse.b);"+
        "gl_FragColor=vec4(packFlow(best,good),1.);}";
    // Continuous, endpoint-consistent motion synthesis without hard reference selection.
    static final String SYNTH=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b,forwardFlow,backwardFlow;uniform vec2 uStep;uniform float uPhase;"+FLOW_COMMON+
        "float diff(vec3 x,vec3 y){return peakRGB(abs(x-y))*shadowScale(max(peakRGB(x),peakRGB(y)));}"+
        "float matchCost(vec2 pa,vec2 pb,vec3 ca,vec3 cb){vec2 s=uStep*.5;"+
        "return .5*diff(ca,cb)+.125*(diff(texture2D(a,pa+vec2(s.x,0.)).rgb,texture2D(b,pb+vec2(s.x,0.)).rgb)+diff(texture2D(a,pa-vec2(s.x,0.)).rgb,texture2D(b,pb-vec2(s.x,0.)).rgb)+diff(texture2D(a,pa+vec2(0.,s.y)).rgb,texture2D(b,pb+vec2(0.,s.y)).rgb)+diff(texture2D(a,pa-vec2(0.,s.y)).rgb,texture2D(b,pb-vec2(0.,s.y)).rgb));}"+
        "void main(){vec2 z=vUV;float t=clamp(uPhase,0.,1.);"+
        "if(t<=.00001){gl_FragColor=vec4(texture2D(a,z).rgb,1.);return;}if(t>=.99999){gl_FragColor=vec4(texture2D(b,z).rgb,1.);return;}"+
        "vec2 pa=z-t*decode(texture2D(forwardFlow,z).rgb)*uStep,pb=z-(1.-t)*decode(texture2D(backwardFlow,z).rgb)*uStep;"+
        "vec3 f=texture2D(forwardFlow,pa).rgb,g=texture2D(backwardFlow,pb).rgb;"+
        "pa=z-t*decode(f)*uStep;pb=z-(1.-t)*decode(g)*uStep;"+
        "f=texture2D(forwardFlow,pa).rgb;g=texture2D(backwardFlow,pb).rgb;"+
        "vec2 df=decode(f),dg=decode(g);vec2 matchB=pa+df*uStep,matchA=pb+dg*uStep;"+
        "vec3 rev=texture2D(backwardFlow,matchB).rgb,fwd=texture2D(forwardFlow,matchA).rgb;"+
        "float err=max(length(df+decode(rev)),length(dg+decode(fwd)));"+
        "float meeting=max(length((matchB-pb)/uStep),length((matchA-pa)/uStep));"+
        "float reciprocal=(1.-smoothstep(.75,3.,err))*inside(matchA)*inside(matchB);"+
        "float convergence=1.-smoothstep(.75,2.5,meeting);"+
        "vec3 baseA=texture2D(a,z).rgb,baseB=texture2D(b,z).rgb;"+
        "vec3 ca=texture2D(a,pa).rgb,cb=texture2D(b,pb).rgb;"+
        "float r=matchCost(pa,pb,ca,cb),zero=matchCost(z,z,baseA,baseB);"+
        "float agreement=1.-smoothstep(.025,.10,r);"+
        // Avoid compounding correlated geometry and photometric penalties.
        "float geometry=min(reciprocal,convergence);"+
        "float confidence=min(min(min(f.b,g.b),min(rev.b,fwd.b)),min(geometry,agreement))*inside(pa)*inside(pb);"+
        "float weight=min(smoothstep(FG_CONF_LOW,FG_CONF_HIGH,confidence),smoothstep(.002,.025,zero-r));"+
        "weight=min(weight,1.-smoothstep(.025,.12,diff(ca,cb)));"+
        "vec3 base=mix(baseA,baseB,t),warped=mix(ca,cb,t);"+
        // Alpha is private to the synthesis texture: quantized confidence and warp weight.
        // The output shader always emits opaque RGB. Diagnostic sampling does not change color.
        "float meta=(floor(clamp(confidence,0.,1.)*15.+.5)*16.+floor(clamp(weight,0.,1.)*15.+.5))/255.;"+
        "gl_FragColor=vec4(mix(base,warped,weight),meta);}";
}
