package com.josywtf.aiscaler;

/** Pair-only GPU frame interpolation. Spatial quality remains in AIQuality. */
final class AIFrameGen {
    private AIFrameGen(){}
    static final int RING=5,LUMA_DIVISOR=4,COARSE_BLOCK=24,FINE_BLOCK=8,RATE_WINDOW=12;
    static final long DEFAULT_PERIOD=33_333_333L,RATE_MIN_INTERVAL=5_000_000L,
        RATE_MAX_INTERVAL=150_000_000L,PULSE_TOLERANCE=2_000_000L,
        MIN_DELAY=16_000_000L,MAX_DELAY=55_000_000L,MAX_PAIR=55_000_000L,
        STALE_ORIGINAL=60_000_000L,HISTORY_MIN_GAP=100_000_000L;
    // Reject pairs outside the current cadence rather than changing the display pipeline.
    static final double PAIR_GAP_FACTOR=1.25,MIN_SYNTH_RATIO=1.00125;
    static final float MIN_PHASE=.08f,MAX_PHASE=.92f;
    // Diagnostic midpoint: no motion fields or warped samples.
    static final String SIMPLE_SYNTH="precision highp float;varying vec2 vUV;uniform highp sampler2D a,b;uniform float uPhase;void main(){gl_FragColor=vec4(mix(texture2D(a,vUV).rgb,texture2D(b,vUV).rgb,clamp(uPhase,0.,1.)),128./255.);}";
    private static final String P=
        "#define FG_RANGE 30.\n"+
        "#define FG_COARSE_STATIC .006\n"+
        "#define FG_REFINE_STATIC .004\n"+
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
        // A large relative gain can still leave a visible RGB mismatch.
        "float gain=smoothstep(.035,.50,(zero-err)/max(zero,.008));"+
        "return mag<.35?fit:fit*gain*(1.-smoothstep(.012,.085,err));}";
    // All levels encode displacement in the same normalized flow units.
    // 1/16 luma -> 1/4 luma -> full RGB; no CPU readback or temporal history.
    static final String PYRAMID=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D image;uniform vec2 uStep;"+
        "void main(){float v=0.;for(int j=0;j<4;j++)for(int i=0;i<4;i++){vec2 d=vec2(float(i)-1.5,float(j)-1.5);v+=texture2D(image,vUV+d*uStep).r;}v*=.0625;gl_FragColor=vec4(v,v,v,1.);}";
    // Exactly aligned 4x4 box: four bilinear samples cover the same 16 texels.
    // Use only when both luma dimensions are divisible by four; keep the general kernel otherwise.
    static final String PYRAMID_FAST=P+"precision highp float;varying vec2 vUV;uniform sampler2D image;uniform vec2 uStep;"+
        "void main(){vec2 s=uStep;float v=.25*(texture2D(image,vUV-s).r+texture2D(image,vUV+s).r+texture2D(image,vUV+vec2(-s.x,s.y)).r+texture2D(image,vUV+vec2(s.x,-s.y)).r);gl_FragColor=vec4(v,v,v,1.);}";
    // A single robust camera candidate. A local block must independently
    // improve its own matching cost before adopting it.
    static final String CAMERA=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b;uniform vec2 uStep;"+FLOW_COMMON+
        "float cost(vec2 d){float total=0.;for(int j=0;j<5;j++)for(int i=0;i<5;i++){vec2 p=(vec2(float(i),float(j))+1.)/6.;vec2 q=p+d*uStep;float e=abs(texture2D(a,p).r-texture2D(b,q).r);total+=min(e,.12)+.12*(1.-inside(q));}return total/25.;}"+
        "void main(){vec2 best=vec2(0.);float zero=cost(best),v=zero;for(int level=0;level<5;level++){float k=level==0?16.:(level==1?8.:(level==2?4.:(level==3?2.:1.)));vec2 c=best;for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++){vec2 d=clamp(c+vec2(float(i),float(j))*k,vec2(-FG_RANGE),vec2(FG_RANGE));float e=cost(d)+.0001*length(d);if(e<v){best=d;v=e;}}}gl_FragColor=vec4(packFlow(best,fitConfidence(zero,cost(best),length(best))),1.);}";
    // One score per translation, never per screen block. The extra column
    // is the unshifted reference. Search 8px steps on luma, then 1px on RGB.
    static final String GLOBAL_COST="""
        precision highp float;
        uniform highp sampler2D a,b,camera;
        uniform vec2 uPixel;
        uniform float uRadius;
        """+FLOW_COMMON+"""
        void main(){
            vec2 cell=floor(gl_FragCoord.xy);
            bool coarse=uRadius>4.;
            vec2 seed=coarse?vec2(0.):floor(texture2D(camera,vec2(.5)).rg*255.+.5)-128.;
            vec2 d=seed+(cell-uRadius)*(coarse?8.:1.);
            if(cell.x>2.*uRadius)d=vec2(0.);
            d=clamp(d,vec2(-127.),vec2(127.));
            vec2 score=vec2(0.);
            for(int j=0;j<6;j++)for(int i=0;i<8;i++){
                vec2 p=(vec2(float(i),float(j))+vec2(1.+.29*mod(float(j),2.),1.))/vec2(9.,7.);
                p=(floor(p/uPixel)+.5)*uPixel;
                vec2 q=p+d*uPixel;
                float e=peakRGB(abs(texture2D(a,p).rgb-texture2D(b,q).rgb));
                score+=vec2(min(e*6.,1.)+1.-inside(q),smoothstep(.06,.18,e));
            }
            gl_FragColor=vec4((d+128.)/255.,score/48.);
        }
        """;
    // Cache one vector, confidence and a cut flag for each source pair.
    static final String GLOBAL_PICK="""
        precision highp float;
        uniform highp sampler2D scores;
        uniform float uRadius;
        void main(){
            vec2 size=2.*uRadius+vec2(2.,1.);
            vec4 ref=texture2D(scores,(size-.5)/size),best=ref;
            float cost=ref.b;
            for(int j=0;j<17;j++){
                if(float(j)>=size.y)break;
                for(int i=0;i<17;i++){
                    if(float(i)>=size.y)break;
                    vec4 s=texture2D(scores,(vec2(float(i),float(j))+.5)/size);
                    float v=s.b+.00035*length(s.rg*255.-128.);
                    if(v<cost){best=s;cost=v;}
                }
            }
            float gain=(ref.b-cost)/max(ref.b,.035);
            float trust=smoothstep(.12,.52,gain)*(1.-smoothstep(.16,.50,best.b));
            // A fast pan outside the search range may produce a spurious
            // match on a repeated pattern. Only project a strong consensus.
            trust=smoothstep(.67,.93,trust);
            float cut=step(.66,min(best.a,ref.a))*step(.65,cost);
            gl_FragColor=vec4(best.rg,trust,cut);
        }
        """;
    static final String GLOBAL_SYNTH="""
        precision highp float;
        varying vec2 vUV;
        uniform highp sampler2D a,b,camera;
        uniform vec2 uPixel;
        uniform float uPhase;
        """+FLOW_COMMON+"""
        void main(){
            float t=clamp(uPhase,0.,1.);
            vec4 m=texture2D(camera,vec2(.5));
            vec3 x=texture2D(a,vUV).rgb,y=texture2D(b,vUV).rgb;
            if(m.a>.5){gl_FragColor=vec4(t<.5?x:y,128./255.);return;}
            vec2 d=floor(m.rg*255.+.5)-128.;
            vec2 p=vUV-t*d*uPixel,q=vUV+(1.-t)*d*uPixel;
            vec3 u=texture2D(a,p).rgb,v=texture2D(b,q).rgb;
            float change=peakRGB(abs(x-y)),error=peakRGB(abs(u-v));
            // Preserve fixed HUD pixels. Fade to unshifted RGB where the two
            // projected samples disagree, including occlusions and screen edges.
            float weight=m.b*inside(p)*inside(q)*smoothstep(.004,.045,change);
            weight*=1.-smoothstep(.025,.135,error);
            float blend=mix(t,smoothstep(.10,.90,t),smoothstep(.06,.32,change));
            vec3 rgb=mix(mix(x,y,blend),mix(u,v,t),weight);
            float reason=weight>=.5?0.:(m.b<.5?3.:(inside(p)*inside(q)<.5?4.:(error>.025?5.:6.)));
            float meta=32.*reason+8.*floor(3.*m.b+.5)+floor(7.*weight+.5);
            gl_FragColor=vec4(rgb,meta/255.);
        }
        """;
    private static final String LUMA_MATCH=
        "float e(vec2 p,vec2 d){vec2 z=p+d*uStep;float x=texture2D(a,p).r,y=texture2D(b,z).r;return abs(x-y)*shadowScale(max(x,y))+.18*(1.-inside(z));}"+
        "float cost(vec2 d){vec2 s=uPatch;return .28*e(vUV,d)+.12*(e(vUV+vec2(s.x,0.),d)+e(vUV-vec2(s.x,0.),d)+e(vUV+vec2(0.,s.y),d)+e(vUV-vec2(0.,s.y),d))+.06*(e(vUV+s,d)+e(vUV-s,d)+e(vUV+vec2(s.x,-s.y),d)+e(vUV+vec2(-s.x,s.y),d));}"+
        "float score(vec2 d){return cost(d)+.00012*length(d);}"+
        "void candidate(vec2 d,inout vec2 best,inout float v){d=clamp(d,vec2(-FG_RANGE),vec2(FG_RANGE));float c=score(d);if(c<v){v=c;best=d;}}";
    static final String MOTION=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b,camera;uniform vec2 uStep,uPatch;"+FLOW_COMMON+LUMA_MATCH+
        "void main(){vec2 best=vec2(0.);float zero=cost(best),v=zero;"+
        "candidate(decode(texture2D(camera,vec2(.5)).rgb),best,v);"+
        "if(zero>FG_COARSE_STATIC){for(int level=0;level<4;level++){if(v<.004&&v<zero*.20)break;float k=level==0?16.:(level==1?8.:(level==2?4.:2.));vec2 c=best;for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++)candidate(c+vec2(float(i),float(j))*k,best,v);"+
        "if(level==0){for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++)candidate(vec2(float(i),float(j))*8.,best,v);}}}"+
        "gl_FragColor=vec4(packFlow(best,fitConfidence(zero,max(0.,v-.00012*length(best)),length(best))),1.);}";
    // Check the camera and local coarse seed. REFINE still tests adjacent blocks.
    // Maximum luma fetches per block: 20*18 + 3 + 80*3 = 603 versus 34*18 = 612.
    static final String MID=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b,seed,camera;uniform vec2 uStep,uPatch;"+FLOW_COMMON+LUMA_MATCH+
        "void main(){vec2 best=vec2(0.);float zero=cost(best),v=zero;"+
        "candidate(decode(texture2D(camera,vec2(.5)).rgb),best,v);"+
        "candidate(decode(texture2D(seed,vUV).rgb),best,v);"+
        // Reuse the saved trials for lateral pans. Three luma taps shortlist
        // a displacement, then the original nine-tap cost must confirm it.
        "if(zero>FG_REFINE_STATIC){for(int level=0;level<3;level++){if(v<.003&&v<zero*.18)break;float k=level==0?2.:(level==1?1.:.5);vec2 c=level==0?vec2(0.):best;for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++)if((i!=0||j!=0)&&(level==0||i==0||j==0))candidate(c+vec2(float(i),float(j))*k,best,v);}"+
        "if(v>=.003||v>=zero*.18){vec2 pan=best;float p=v;"+
        "vec2 px=vUV+vec2(uPatch.x,0.),py=vUV+vec2(0.,uPatch.y);vec3 ref=vec3(texture2D(a,vUV).r,texture2D(a,px).r,texture2D(a,py).r);"+
        "for(int j=1;j<=40;j++){if(p<.001&&p<v)break;for(int i=0;i<2;i++){vec2 d=vec2(float(j)*(i==0?.25:-.25),0.);vec2 off=d*uStep;"+
        "vec3 test=vec3(texture2D(b,vUV+off).r,texture2D(b,px+off).r,texture2D(b,py+off).r);"+
        "float err=dot(abs(ref-test),vec3(1./3.))+.00012*abs(d.x);if(err<p){pan=d;p=err;}}}"+
        "if(p<v){float full=score(pan);if(full<v*.95){best=pan;v=full;}}}}"+
        "gl_FragColor=vec4(packFlow(best,fitConfidence(zero,max(0.,v-.00012*length(best)),length(best))),1.);}";
    // Full RGB subpixel refinement. Neighbour vectors compete by local error;
    // a camera or foreground vector cannot spill into a block by averaging.
    static final String REFINE=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b,seed;uniform vec2 uStep,uPixel,uSeedStep;"+FLOW_COMMON+
        "float e(vec2 p,vec2 d){vec2 z=p+d*uStep;vec3 x=texture2D(a,p).rgb,y=texture2D(b,z).rgb;vec3 c=abs(x-y);return dot(c,vec3(.25,.5,.25))*shadowScale(max(peakRGB(x),peakRGB(y)))+.18*(1.-inside(z));}"+
        "float cost(vec2 d){vec2 s=uPixel*3.;return .32*e(vUV,d)+.17*(e(vUV+vec2(s.x,0.),d)+e(vUV-vec2(s.x,0.),d)+e(vUV+vec2(0.,s.y),d)+e(vUV-vec2(0.,s.y),d));}"+
        "void candidate(vec2 d,inout vec2 best,inout float v){d=clamp(d,vec2(-FG_RANGE),vec2(FG_RANGE));float c=cost(d)+.00012*length(d);if(c<v){best=d;v=c;}}"+
        "void main(){vec2 best=vec2(0.);float zero=cost(best),v=zero;vec2 seedD=decode(texture2D(seed,vUV).rgb);"+
        "if(zero<.002&&length(seedD)<.35){gl_FragColor=vec4(packFlow(best,fitConfidence(zero,zero,0.)),1.);return;}candidate(seedD,best,v);"+
        "if(v>FG_REFINE_STATIC){candidate(decode(texture2D(seed,vUV+vec2(uSeedStep.x,0.)).rgb),best,v);candidate(decode(texture2D(seed,vUV-vec2(uSeedStep.x,0.)).rgb),best,v);candidate(decode(texture2D(seed,vUV+vec2(0.,uSeedStep.y)).rgb),best,v);candidate(decode(texture2D(seed,vUV-vec2(0.,uSeedStep.y)).rgb),best,v);"+
        "for(int level=0;level<2;level++){if(v<.003&&v<zero*.18)break;float k=level==0?.5:.25;vec2 c=best;candidate(c+vec2(k,0.),best,v);candidate(c-vec2(k,0.),best,v);candidate(c+vec2(0.,k),best,v);candidate(c-vec2(0.,k),best,v);}}"+
        "gl_FragColor=vec4(packFlow(best,fitConfidence(zero,max(0.,v-.00012*length(best)),length(best))),1.);}";
    // Each direction is independently validated at its actual source coordinate.
    // Occlusions use the better visible side; only unreliable local regions blend.
    // No recurrent motion history, no global brightness switch.
    static final String SYNTH=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b,forwardFlow,backwardFlow;uniform vec2 uStep,uFieldSize;uniform float uPhase;"+FLOW_COMMON+
        // Bilinear flow is useful within a coherent surface but invalid across
        // motion discontinuities. Compare against the actual nearest vector.
        "vec3 field(sampler2D tex,vec2 p){vec2 n=max(uFieldSize,vec2(1.));vec2 q=(floor(clamp(p,vec2(0.),vec2(.999999))*n)+.5)/n;vec3 a=texture2D(tex,q).rgb,b=texture2D(tex,p).rgb;float same=1.-smoothstep(.45,1.5,length(decode(a)-decode(b)));vec3 v=mix(a,b,same);v.b*=mix(1.,.20+.80*same,smoothstep(3.,9.,length(decode(a))));return v;}"+
        "float diff(vec3 x,vec3 y){return peakRGB(abs(x-y))*shadowScale(max(peakRGB(x),peakRGB(y)));}"+
        "float consistent(vec2 d,vec2 rev){float scale=length(d);return 1.-smoothstep(.65+.09*scale,2.8+.23*scale,length(d+rev));}"+
        "float photo(float err){return 1.-smoothstep(.025,.135,err);}"+
        "float evidence(float zero,float err){return smoothstep(.025,.40,(zero-err)/max(zero,.012));}"+
        // Evaluate improvement at the actual source anchor, not solely at the output pixel.
        // Low contrast matches still need positive evidence, reciprocal geometry and photometry.
        "float anchorEvidence(float zero,float err,float geom,float fit){return max(evidence(zero,err),smoothstep(.003,.018,zero-err)*smoothstep(.65,.95,geom)*smoothstep(.65,.95,fit));}"+
        "void main(){vec2 z=vUV;float t=clamp(uPhase,0.,1.);"+
        "if(t<=.00001){gl_FragColor=vec4(texture2D(a,z).rgb,0.);return;}if(t>=.99999){gl_FragColor=vec4(texture2D(b,z).rgb,0.);return;}"+
        "vec3 baseA=texture2D(a,z).rgb,baseB=texture2D(b,z).rgb;"+
        "vec2 pa=z-t*decode(field(forwardFlow,z))*uStep,pb=z-(1.-t)*decode(field(backwardFlow,z))*uStep;"+
        "vec3 f=field(forwardFlow,pa),g=field(backwardFlow,pb);"+
        "pa=z-t*decode(f)*uStep;pb=z-(1.-t)*decode(g)*uStep;"+
        "f=field(forwardFlow,pa);g=field(backwardFlow,pb);"+
        "vec2 df=decode(f),dg=decode(g);pa=z-t*df*uStep;pb=z-(1.-t)*dg*uStep;vec2 matchB=pa+df*uStep,matchA=pb+dg*uStep;"+
        "vec3 rev=field(backwardFlow,matchB),fwd=field(forwardFlow,matchA);"+
        "vec3 ca=texture2D(a,pa).rgb,cb=texture2D(b,pb).rgb;"+
        "float ea=diff(ca,texture2D(b,matchB).rgb),eb=diff(cb,texture2D(a,matchA).rgb);"+
        "float ga=consistent(df,decode(rev))*inside(pa)*inside(matchB),gb=consistent(dg,decode(fwd))*inside(pb)*inside(matchA);"+
        // A reliable direction is not vetoed by the other direction's low confidence.
        "float confA=min(f.b,min(ga,photo(ea))),confB=min(g.b,min(gb,photo(eb)));"+
        // Search-limit vectors are clipped hypotheses, not reliable motion.
        "float limitA=1.-smoothstep(24.,29.,max(abs(df.x),abs(df.y))),limitB=1.-smoothstep(24.,29.,max(abs(dg.x),abs(dg.y)));confA*=limitA;confB*=limitB;"+
        "float zero=diff(baseA,baseB),pairErr=diff(ca,cb);"+
        "float zeroA=diff(ca,texture2D(b,pa).rgb),zeroB=diff(cb,texture2D(a,pb).rgb);"+
        "float evA=max(anchorEvidence(zeroA,ea,ga,photo(ea)),evidence(zero,ea)),evB=max(anchorEvidence(zeroB,eb,gb,photo(eb)),evidence(zero,eb));"+
        // Agreement between warped samples is evidence only when both geometries and fits support it.
        "float paired=evidence(zero,pairErr)*min(min(ga,gb),min(photo(ea),photo(eb)));evA=max(evA,paired);evB=max(evB,paired);"+
        // Flow is measured in quarter-resolution luma texels. A valid 1-2
        // source-pixel motion must not be suppressed as though it were noise.
        // Keep reciprocal geometry, photometry and positive evidence gates.
        "float moveA=smoothstep(.10,.35,length(df)),moveB=smoothstep(.10,.35,length(dg));"+
        "float wa=min(smoothstep(FG_CONF_LOW,FG_CONF_HIGH,confA),evA)*moveA;"+
        "float wb=min(smoothstep(FG_CONF_LOW,FG_CONF_HIGH,confB),evB)*moveB;"+
        // Shadow safety: dark, inconsistent matches stay close to the unwarped local blend.
        "float peak=max(max(peakRGB(baseA),peakRGB(baseB)),max(peakRGB(ca),peakRGB(cb)));"+
        "float shadow=mix(.25,1.,smoothstep(.035,.22,peak));"+
        "wa*=mix(shadow,1.,confA);wb*=mix(shadow,1.,confB);"+
        // Soft local visibility arbitration, not a hard full-screen A/B switch.
        "float disagree=smoothstep(.035,.18,pairErr);"+
        "float advantage=smoothstep(.04,.34,abs(confA-confB));"+
        "float preferA=smoothstep(-.12,.12,confA-confB+(1.-2.*t)*.08);"+
        "float va=wa*(1.-disagree*advantage*(1.-preferA)),vb=wb*(1.-disagree*advantage*preferA);"+
        "float aWeight=(1.-t)*va,bWeight=t*vb,sum=aWeight+bWeight;"+
        // Discarded vectors cannot select different fallback phases on adjacent blocks.
        "float confidence=max(confA,confB),speed=max(length(df)*smoothstep(0.,FG_CONF_LOW,confA),length(dg)*smoothstep(0.,FG_CONF_LOW,confB));"+
        // The unwarped blend needs motion on both sides and at least one good fit.
        // Keep independent one-sided warps above. A stationary fit alone cannot shift the blend.
        "float missing=1.-smoothstep(FG_CONF_LOW,FG_CONF_HIGH,min(confidence,min(moveA,moveB)));"+
        // A straight moving edge can explain all the contrast at both anchors.
        // Only the residual mismatch can support a textured transition.
        // Use the existing color errors, without derivatives or search limits.
        "float residual=abs((zeroA+zeroB)-(zero+pairErr));"+
        "float detail=max(evA,evB)*smoothstep(.01,.03,min(abs(ea-eb),residual));"+
        "detail*=smoothstep(0.,FG_CONF_LOW,max(f.b,g.b));"+
        // Tie the phase transition to the same weight used for the final color.
        "float weight=max(va,vb)*smoothstep(0.,.025,sum);"+
        "weight*=1.-smoothstep(8.,16.,speed)*(1.-smoothstep(.30,.70,confidence));"+
        "float fast=mix(1.-detail,max(smoothstep(4.,10.,speed),missing),weight);"+
        // Ease unreliable local samples toward B by the midpoint without switching at t=0.5.
        "vec3 base=mix(baseA,baseB,mix(t,smoothstep(.20,.50,t),fast)),warped=(aWeight*ca+bWeight*cb)/max(sum,.00001);"+
        // Diagnostic byte: three bits cause, two confidence, three warp weight.
        // 0=both valid,1=forward only,2=backward only,3=weak flow,
        // 4=geometry/bounds,5=photometry,6=no motion evidence,7=low visibility.
        "float reason=7.;if(weight>=.5){reason=wa>=.5&&wb>=.5?0.:(wa>=wb?1.:2.);}"+
        "else if(max(f.b,g.b)<FG_CONF_LOW)reason=3.;else if(max(ga,gb)<.35)reason=4.;"+
        "else if(max(photo(ea),photo(eb))<.35)reason=5.;else if(max(evA,evB)<.35||max(length(df),length(dg))<.10)reason=6.;"+
        "float meta=(reason*32.+floor(clamp(confidence,0.,1.)*3.+.5)*8.+floor(clamp(weight,0.,1.)*7.+.5))/255.;"+
        "gl_FragColor=vec4(mix(base,warped,weight),meta);}";
}
