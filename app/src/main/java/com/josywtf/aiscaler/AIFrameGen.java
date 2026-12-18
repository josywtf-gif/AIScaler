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
        "#define FG_COARSE_STATIC .008\n"+
        "#define FG_REFINE_STATIC .006\n"+
        "#define FG_RECIP_LOW .75\n"+
        "#define FG_RECIP_HIGH 3.5\n"+
        "#define FG_AGREE_LOW .035\n"+
        "#define FG_AGREE_HIGH .14\n"+
        "#define FG_CONF_LOW .20\n"+
        "#define FG_CONF_HIGH .62\n"+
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
        "float peakRGB(vec3 c){return max(c.r,max(c.g,c.b));}"+
        // Confidence measures fit and relative improvement, not the product of
        // repeated ambiguity penalties. The reciprocal check is done at synthesis.
        "float fitConfidence(float zero,float err,float mag){float fit=1.-smoothstep(.018,.115,err);"+
        "float gain=smoothstep(.035,.38,(zero-err)/max(zero,.008));"+
        "return mag<.35?fit:fit*mix(.35,1.,gain);}";
    static final String MOTION=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b;uniform vec2 uStep;"+FLOW_COMMON+
        "float e(vec2 p,vec2 d){vec2 z=p+d*uStep;float x=texture2D(a,p).r,y=texture2D(b,z).r;return abs(x-y)*shadowScale(max(x,y))+.18*(1.-inside(z));}"+
        "float cost(vec2 d){vec2 s=uStep*2.;return .32*e(vUV,d)+.17*(e(vUV+vec2(s.x,0.),d)+e(vUV-vec2(s.x,0.),d)+e(vUV+vec2(0.,s.y),d)+e(vUV-vec2(0.,s.y),d));}"+
        "float score(vec2 d){return cost(d)+.00015*length(d);}"+
        "void main(){vec2 best=vec2(0.);float zero=cost(best),v=zero;"+
        "if(zero>FG_COARSE_STATIC){for(int level=0;level<6;level++){float stepSize=level==0?2.:(level==1?16.:(level==2?8.:(level==3?4.:(level==4?2.:1.))));vec2 center=level==1?vec2(0.):best;"+
        "for(int y=-1;y<=1;y++){for(int x=-1;x<=1;x++){vec2 d=clamp(center+vec2(float(x),float(y))*stepSize,vec2(-FG_RANGE),vec2(FG_RANGE));float c=score(d);if(c<v){v=c;best=d;}}}}}"+
        "float residual=cost(best);float good=fitConfidence(zero,residual,length(best));"+
        "gl_FragColor=vec4(packFlow(best,good),1.);}";
    // Full-resolution RGB refinement, no recurrent state or post-filter history.
    static final String REFINE=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b,seed;uniform vec2 uStep,uPixel;"+FLOW_COMMON+
        "float e(vec2 p,vec2 d){vec2 z=p+d*uStep;vec3 x=texture2D(a,p).rgb,y=texture2D(b,z).rgb;vec3 c=abs(x-y);return dot(c,vec3(.25,.5,.25))*shadowScale(max(peakRGB(x),peakRGB(y)))+.18*(1.-inside(z));}"+
        "float cost(vec2 d){vec2 s=uPixel*2.;return .32*e(vUV,d)+.17*(e(vUV+vec2(s.x,0.),d)+e(vUV-vec2(s.x,0.),d)+e(vUV+vec2(0.,s.y),d)+e(vUV-vec2(0.,s.y),d));}"+
        "void main(){vec3 coarse=texture2D(seed,vUV).rgb;vec2 best=decode(coarse);float zero=cost(vec2(0.)),residual=cost(best),v=residual+.00015*length(best);"+
        "if(zero<=v){best=vec2(0.);v=zero;residual=zero;}"+
        "if(residual>FG_REFINE_STATIC){vec2 center=best;for(int y=-1;y<=1;y++){for(int x=-1;x<=1;x++){vec2 d=clamp(center+vec2(float(x),float(y))*.75,vec2(-FG_RANGE),vec2(FG_RANGE));float c=cost(d)+.00015*length(d);if(c<v){best=d;v=c;}}}}"+
        "float err=cost(best);float good=fitConfidence(zero,err,length(best));"+
        "gl_FragColor=vec4(packFlow(best,good),1.);}";
    // Each direction is independently validated at its actual source coordinate.
    // Occlusions use the better visible side; only unreliable local regions blend.
    // No recurrent motion history, no global brightness switch.
    static final String SYNTH=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b,forwardFlow,backwardFlow;uniform vec2 uStep;uniform float uPhase;"+FLOW_COMMON+
        "float diff(vec3 x,vec3 y){return peakRGB(abs(x-y))*shadowScale(max(peakRGB(x),peakRGB(y)));}"+
        "float consistent(vec2 d,vec2 rev){float scale=length(d);return 1.-smoothstep(.65+.09*scale,2.8+.23*scale,length(d+rev));}"+
        "float photo(float err){return 1.-smoothstep(.025,.135,err);}"+
        "float evidence(float zero,float err){return smoothstep(.025,.40,(zero-err)/max(zero,.012));}"+
        "void main(){vec2 z=vUV;float t=clamp(uPhase,0.,1.);"+
        "if(t<=.00001){gl_FragColor=vec4(texture2D(a,z).rgb,0.);return;}if(t>=.99999){gl_FragColor=vec4(texture2D(b,z).rgb,0.);return;}"+
        "vec3 baseA=texture2D(a,z).rgb,baseB=texture2D(b,z).rgb;"+
        "vec2 pa=z-t*decode(texture2D(forwardFlow,z).rgb)*uStep,pb=z-(1.-t)*decode(texture2D(backwardFlow,z).rgb)*uStep;"+
        "vec3 f=texture2D(forwardFlow,pa).rgb,g=texture2D(backwardFlow,pb).rgb;"+
        "pa=z-t*decode(f)*uStep;pb=z-(1.-t)*decode(g)*uStep;"+
        "f=texture2D(forwardFlow,pa).rgb;g=texture2D(backwardFlow,pb).rgb;"+
        "vec2 df=decode(f),dg=decode(g),matchB=pa+df*uStep,matchA=pb+dg*uStep;"+
        "vec3 rev=texture2D(backwardFlow,matchB).rgb,fwd=texture2D(forwardFlow,matchA).rgb;"+
        "vec3 ca=texture2D(a,pa).rgb,cb=texture2D(b,pb).rgb;"+
        "float ea=diff(ca,texture2D(b,matchB).rgb),eb=diff(cb,texture2D(a,matchA).rgb);"+
        "float ga=consistent(df,decode(rev))*inside(pa)*inside(matchB),gb=consistent(dg,decode(fwd))*inside(pb)*inside(matchA);"+
        // A reliable direction is not vetoed by the other direction's low confidence.
        "float confA=min(f.b,min(ga,photo(ea))),confB=min(g.b,min(gb,photo(eb)));"+
        "float zero=diff(baseA,baseB),pairErr=diff(ca,cb);"+
        "float evA=max(evidence(zero,ea),evidence(zero,pairErr)),evB=max(evidence(zero,eb),evidence(zero,pairErr));"+
        "float wa=min(smoothstep(FG_CONF_LOW,FG_CONF_HIGH,confA),evA)*smoothstep(.15,.65,length(df));"+
        "float wb=min(smoothstep(FG_CONF_LOW,FG_CONF_HIGH,confB),evB)*smoothstep(.15,.65,length(dg));"+
        // Shadow safety: dark, inconsistent matches stay close to the unwarped local blend.
        "float peak=max(max(peakRGB(baseA),peakRGB(baseB)),max(peakRGB(ca),peakRGB(cb)));"+
        "float shadow=mix(.25,1.,smoothstep(.035,.22,peak));"+
        "wa*=mix(shadow,1.,min(ga,photo(ea)));wb*=mix(shadow,1.,min(gb,photo(eb)));"+
        // Soft local visibility arbitration, not a hard full-screen A/B switch.
        "float disagree=smoothstep(.035,.18,pairErr);"+
        "float advantage=smoothstep(.04,.34,abs(confA-confB));"+
        "float preferA=smoothstep(-.12,.12,confA-confB+(1.-2.*t)*.08);"+
        "float va=wa*(1.-disagree*advantage*(1.-preferA)),vb=wb*(1.-disagree*advantage*preferA);"+
        "float aWeight=(1.-t)*va,bWeight=t*vb,sum=aWeight+bWeight;"+
        "vec3 base=mix(baseA,baseB,t),warped=(aWeight*ca+bWeight*cb)/max(sum,.00001);"+
        "float weight=max(va,vb);weight*=smoothstep(0.,.025,sum);"+
        "float confidence=max(confA,confB);"+
        // Diagnostic byte: three bits cause, two confidence, three warp weight.
        // 0=both valid,1=forward only,2=backward only,3=weak flow,
        // 4=geometry/bounds,5=photometry,6=no motion evidence,7=low visibility.
        "float reason=7.;if(weight>=.5){reason=wa>=.5&&wb>=.5?0.:(wa>=wb?1.:2.);}"+
        "else if(max(f.b,g.b)<FG_CONF_LOW)reason=3.;else if(max(ga,gb)<.35)reason=4.;"+
        "else if(max(photo(ea),photo(eb))<.35)reason=5.;else if(max(evA,evB)<.35||max(length(df),length(dg))<.35)reason=6.;"+
        "float meta=(reason*32.+floor(clamp(confidence,0.,1.)*3.+.5)*8.+floor(clamp(weight,0.,1.)*7.+.5))/255.;"+
        "gl_FragColor=vec4(mix(base,warped,weight),meta);}";
}
