package com.josywtf.aiscaler;

/**
 * AIScaler frame generation tuning. Edit here, then rebuild the APK.
 * Independent of image quality. Adaptive motion confidence and temporal filtering.
 * Flow range is limited by RGBA8 encoding: keep SEARCH_RADIUS <= 30.
 * Guard grid dimensions and its loss counts must be tuned together.
 */
final class AIFrameGen {
    private AIFrameGen(){}
    // Geometry and timing (nanoseconds).
    static final int LUMA_DIVISOR=4, COARSE_BLOCK=24, FINE_BLOCK=8;
    static final int RATE_WINDOW=24;
    static final long DEFAULT_PERIOD=33_333_333L, RATE_MIN_INTERVAL=5_000_000L,
        RATE_MAX_INTERVAL=150_000_000L, PULSE_TOLERANCE=2_000_000L,
        MIN_DELAY=24_000_000L, MAX_DELAY=85_000_000L, MAX_PAIR=40_000_000L,
        HISTORY_MIN_GAP=100_000_000L, STALE_ORIGINAL=45_000_000L;
    static final double HISTORY_GAP_FACTOR=3.0, DOUBLE_MIN=1.85, DOUBLE_MAX=2.15,
        X2_LIMIT_RATIO=2.25, BYPASS_ENTER=1.025, BYPASS_EXIT=1.09;
    static final int BYPASS_ENTER_SAMPLES=60, BYPASS_EXIT_SAMPLES=12;
    static final float MIN_PHASE=.12f, MAX_PHASE=.88f;
    static final int ORIGINAL_TOLERANCE_DIVISOR=2, SYNTH_MIN_OFFSET_DIVISOR=4;
    static final float TEMPORAL_RATIO_MIN=.75f, TEMPORAL_RATIO_MAX=1.33f;
    // GPU tuning: coarse/fine motion, confidence, occlusions, blackout protection.
    private static final String GPU_PARAMETERS=
        "#define FG_MOTION_PENALTY .00065\n"+
        "#define FG_COARSE_STATIC .018\n"+
        "#define FG_SEARCH_RADIUS 30.\n"+
        "#define FG_SEARCH_EDGE 29.5\n"+
        "#define FG_COARSE_ERR_LOW .035\n"+
        "#define FG_COARSE_ERR_HIGH .115\n"+
        "#define FG_REFINE_STATIC .008\n"+
        "#define FG_REFINE_STOP .009\n"+
        "#define FG_REFINE_PENALTY .00035\n"+
        "#define FG_REFINE_ERR_LOW .025\n"+
        "#define FG_REFINE_ERR_HIGH .12\n"+
        "#define FG_RECIP_LOW 3.0\n"+
        "#define FG_RECIP_HIGH 10.0\n"+
        "#define FG_AGREE_LOW .08\n"+
        "#define FG_AGREE_HIGH .28\n"+
        "#define FG_STATIC_LOW .012\n"+
        "#define FG_STATIC_HIGH .055\n"+
        "#define FG_MOVING_LOW .45\n"+
        "#define FG_MOVING_HIGH .65\n"+
        "#define FG_TRUST_LOW .10\n"+
        "#define FG_TRUST_HIGH .45\n"+
        "#define FG_DARK_LOW .06\n"+
        "#define FG_DARK_HIGH .18\n"+
        "#define FG_GUARD_COLS 12\n"+
        "#define FG_GUARD_ROWS 8\n"+
        "#define FG_GUARD_COLS_F 12.\n"+
        "#define FG_GUARD_ROWS_F 8.\n"+
        "#define FG_GUARD_SOURCE_LOSS 23.\n"+
        "#define FG_GUARD_GENERATED_LOSS 27.\n"+
        "#define FG_GUARD_RANGE_COUNT 30.\n"+
        "#define FG_GUARD_RANGE_MARGIN .12\n"+
        "#define FG_GUARD_RANGE_SOFT .08\n"+
        "#define FG_FALLBACK_PHASE_LOW .2\n"+
        "#define FG_FALLBACK_PHASE_HIGH .8\n"+
        "#define FG_MOTION_GAIN_LOW .008\n"+
        "#define FG_MOTION_GAIN_HIGH .040\n"+
        "#define FG_TEMPORAL_WEIGHT .45\n"+
        "#define FG_TEMPORAL_MATCH_LOW .8\n"+
        "#define FG_TEMPORAL_MATCH_HIGH 3.0\n"+
        "#define FG_TEMPORAL_CONF_LOW .20\n"+
        "#define FG_TEMPORAL_CONF_HIGH .65\n"+
        "#define FG_MOTION_HISTORY .30\n"+
        "#define FG_REFINE_HISTORY 0.\n"+
        "#define FG_AGREE_EDGE_SCALE .70\n"+
        "#define FG_GUARD_SOURCE_SOFT 10.\n"+
        "#define FG_GUARD_GENERATED_SOFT 10.\n";
    // Reproject the last adjacent pair into this anchor; history is only a prior.
    private static final String HISTORY=
        "uniform sampler2D uHistory;uniform float uHistoryWeight,uHistoryScale,uHistorySign;"+
        "vec3 previous(vec2 p,vec2 d,vec2 stepUV){vec2 z=p+uHistorySign*d*stepUV;"+
        "vec3 h=texture2D(uHistory,z).rgb;h.rg=(h.rg*255.-128.)*.25*uHistoryScale;"+
        "h.b*=step(0.,z.x)*step(0.,z.y)*step(z.x,1.)*step(z.y,1.);return h;}"+
        "float historyGate(vec2 d,float good,vec3 h){return uHistoryWeight*(1.-smoothstep(FG_TEMPORAL_MATCH_LOW,FG_TEMPORAL_MATCH_HIGH,length(d-h.rg)))*"+
        "smoothstep(FG_TEMPORAL_CONF_LOW,FG_TEMPORAL_CONF_HIGH,min(good,h.b))*smoothstep(.05,.25,length(d));}";
    static final String LUMA=GPU_PARAMETERS+"precision highp float;varying vec2 vUV;uniform sampler2D image;uniform vec2 uStep;"+
        "float y(vec2 p){return dot(texture2D(image,p).rgb,vec3(.2126,.7152,.0722));}"+
        "void main(){vec2 s=uStep;float l=.25*(y(vUV+vec2(-s.x,-s.y))+y(vUV+vec2(s.x,-s.y))+y(vUV+vec2(-s.x,s.y))+y(vUV+s));gl_FragColor=vec4(l,l,l,1.);}";
    // Backward block matching anchored in the latest frame on quarter-resolution luminance.
    // Coarse vectors at 24px, then refine at 8px with source RGB matching.
    static final String MOTION=GPU_PARAMETERS+"precision highp float;varying vec2 vUV;uniform sampler2D a,b;uniform vec2 uStep;"+HISTORY+
        "float e(vec2 p,vec2 d){return abs(texture2D(a,p-d*uStep).r-texture2D(b,p).r);}"+
        "float cost(vec2 d){vec2 s=uStep*2.;return .2*(e(vUV,d)+e(vUV+vec2(s.x,0.),d)+e(vUV-vec2(s.x,0.),d)+e(vUV+vec2(0.,s.y),d)+e(vUV-vec2(0.,s.y),d));}"+
        "float score(vec2 d){return cost(d)+FG_MOTION_PENALTY*(abs(d.x)+abs(d.y));}"+
        "void main(){vec2 best=vec2(0.);float zero=cost(best),v=zero;"+
        "if(zero>FG_COARSE_STATIC){for(int level=0;level<5;level++){float stepSize=level==0?16.:(level==1?8.:(level==2?4.:(level==3?2.:1.)));vec2 center=best;"+
        "for(int y=-1;y<=1;y++){for(int x=-1;x<=1;x++){vec2 d=clamp(center+vec2(float(x),float(y))*stepSize,vec2(-FG_SEARCH_RADIUS),vec2(FG_SEARCH_RADIUS));float c=score(d);if(c<v){v=c;best=d;}}}}}"+
        "if(zero>FG_COARSE_STATIC){vec2 center=best;for(int k=0;k<4;k++){vec2 off=k==0?vec2(.5,0.):k==1?vec2(-.5,0.):k==2?vec2(0.,.5):vec2(0.,-.5);vec2 d=clamp(center+off,vec2(-FG_SEARCH_RADIUS),vec2(FG_SEARCH_RADIUS));float c=score(d);if(c<v){v=c;best=d;}}}"+
        "float err=cost(best);float good=1.-smoothstep(FG_COARSE_ERR_LOW,FG_COARSE_ERR_HIGH,err);"+
        "if(length(best)>.5){float alt=min(min(cost(best+vec2(3.,0.)),cost(best-vec2(3.,0.))),min(cost(best+vec2(0.,3.)),cost(best-vec2(0.,3.))));"+
        "good*=smoothstep(FG_MOTION_GAIN_LOW,FG_MOTION_GAIN_HIGH,zero-err)*mix(.22,1.,smoothstep(.003,.035,alt-err));}"+
        "if(any(greaterThan(abs(best),vec2(FG_SEARCH_EDGE))))good*=.65;"+
        "if(uHistoryWeight>0.){vec3 h=previous(vUV,best,uStep);float k=FG_MOTION_HISTORY*historyGate(best,good,h);good=mix(good,h.b,k);}"+
        "gl_FragColor=vec4((best*4.+128.)/255.,good,1.);}";
    // Fine matching uses actual source RGB rather than quarter-resolution luma.
    static final String REFINE=GPU_PARAMETERS+"precision highp float;varying vec2 vUV;uniform sampler2D a,b,seed;uniform vec2 uStep,uPixel;"+HISTORY+
        "float err(vec2 p,vec2 d){vec2 z=p-d*uStep;vec3 x=abs(texture2D(a,z).rgb-texture2D(b,p).rgb);"+
        "return min(.30,dot(x,vec3(.25,.5,.25)))+.16*(1.-step(0.,z.x)*step(0.,z.y)*step(z.x,1.)*step(z.y,1.));}"+
        "float cost(vec2 d){vec2 s=uPixel*2.;return .32*err(vUV,d)+.17*(err(vUV+vec2(s.x,0.),d)+err(vUV-vec2(s.x,0.),d)+err(vUV+vec2(0.,s.y),d)+err(vUV-vec2(0.,s.y),d));}"+
        "void main(){vec3 m=texture2D(seed,vUV).rgb;vec2 origin=(m.rg*255.-128.)*.25;vec2 best=origin;float v=cost(best),originCost=v;float zero=cost(vec2(0.));"+
        "float keep=smoothstep(FG_REFINE_STATIC,FG_REFINE_STATIC+.014,zero)*smoothstep(-.010,.016,zero-v);"+
        "best=origin*keep;v=cost(best);"+
        "if(v>min(zero,originCost)+.002){if(zero<=originCost){best=vec2(0.);v=zero;}else{best=origin;v=originCost;}}"+
        "if(v>FG_REFINE_STOP){for(int k=0;k<2;k++){float stepSize=k==0?1.:.25;vec2 center=best;"+
        "for(int y=-1;y<=1;y++){for(int x=-1;x<=1;x++){vec2 d=clamp(center+vec2(float(x),float(y))*stepSize,vec2(-FG_SEARCH_RADIUS),vec2(FG_SEARCH_RADIUS));float c=cost(d)+FG_REFINE_PENALTY*length(d-origin);if(c<v){v=c;best=d;}}}}}"+
        "float residual=cost(best);"+
        "if(FG_REFINE_HISTORY>0.&&uHistoryWeight>0.){vec3 h=previous(vUV,best,uStep);float confidence=1.-smoothstep(FG_REFINE_ERR_LOW,FG_REFINE_ERR_HIGH,residual);"+
        "float k=FG_REFINE_HISTORY*historyGate(best,confidence,h);vec2 candidate=clamp(mix(best,h.rg,k),vec2(-FG_SEARCH_RADIUS),vec2(FG_SEARCH_RADIUS));"+
        "float nextCost=cost(candidate);if(nextCost<=residual+.002){best=candidate;residual=nextCost;}}"+
        "float good=1.-smoothstep(FG_REFINE_ERR_LOW,FG_REFINE_ERR_HIGH,residual);"+
        "if(length(best)>.5){good*=smoothstep(.002,.024,zero-residual)*mix(.65,1.,m.b);}"+
        "gl_FragColor=vec4((best*4.+128.)/255.,good,1.);}";
    // Cheap low-resolution consistency pass. Do not mix opposite vectors at
    // occlusions; lower confidence when neighbors disagree instead.
    static final String CONSISTENCY=GPU_PARAMETERS+"precision highp float;varying vec2 vUV;uniform sampler2D image,uHistory;uniform vec2 uStep,uFlowStep;uniform float uHistoryWeight,uHistoryScale,uHistorySign;"+
        "float compatible(vec3 a,vec3 b){return (1.-smoothstep(1.5,4.5,length((a.rg-b.rg)*63.75)))*b.b;}"+
        "void main(){vec3 c=texture2D(image,vUV).rgb;vec3 l=texture2D(image,vUV-vec2(uStep.x,0.)).rgb,r=texture2D(image,vUV+vec2(uStep.x,0.)).rgb,t=texture2D(image,vUV+vec2(0.,uStep.y)).rgb,b=texture2D(image,vUV-vec2(0.,uStep.y)).rgb;"+
        "float wl=compatible(c,l),wr=compatible(c,r),wt=compatible(c,t),wb=compatible(c,b);float sum=wl+wr+wt+wb;"+
        "vec2 d=(c.rg*4.+l.rg*wl+r.rg*wr+t.rg*wt+b.rg*wb)/(4.+sum);"+
        "float good=c.b*mix(.55,1.,smoothstep(.35,2.1,sum));"+
        "if(uHistoryWeight>0.){vec2 cur=(d*255.-128.)*.25;vec2 p=vUV+uHistorySign*cur*uFlowStep;"+
        "vec3 hist=texture2D(uHistory,p).rgb;vec2 old=(hist.rg*255.-128.)*.25*uHistoryScale;"+
        "float inside=step(0.,p.x)*step(0.,p.y)*step(p.x,1.)*step(p.y,1.);"+
        "float match=1.-smoothstep(FG_TEMPORAL_MATCH_LOW,FG_TEMPORAL_MATCH_HIGH,length(cur-old));"+
        "float conf=smoothstep(FG_TEMPORAL_CONF_LOW,FG_TEMPORAL_CONF_HIGH,min(good,hist.b));"+
        "float moving=smoothstep(.05,.25,length(cur));"+
        "float k=FG_TEMPORAL_WEIGHT*uHistoryWeight*inside*match*conf*moving;"+
        "d=(mix(cur,old,k)*4.+128.)/255.;good=mix(good,hist.b,k);}"+
        "gl_FragColor=vec4(d,good,1.);}";
    // Synthesize at source resolution first, then apply identical spatial
    // reconstruction to originals and generated frames on a stable texel grid.
    // MOTION samples a(p-d) at anchor b(p): forward is A->B at B, backward B->A at A.
    // For rightward translation dF=+d, dB=-d, pa=z-t*d and pb=z+(1-t)*d.
    // The existing plus signs below are correct for these two oppositely signed fields.
    static final String SYNTH=GPU_PARAMETERS+"precision highp float;varying vec2 vUV;uniform sampler2D image,prevImage,uForward,uBackward;uniform vec2 uFlowStep;uniform float uPhase;"+
        "float diff(vec3 a,vec3 b){vec3 d=abs(a-b);return max(d.r,max(d.g,d.b));}"+
        "vec2 mv(vec3 m){return (m.rg*255.-128.)*.25*uFlowStep;}"+
        "float inside(vec2 p){return step(0.,p.x)*step(0.,p.y)*step(p.x,1.)*step(p.y,1.);}"+
        "void main(){vec2 z=vUV;float t=clamp(uPhase,0.,1.);vec3 old=texture2D(prevImage,z).rgb,now=texture2D(image,z).rgb;"+
        "vec3 ma=texture2D(uBackward,z).rgb,mb=texture2D(uForward,z).rgb;"+
        "vec2 pa=z+mv(ma)*t,pb=z+mv(mb)*(1.-t);"+
        "ma=texture2D(uBackward,pa).rgb;mb=texture2D(uForward,pb).rgb;"+
        "pa=z+mv(ma)*t;pb=z+mv(mb)*(1.-t);"+
        "vec3 ca=texture2D(prevImage,pa).rgb,cb=texture2D(image,pb).rgb;"+
        // Compare flows at the final warped coordinates. uBackward is anchored in A,
        // uForward in B (opposite signs); do not sample a second extrapolated point.
        "ma=texture2D(uBackward,pa).rgb;mb=texture2D(uForward,pb).rgb;"+
        "float residual=length((mv(ma)+mv(mb))/uFlowStep);"+
        "float reciprocal=(1.-smoothstep(FG_RECIP_LOW,FG_RECIP_HIGH,residual))*inside(pa)*inside(pb);"+
        "float edge=abs(2.*t-1.);float agreeScale=mix(1.,FG_AGREE_EDGE_SCALE,edge);"+
        "float agree=1.-smoothstep(FG_AGREE_LOW*agreeScale,FG_AGREE_HIGH*agreeScale,diff(ca,cb));"+
        "float wa=ma.b*inside(pa),wb=mb.b*inside(pb);"+
        "float trust=min(wa,wb)*reciprocal*agree;"+
        "float staticMask=1.-smoothstep(FG_STATIC_LOW,FG_STATIC_HIGH,diff(old,now));"+
        "float moving=smoothstep(FG_MOVING_LOW,FG_MOVING_HIGH,max(length(mv(ma)/uFlowStep),length(mv(mb)/uFlowStep)));"+
        "float protect=1.-staticMask*moving*.5;"+
        "vec3 fallback=mix(old,now,smoothstep(FG_FALLBACK_PHASE_LOW,FG_FALLBACK_PHASE_HIGH,t));"+
        "vec3 warped=mix(ca,cb,t);"+
        "float weight=smoothstep(FG_TRUST_LOW,FG_TRUST_HIGH,trust)*protect;"+
        "float base=min(dot(old,vec3(.2126,.7152,.0722)),dot(now,vec3(.2126,.7152,.0722)));"+
        "float warpedL=dot(warped,vec3(.2126,.7152,.0722));"+
        "weight*=1.-smoothstep(FG_DARK_LOW,FG_DARK_HIGH,base-warpedL);"+
        "gl_FragColor=vec4(clamp(mix(fallback,warped,weight),0.,1.),1.);}";
    static final String GUARD=GPU_PARAMETERS+"precision highp float;uniform sampler2D a,b,generated;uniform float uPhase;"+
        "float lumG(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}"+
        "void main(){float lossA=0.,lossB=0.,lossG=0.,rangeLoss=0.;"+
        "for(int y=0;y<FG_GUARD_ROWS;y++){for(int x=0;x<FG_GUARD_COLS;x++){vec2 p=(vec2(float(x),float(y))+.5)/vec2(FG_GUARD_COLS_F,FG_GUARD_ROWS_F);"+
        "float aa=lumG(texture2D(a,p).rgb),bb=lumG(texture2D(b,p).rgb),gg=lumG(texture2D(generated,p).rgb);"+
        "float hi=max(aa,bb),lo=min(aa,bb);"+
        "lossA+=step(.18,bb)*(1.-step(.25*bb,aa));lossB+=step(.18,aa)*(1.-step(.25*aa,bb));"+
        "lossG+=step(.12,lo)*(1.-step(.45*lo,gg));"+
        "float outside=max(lo-gg,gg-hi);rangeLoss+=smoothstep(FG_GUARD_RANGE_MARGIN,FG_GUARD_RANGE_MARGIN+FG_GUARD_RANGE_SOFT,outside);}}"+
        "float badA=smoothstep(FG_GUARD_SOURCE_LOSS,FG_GUARD_SOURCE_LOSS+FG_GUARD_SOURCE_SOFT,lossA)*smoothstep(8.,16.,lossA-2.*lossB);"+
        "float badB=smoothstep(FG_GUARD_SOURCE_LOSS,FG_GUARD_SOURCE_LOSS+FG_GUARD_SOURCE_SOFT,lossB)*smoothstep(8.,16.,lossB-2.*lossA);"+
        "float badG=max(smoothstep(FG_GUARD_GENERATED_LOSS,FG_GUARD_GENERATED_LOSS+FG_GUARD_GENERATED_SOFT,lossG),smoothstep(FG_GUARD_RANGE_COUNT,FG_GUARD_RANGE_COUNT+10.,rangeLoss));"+
        "float phase=smoothstep(.35,.65,clamp(uPhase,0.,1.));float remain=1.-max(badA,badB);"+
        "float useA=badB+remain*badG*(1.-phase),useB=badA+remain*badG*phase;"+
        "vec2 weights=max(vec2(useA,useB),vec2(0.));weights/=max(1.,weights.x+weights.y);"+
        "gl_FragColor=vec4(weights,0.,1.);}";
}
