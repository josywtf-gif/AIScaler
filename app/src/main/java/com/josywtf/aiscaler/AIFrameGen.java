package com.josywtf.aiscaler;

/** Bidirectional GPU interpolation. Runtime motion is pair-only; spatial quality remains in AIQuality. */
final class AIFrameGen {
    private AIFrameGen(){}
    // Motion uses non-uniform search loops. On ES3 explicitly sample the only
    // allocated mip level instead of relying on implicit screen derivatives.
    static String explicitLod(String source){
        return "#version 300 es\n#define fgSample(s,p) textureLod(s,p,0.0)\n"+
            source.replace("varying vec2 vUV;","in highp vec2 vUV;out highp vec4 fgColor;")
                .replace("texture2D(","fgSample(").replace("gl_FragColor","fgColor");
    }
    static String motionShader(String source,boolean es3){return es3?explicitLod(source):source;}
    // The identical interpolation math can run without a full-resolution
    // framebuffer draw: one invocation owns exactly one RGBA8 output texel.
    static String computeSynthesis(){
        return "#version 310 es\n#define fgSample(s,p) textureLod(s,p,0.0)\n"+
            "precision highp float;precision highp int;layout(local_size_x=8,local_size_y=8) in;"+
            "layout(rgba8,binding=0) writeonly uniform highp image2D fgOutput;\n"+
            SYNTH.replace("varying vec2 vUV;","vec2 vUV;")
                .replace("texture2D(","fgSample(")
                .replace("void main(){","void main(){ivec2 pixel=ivec2(gl_GlobalInvocationID.xy);ivec2 size=imageSize(fgOutput);if(any(greaterThanEqual(pixel,size)))return;vUV=(vec2(pixel)+.5)/vec2(size);")
                .replaceAll("gl_FragColor=([^;]+);","imageStore(fgOutput,pixel,$1);");
    }
    // Full-size RGBA copies must address exact pixels, not interpolate at
    // normalized coordinates (notably odd-width textures). Keep crop filtering.
    static final String RGBA_COPY_ES3="#version 300 es\nprecision highp float;precision highp int;in highp vec2 vUV;out highp vec4 fgColor;uniform highp sampler2D image;uniform mat4 uMatrix;"+
        "void main(){ivec2 sz=textureSize(image,0);vec2 uv=(uMatrix*vec4(vUV,0.,1.)).xy;"+
        "if(uMatrix[0][0]==1.&&abs(uMatrix[1][1])==1.&&uMatrix[3][0]==0.&&uMatrix[3][1]==(uMatrix[1][1]<0.?1.:0.)){"+
        "ivec2 p=ivec2(gl_FragCoord.xy);if(uMatrix[1][1]<0.)p.y=sz.y-1-p.y;fgColor=vec4(texelFetch(image,clamp(p,ivec2(0),sz-1),0).rgb,1.);}"+
        "else fgColor=vec4(textureLod(image,uv,0.).rgb,1.);}";
    // Trace only. Reduce all texels, including partial tiles, to 64x8 maxima.
    // 0: capture vs ring, 1: synth vs endpoints, 2: flow field vs neighbours
    // and previous reverse flow at the shared original. No image download.
    static final String TILE_TRACE="#version 300 es\nprecision highp float;precision highp int;"+
        "uniform highp sampler2D image,a,b;uniform mat4 uMatrix;uniform float kind,ratio;out vec4 result;"+
        "float lum(vec3 c){return dot(c,vec3(.25,.5,.25));}"+
        "void main(){ivec2 n=textureSize(image,0),tile=ivec2(gl_FragCoord.xy),grid=ivec2(64,8);"+
        "ivec2 lo=tile*n/grid,hi=(tile+1)*n/grid;vec4 peak=vec4(0.);"+
        "for(int j=lo.y;j<hi.y;j++)for(int i=lo.x;i<hi.x;i++){ivec2 p=ivec2(i,j);"+
        "vec3 c=texelFetch(image,p,0).rgb,x=texelFetch(image,min(p+ivec2(1,0),n-1),0).rgb,y=texelFetch(image,min(p+ivec2(0,1),n-1),0).rgb;"+
        "vec2 uv=(vec2(p)+.5)/vec2(n);if(kind>1.5){vec2 d=c.rg-128./255.;"+
        "vec2 prev=textureLod(a,uv,0.).rg-128./255.;float drift=ratio>0.?length(d+prev*ratio):0.;"+
        "peak=max(peak,vec4(max(length(c.rg-x.rg),length(c.rg-y.rg)),drift,1.-c.b,length(d)));}else{"+
        "vec3 left=textureLod(a,(uMatrix*vec4(uv,0.,1.)).xy,0.).rgb,right=textureLod(b,uv,0.).rgb;"+
        "float low=min(lum(left),lum(right)),high=max(lum(left),lum(right)),l=lum(c);"+
        "vec3 delta=abs(c-left);float err=kind<.5?max(delta.r,max(delta.g,delta.b)):max(0.,l-high);"+
        "peak=max(peak,vec4(low-l,max(abs(l-lum(x)),abs(l-lum(y))),err,1.-l));}}result=peak;}";
    static final int RING=6,LUMA_DIVISOR=4,COARSE_BLOCK=24,FINE_BLOCK=8,RATE_WINDOW=12;
    static final long DEFAULT_PERIOD=33_333_333L,RATE_MIN_INTERVAL=5_000_000L,
        RATE_MAX_INTERVAL=150_000_000L,PULSE_TOLERANCE=2_000_000L,
        MIN_DELAY=16_000_000L,MAX_DELAY=55_000_000L,MAX_PAIR=55_000_000L,
        STALE_ORIGINAL=60_000_000L,HISTORY_MIN_GAP=100_000_000L;
    // Reject pairs outside the current cadence rather than changing the display pipeline.
    static final double PAIR_GAP_FACTOR=1.25,MIN_SYNTH_RATIO=1.00125;
    static final float MIN_PHASE=.08f,MAX_PHASE=.92f;
    // A cached flow is eligible only when it ends on this exact original.
    static float historyRatio(long previous,long shared,long a,long b){
        if(previous==Long.MIN_VALUE||shared!=a||previous>=a||b<=a)return 0;
        long before=a-previous,after=b-a;
        if(before>MAX_PAIR||after>MAX_PAIR||Math.min(before,after)<RATE_MIN_INTERVAL)return 0;
        float ratio=after/(float)before;
        return ratio>=.5f&&ratio<=2f?ratio:0;
    }
    // A fixed search policy prevents adjacent pairs using different geometry.
    static final float PAIR_DETAIL=.65f;
    static float detailBudget(float current,boolean busy,int height){
        return PAIR_DETAIL;
    }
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
        "return mag<.35?fit:gain*min(fit,1.-smoothstep(.012,.085,err));}";
    // All levels encode displacement in the same normalized flow units.
    // 1/16 luma -> 1/4 luma -> full RGB; no CPU readback.
    static final String PYRAMID=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D image;uniform vec2 uStep;"+
        "void main(){float v=0.;for(int j=0;j<4;j++)for(int i=0;i<4;i++){vec2 d=vec2(float(i)-1.5,float(j)-1.5);v+=texture2D(image,vUV+d*uStep).r;}v*=.0625;gl_FragColor=vec4(v,v,v,1.);}";
    // Exactly aligned 4x4 box: four bilinear samples cover the same 16 texels.
    // Use only when both luma dimensions are divisible by four; keep the general kernel otherwise.
    static final String PYRAMID_FAST=P+"precision highp float;varying vec2 vUV;uniform sampler2D image;uniform vec2 uStep;"+
        "void main(){vec2 s=uStep;float v=.25*(texture2D(image,vUV-s).r+texture2D(image,vUV+s).r+texture2D(image,vUV+vec2(-s.x,s.y)).r+texture2D(image,vUV+vec2(s.x,-s.y)).r);gl_FragColor=vec4(v,v,v,1.);}";
    // A single robust camera candidate. A local block must independently
    // improve its own matching cost before adopting it.
    static final String CAMERA=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b;uniform vec2 uStep;"+FLOW_COMMON+
        // A camera candidate must explain the structure of the sample grid.
        // Remove the common exposure shift, retaining a robust absolute cost
        // for independent objects. Alpha gates the predictor across scene cuts.
        "float cost(vec2 d){float raw=0.,mean=0.,sq=0.,outside=0.;for(int j=0;j<5;j++)for(int i=0;i<5;i++){"+
        "vec2 p=(vec2(float(i),float(j))+1.)/6.,q=p+d*uStep;float e=texture2D(a,p).r-texture2D(b,q).r;"+
        "mean+=e;sq+=e*e;raw+=min(abs(e),.12);outside+=1.-inside(q);}mean*=.04;"+
        "float shape=sqrt(max(0.,sq*.04-mean*mean));float exposure=smoothstep(.012,.035,abs(mean))*(1.-smoothstep(.012,.055,shape));return mix(raw*.04,min(raw*.04,shape+.03*abs(mean)),exposure)+.0048*outside;}"+
        "void main(){vec2 best=vec2(0.);float zero=cost(best),v=zero;for(int level=0;level<5;level++){float k=level==0?16.:(level==1?8.:(level==2?4.:(level==3?2.:1.)));vec2 c=best;for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++){vec2 d=clamp(c+vec2(float(i),float(j))*k,vec2(-FG_RANGE),vec2(FG_RANGE));float e=cost(d)+.0001*length(d);if(e<v){best=d;v=e;}}}float fit=cost(best);gl_FragColor=vec4(packFlow(best,fitConfidence(zero,fit,length(best))),1.-smoothstep(.055,.105,fit));}";
    private static final String LUMA_MATCH=
        // Fit one additive illumination offset per candidate patch before scoring
        // motion. A coherent lighting change is not evidence of displacement.
        // Prefer the simpler illumination-only hypothesis when the same geometry fits.
        // Both patches need spatial information above two-code quantization noise.
        // Keep the existing nine taps, shadow scaling and out-of-bounds penalty.
        "vec4 e(vec2 p,vec2 d){vec2 z=p+d*uStep;float x=texture2D(a,p).r,y=texture2D(b,z).r;return vec4(x-y,shadowScale(max(x,y)),.18*(1.-inside(z)),x);}"+
        "float residual(vec4 v,float bias){return abs(v.x-bias)*v.y+v.z;}"+
        "float affineResidual(vec4 v,float gain,float bias){return abs(v.x-(gain-1.)*(v.w-v.x)-bias)*v.y+v.z;}"+
        "vec2 levels(vec4 v){return vec2(v.w,v.w-v.x);}"+
        "float cost(vec2 d){vec2 s=uPatch;vec4 c=e(vUV,d),l=e(vUV-vec2(s.x,0.),d),r=e(vUV+vec2(s.x,0.),d),u=e(vUV+vec2(0.,s.y),d),v=e(vUV-vec2(0.,s.y),d),p=e(vUV+s,d),q=e(vUV-s,d),j=e(vUV+vec2(s.x,-s.y),d),k=e(vUV+vec2(-s.x,s.y),d);"+
        "vec2 lo=min(levels(c),min(min(levels(l),levels(r)),min(min(levels(u),levels(v)),min(min(levels(p),levels(q)),min(levels(j),levels(k))))));"+
        "vec2 hi=max(levels(c),max(max(levels(l),levels(r)),max(max(levels(u),levels(v)),max(max(levels(p),levels(q)),max(levels(j),levels(k))))));"+
        "vec2 span=hi-lo;float textureEvidence=smoothstep(.008,.018,min(span.x,span.y));"+
        "float bias=.28*c.x+.12*(l.x+r.x+u.x+v.x)+.06*(p.x+q.x+j.x+k.x);"+
        "float shape=.28*residual(c,bias)+.12*(residual(l,bias)+residual(r,bias)+residual(u,bias)+residual(v,bias))+.06*(residual(p,bias)+residual(q,bias)+residual(j,bias)+residual(k,bias));"+
        "float raw=.28*residual(c,0.)+.12*(residual(l,0.)+residual(r,0.)+residual(u,0.)+residual(v,0.))+.06*(residual(p,0.)+residual(q,0.)+residual(j,0.)+residual(k,0.));"+
        "float illuminationWeight=textureEvidence*(1.-smoothstep(.004,.020,shape))*smoothstep(.012,.035,abs(bias));float biasPenalty=mix(.02,.15,smoothstep(0.,.75,length(d)));float additive=mix(raw,min(raw,shape+biasPenalty*abs(bias)*c.y),illuminationWeight);"+
        "float gain=clamp(span.x/max(span.y,.012),.65,1.55);if(min(span.x,span.y)<=.018||abs(gain-1.)<=.04)return additive;float meanB=.28*(c.w-c.x)+.12*(l.w-l.x+r.w-r.x+u.w-u.x+v.w-v.x)+.06*(p.w-p.x+q.w-q.x+j.w-j.x+k.w-k.x);"+
        "float offset=clamp(bias-(gain-1.)*meanB,-.12,.12);float affine=.28*affineResidual(c,gain,offset)+.12*(affineResidual(l,gain,offset)+affineResidual(r,gain,offset)+affineResidual(u,gain,offset)+affineResidual(v,gain,offset))+.06*(affineResidual(p,gain,offset)+affineResidual(q,gain,offset)+affineResidual(j,gain,offset)+affineResidual(k,gain,offset));"+
        "float trust=textureEvidence*smoothstep(.018,.055,min(span.x,span.y))*(1.-smoothstep(.004,.020,affine))*smoothstep(.04,.16,abs(gain-1.));return mix(additive,min(additive,affine+biasPenalty*(abs(offset)+abs(gain-1.)*meanB)*c.y),trust);}"+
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
    static final String MID=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b,seed,camera;uniform vec2 uStep,uPatch;uniform float uUrgent;"+FLOW_COMMON+LUMA_MATCH+
        "void main(){vec2 best=vec2(0.);float zero=cost(best),v=zero;"+
        "candidate(decode(texture2D(camera,vec2(.5)).rgb),best,v);"+
        "candidate(decode(texture2D(seed,vUV).rgb),best,v);"+
        // The same bounded candidate set is used for urgent and prepared pairs.
        // Three luma taps shortlist a displacement; the nine-tap cost confirms it.
        // A scheduling deadline must not change the estimated geometry.
        "if(zero>FG_REFINE_STATIC){for(int level=0;level<3;level++){if(v<.003&&v<zero*.18)break;float k=level==0?2.:(level==1?1.:.5);vec2 c=level==0?vec2(0.):best;for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++)if((i!=0||j!=0)&&(level==0||i==0||j==0))candidate(c+vec2(float(i),float(j))*k,best,v);}"+
        "if(v>=.003||v>=zero*.18){vec2 pan=best;float p=v;"+
        "vec2 px=vUV+vec2(uPatch.x,0.),py=vUV+vec2(0.,uPatch.y);vec3 ref=vec3(texture2D(a,vUV).r,texture2D(a,px).r,texture2D(a,py).r);"+
        "for(int j=1;j<=40;j++){if(p<.001&&p<v)break;for(int i=0;i<2;i++){vec2 d=vec2(float(j)*(i==0?.25:-.25),0.);vec2 off=d*uStep;"+
        "vec3 test=vec3(texture2D(b,vUV+off).r,texture2D(b,px+off).r,texture2D(b,py+off).r);"+
        "vec3 delta=ref-test;float bias=dot(delta,vec3(1./3.)),shape=dot(abs(delta-vec3(bias)),vec3(1./3.)),raw=dot(abs(delta),vec3(1./3.));float textureEvidence=smoothstep(.008,.018,min(max(ref.x,max(ref.y,ref.z))-min(ref.x,min(ref.y,ref.z)),max(test.x,max(test.y,test.z))-min(test.x,min(test.y,test.z))));float illuminationWeight=textureEvidence*(1.-smoothstep(.004,.020,shape))*smoothstep(.012,.035,abs(bias));float biasPenalty=mix(.02,.15,smoothstep(0.,.75,abs(d.x)));float err=mix(raw,min(raw,shape+biasPenalty*abs(bias)),illuminationWeight)+.00012*abs(d.x);if(err<p){pan=d;p=err;}}}"+
        "if(p<v){float full=score(pan);if(full<v*.95){best=pan;v=full;}}}}"+
        "gl_FragColor=vec4(packFlow(best,fitConfidence(zero,max(0.,v-.00012*length(best)),length(best))),1.);}";
    // Full RGB subpixel refinement. Neighbour vectors compete by local error;
    // a camera or foreground vector cannot spill into a block by averaging.
    static final String REFINE=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b,seed,previousBack,previousForward,scene;uniform vec2 uStep,uPixel,uSeedStep;uniform float uHistory,uDetail;"+FLOW_COMMON+
        // Use the same exposure-compensated matching objective at full RGB
        // resolution. A false displacement cannot win simply by darkening a
        // matching surface; RGB residuals still distinguish different textures.
        "struct Tap{vec4 delta;vec2 levels;vec3 reference;};"+
        "Tap e(vec2 p,vec2 d){vec2 z=p+d*uStep;vec3 x=texture2D(a,p).rgb,y=texture2D(b,z).rgb;return Tap(vec4(x-y,shadowScale(max(peakRGB(x),peakRGB(y)))+2.*(1.-inside(z))),vec2(dot(x,vec3(.25,.5,.25)),dot(y,vec3(.25,.5,.25))),y);}"+
        "float rgbError(vec3 x){return dot(abs(x),vec3(.25,.5,.25));}"+
        "float residual(Tap v,vec3 bias){float outside=step(2.5,v.delta.a);return rgbError(v.delta.rgb-bias)*(v.delta.a-2.*outside)+.18*outside;}"+
        "float affineResidual(Tap v,float gain,vec3 bias){return residual(v,bias+(gain-1.)*v.reference);}"+
        "float cost(vec2 d){vec2 s=uPixel*3.;Tap c=e(vUV,d),l=e(vUV-vec2(s.x,0.),d),r=e(vUV+vec2(s.x,0.),d),u=e(vUV+vec2(0.,s.y),d),v=e(vUV-vec2(0.,s.y),d);"+
        "vec2 span=max(c.levels,max(max(l.levels,r.levels),max(u.levels,v.levels)))-min(c.levels,min(min(l.levels,r.levels),min(u.levels,v.levels)));float textureEvidence=smoothstep(.008,.018,min(span.x,span.y));"+
        "vec3 bias=.32*c.delta.rgb+.17*(l.delta.rgb+r.delta.rgb+u.delta.rgb+v.delta.rgb);"+
        "float shape=.32*residual(c,bias)+.17*(residual(l,bias)+residual(r,bias)+residual(u,bias)+residual(v,bias));"+
        "float raw=.32*residual(c,vec3(0.))+.17*(residual(l,vec3(0.))+residual(r,vec3(0.))+residual(u,vec3(0.))+residual(v,vec3(0.)));"+
        "if(dot(d,d)==0.&&min(span.x,span.y)>.001&&max(span.x,span.y)<.012&&shape<.002&&rgbError(bias)>.012)return shape;"+
        "float illuminationWeight=textureEvidence*(1.-smoothstep(.004,.020,shape))*smoothstep(.012,.035,rgbError(bias));float biasPenalty=mix(.02,.15,smoothstep(0.,.75,length(d)));float scale=c.delta.a-2.*step(2.5,c.delta.a);float additive=mix(raw,min(raw,shape+biasPenalty*rgbError(bias)*scale),illuminationWeight);"+
        "float gain=clamp(span.x/max(span.y,.012),.65,1.55);if(min(span.x,span.y)<=.018||abs(gain-1.)<=.04)return additive;vec3 meanB=.32*c.reference+.17*(l.reference+r.reference+u.reference+v.reference);vec3 offset=clamp(bias-(gain-1.)*meanB,vec3(-.12),vec3(.12));"+
        "float affine=.32*affineResidual(c,gain,offset)+.17*(affineResidual(l,gain,offset)+affineResidual(r,gain,offset)+affineResidual(u,gain,offset)+affineResidual(v,gain,offset));"+
        "float trust=textureEvidence*smoothstep(.018,.055,min(span.x,span.y))*(1.-smoothstep(.004,.020,affine))*smoothstep(.04,.16,abs(gain-1.));return mix(additive,min(additive,affine+biasPenalty*(rgbError(offset)+abs(gain-1.)*rgbError(meanB))*scale),trust);}"+
        "void candidate(vec2 d,inout vec2 best,inout float v){d=clamp(d,vec2(-FG_RANGE),vec2(FG_RANGE));float c=cost(d)+.00012*length(d);if(c<v){best=d;v=c;}}"+
        // Previous reverse flow starts on the shared original. For B->A,
        // reproject the current seed first. Never average unrelated vectors.
        "void predict(vec2 seedD,inout vec2 best,inout float v){"+
        "vec2 sharedUV=vUV+(uHistory<0.?seedD*uStep:vec2(0.));vec4 back=texture2D(previousBack,sharedUV);"+
        "vec2 d=decode(back.rgb),oldUV=sharedUV+d*uStep;vec4 prev=texture2D(previousForward,oldUV);"+
        "if(inside(sharedUV)*inside(oldUV)==0.||min(back.a,prev.a)<.005||min(back.b,prev.b)<.65||length(d+decode(prev.rgb))>.65)return;"+
        "vec2 guess=floor(-d*uHistory*4.+.5)*.25;if(length(guess-seedD)>2.5||length(guess-best)<.2)return;"+
        "float fit=cost(guess)+.00012*length(guess);if(fit<min(.024,v*.97)){best=guess;v=fit;}}"+
        "void main(){vec2 best=vec2(0.);float zero=cost(best),v=zero;vec2 seedD=decode(texture2D(seed,vUV).rgb);"+
        "vec2 sx=vec2(2.*uPixel.x,0.),sy=vec2(0.,2.*uPixel.y);vec3 center=texture2D(a,vUV).rgb;"+
        "vec3 gx=abs(texture2D(a,vUV-sx).rgb-center)+abs(texture2D(a,vUV+sx).rgb-center);"+
        "vec3 gy=abs(texture2D(a,vUV-sy).rgb-center)+abs(texture2D(a,vUV+sy).rgb-center);"+
        "float detail=peakRGB(max(gx,gy))*shadowScale(peakRGB(center)),guide=.01+.99*dot(center,vec3(.25,.5,.25));"+
        // In pair-only mode alpha is the luminance guide, not a history flag.
        "float continuity=texture2D(scene,vec2(.5)).a;if(abs(uHistory)>.01&&continuity<=.75)guide=0.;"+
        "if(detail<.001){gl_FragColor=vec4(packFlow(best,0.),guide);return;}"+
        "if(zero<.002&&length(seedD)<.35){gl_FragColor=vec4(packFlow(best,fitConfidence(zero,zero,0.)),guide);return;}candidate(seedD,best,v);"+
        "if(abs(uHistory)>.01&&continuity>.75&&v>.002)predict(seedD,best,v);"+
        "if(v>FG_REFINE_STATIC){candidate(decode(texture2D(seed,vUV+vec2(uSeedStep.x,0.)).rgb),best,v);candidate(decode(texture2D(seed,vUV-vec2(uSeedStep.x,0.)).rgb),best,v);candidate(decode(texture2D(seed,vUV+vec2(0.,uSeedStep.y)).rgb),best,v);candidate(decode(texture2D(seed,vUV-vec2(0.,uSeedStep.y)).rgb),best,v);"+
        "for(int level=0;level<2;level++){if(level==1&&detail<.003+.015*(1.-uDetail))break;if(v<.003&&v<zero*.18)break;float k=level==0?.5:.25;vec2 c=best;candidate(c+vec2(k,0.),best,v);candidate(c-vec2(k,0.),best,v);candidate(c+vec2(0.,k),best,v);candidate(c-vec2(0.,k),best,v);}}"+
        // Spend extra diagonal trials on unresolved fine edges only. Fade
        // their benefit in over a range of budgets, without a grid resize.
        "float effort=smoothstep(.08,.26,detail)*smoothstep(.25,.9,uDetail);"+
        "if(uDetail>=.9&&effort>0.&&v>.008){vec2 c=best;float old=v;vec2 alt=c;float score=v;"+
        "candidate(c+vec2(.25,.25),alt,score);candidate(c-vec2(.25,.25),alt,score);"+
        "candidate(c+vec2(-.25,.25),alt,score);candidate(c-vec2(-.25,.25),alt,score);"+
        "if(score<old*effort){best=alt;v=score;}}"+
        "float trust=fitConfidence(zero,max(0.,v-.00012*length(best)),length(best))*smoothstep(.001,.006,detail);"+
        "gl_FragColor=vec4(packFlow(best,trust),guide);}";
    // Each direction is independently validated at its actual source coordinate.
    // Occlusions use the better visible side; only unreliable local regions blend.
    // Four descriptor levels; half-float intermediate vectors retain the existing synthesis units.
    static final String FEATURES_ES3="#version 300 es\nprecision mediump float;precision mediump int;in highp vec2 vUV;out vec4 fgColor;\nuniform highp sampler2D image;uniform highp vec2 uStep;uniform float uSource;\nfloat lum(highp vec2 p){vec4 c=textureLod(image,p,0.);return uSource>.5?dot(c.rgb,vec3(.2126,.7152,.0722)):c.a;}\nint bit(float v,float c,int shift){return v>c+.008?(1<<shift):0;}\nvoid main(){highp vec2 x=vec2(uStep.x,0.),y=vec2(0.,uStep.y);\nfloat c=lum(vUV),l=lum(vUV-x),r=lum(vUV+x),d=lum(vUV-y),u=lum(vUV+y);\nfloat ld=lum(vUV-x-y),rd=lum(vUV+x-y),lu=lum(vUV-x+y),ru=lum(vUV+x+y);\nfloat lo=min(c,min(min(l,r),min(d,u))),hi=max(c,max(max(l,r),max(d,u)));\nvec2 grad=clamp(vec2(r-l,u-d)/max(.035,hi-lo),-1.,1.);\nint census=bit(l,c,0)|bit(r,c,1)|bit(d,c,2)|bit(u,c,3)|bit(ld,c,4)|bit(rd,c,5)|bit(lu,c,6)|bit(ru,c,7);\nfgColor=vec4(grad*.5+.5,float(census)/255.,c);}";
    static final String SEARCH_ES3="#version 300 es\nprecision mediump float;precision mediump int;in highp vec2 vUV;out vec4 fgColor;\nuniform highp sampler2D a,b,seed,scene;uniform highp vec2 uStep,uLevelStep;\nuniform float uSeeded,uFine,uSceneValid;\n\nvec4 descriptor(highp sampler2D t,highp vec2 p){ivec2 n=textureSize(t,0);ivec2 q=clamp(ivec2(floor(p*vec2(n))),ivec2(0),n-1);return texelFetch(t,q,0);}\nfloat hamming(float a,float b){int x=int(floor(a*255.+.5))^int(floor(b*255.+.5));int n=0;for(int k=0;k<8;k++)n+=(x>>k)&1;return float(n)*.125;}\nfloat structure(vec4 a,vec4 b){return .55*dot(abs(a.rg-b.rg),vec2(.5))+.45*hamming(a.b,b.b);}\nfloat inside(highp vec2 p){return step(0.,p.x)*step(0.,p.y)*step(p.x,1.)*step(p.y,1.);}\n\nvec2 unpack(vec2 p){return (p*255.-128.)*.25;}\nvec4 pack(vec2 d,float c,float guide){return vec4((d*4.+128.)/255.,clamp(c,0.,1.),guide);}\nfloat tap(highp vec2 p,vec2 d){highp vec2 q=p+d*uStep;return structure(descriptor(a,p),descriptor(b,q))+.5*(1.-inside(q));}\nfloat cost(vec2 d){return .5*tap(vUV,d)+.25*tap(vUV+vec2(uLevelStep.x,0.),d)+.25*tap(vUV+vec2(0.,uLevelStep.y),d);}\nfloat score(vec2 d){return cost(d)+.0005*length(d);}\nvoid candidate(vec2 d,inout vec2 best,inout float s){d=clamp(d,vec2(-29.),vec2(29.));float k=score(d);if(k<s){s=k;best=d;}}\nfloat subpixel(float l,float c,float r){float den=l+r-2.*c;return den>.003?clamp(.5*(l-r)/den,-.5,.5):0.;}\nvoid main(){vec4 c=descriptor(a,vUV);float guide=.01+.99*c.a;\nif(uSceneValid>.5&&textureLod(scene,vec2(.5),0.).r>.5){fgColor=pack(vec2(0.),0.,guide);return;}\nvec2 stride=uLevelStep/uStep;float zero=cost(vec2(0.));vec2 best=vec2(0.);float s=zero;\nfloat strength=length(c.rg-vec2(.5));\nif(zero<.008){fgColor=pack(best,strength>.025?1.:0.,guide);return;}\nvec2 start=vec2(0.);\nif(uSeeded>.5){start=round(unpack(textureLod(seed,vUV,0.).rg)/stride)*stride;candidate(start,best,s);}\nint radius=uSeeded>.5?1:2;\nfor(int j=-2;j<=2;j++)for(int i=-2;i<=2;i++){if(abs(i)>radius||abs(j)>radius||(i==0&&j==0))continue;candidate(start+vec2(float(i),float(j))*stride,best,s);}\nfloat fit=cost(best);float gain=smoothstep(.02,.35,(zero-fit)/max(zero,.02));float confidence=(1.-smoothstep(.10,.40,fit))*gain;\nif(uFine>.5&&length(best)>.1&&confidence>.2){vec2 x=vec2(stride.x,0.),y=vec2(0.,stride.y);\nvec2 sub=vec2(subpixel(cost(best-x),fit,cost(best+x)),subpixel(cost(best-y),fit,cost(best+y)));\nbest=clamp(best+sub*stride,vec2(-29.),vec2(29.));}\nfgColor=pack(best,confidence,guide);}";
    static final String SMOOTH_ES3="#version 300 es\nprecision mediump float;precision mediump int;in highp vec2 vUV;out vec4 fgColor;\nuniform highp sampler2D field;uniform highp vec2 uStep;\nvec2 decode(vec2 p){return (p*255.-128.)*.25;}\nvoid main(){vec4 c=textureLod(field,vUV,0.);vec2 d=decode(c.rg),sum=d;float weights=1.;\nfor(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){if(x==0&&y==0)continue;\nvec4 n=textureLod(field,vUV+vec2(float(x),float(y))*uStep,0.);vec2 v=decode(n.rg);\nfloat w=n.b*(1.-smoothstep(.025,.12,abs(n.a-c.a)))*(1.-smoothstep(.5,2.,length(v-d)));\nsum+=w*v;weights+=w;}vec2 v=sum/weights;\nfgColor=vec4((v*4.+128.)/255.,c.ba);}";
    static final String SCENE_ES3="#version 300 es\nprecision mediump float;precision mediump int;in highp vec2 vUV;out vec4 fgColor;\nuniform highp sampler2D a,b;\n\nvec4 descriptor(highp sampler2D t,highp vec2 p){ivec2 n=textureSize(t,0);ivec2 q=clamp(ivec2(floor(p*vec2(n))),ivec2(0),n-1);return texelFetch(t,q,0);}\nfloat hamming(float a,float b){int x=int(floor(a*255.+.5))^int(floor(b*255.+.5));int n=0;for(int k=0;k<8;k++)n+=(x>>k)&1;return float(n)*.125;}\nfloat structure(vec4 a,vec4 b){return .55*dot(abs(a.rg-b.rg),vec2(.5))+.45*hamming(a.b,b.b);}\nfloat inside(highp vec2 p){return step(0.,p.x)*step(0.,p.y)*step(p.x,1.)*step(p.y,1.);}\n\nvoid main(){float cut=0.;for(int j=0;j<5;j++)for(int i=0;i<5;i++){highp vec2 p=(vec2(float(i),float(j))+1.)/6.;vec4 x=descriptor(a,p),y=descriptor(b,p);\nfloat l=abs(x.a-y.a),s=structure(x,y);cut+=step(.65,l)+ (1.-step(.65,l))*step(.24,l)*step(.32,s);}\nfgColor=vec4(step(19.,cut),0.,0.,1.);}";
    static final String SYNTH=P+"precision highp float;varying vec2 vUV;uniform highp sampler2D a,b,forwardFlow,backwardFlow,scene;uniform vec2 uStep,uFieldSize;uniform float uPhase,uFallback,uSceneValid,uOcclusion;"+FLOW_COMMON+
        // Joint bilinear reconstruction on the four actual texel centers.
        // Alpha stores source luminance. Confidence and range weights are
        // continuous across cell edges, including zero-confidence sky.
        "float support(vec4 m,float y){float edge=abs(m.a-y);return (.01+.99*m.b)*mix(1.,.08,smoothstep(.04,.22,edge));}"+
        "vec3 field(highp sampler2D tex,vec2 p,vec3 color){vec2 n=max(uFieldSize,vec2(1.)),uv=p*n-.5,f=fract(uv),q=(floor(uv)+.5)/n;"+
        "vec4 l=texture2D(tex,q),r=texture2D(tex,q+vec2(1./n.x,0.)),u=texture2D(tex,q+vec2(0.,1./n.y)),v=texture2D(tex,q+1./n);"+
        "float y=.01+.99*dot(color,vec3(.25,.5,.25));vec4 w=vec4((1.-f.x)*(1.-f.y),f.x*(1.-f.y),(1.-f.x)*f.y,f.x*f.y);"+
        // Confidence-weighted coordinates must not manufacture confidence in unsupported tiles.
        "float coverage=dot(w,vec4(l.b,r.b,u.b,v.b));w*=vec4(support(l,y),support(r,y),support(u,y),support(v,y));w/=dot(w,vec4(1.));"+
        "vec3 m=l.rgb*w.x+r.rgb*w.y+u.rgb*w.z+v.rgb*w.w;vec2 d=decode(m);"+
        "float spread=dot(w,vec4(length(decode(l.rgb)-d),length(decode(r.rgb)-d),length(decode(u.rgb)-d),length(decode(v.rgb)-d)));"+
        "m.b=min(m.b,coverage)*(1.-smoothstep(.6,2.4,spread));return m;}"+
        // Invert source-anchored flow: p + phase*F(p) = z. A guided
        // reconstruction changes the vector, so the former final unchecked
        // coordinate update could sample a different surface than its field.
        // Solve only when the residual exceeds half a source pixel, then keep
        // the best evaluated source anchor and its own vector/confidence.
        "vec3 inverseField(highp sampler2D tex,highp sampler2D source,highp sampler2D targetImage,vec2 z,float phase,out vec2 p,out float geom){"+
        "p=z-phase*decode(texture2D(tex,z).rgb)*uStep;p=z-phase*decode(texture2D(tex,p).rgb)*uStep;"+
        "vec3 m=field(tex,p,texture2D(source,p).rgb);vec2 r=(p-z)/uStep+phase*decode(m);float error=length(r);"+
        "if(error>.125&&m.b>FG_CONF_LOW){vec3 initial=m;vec2 projected=p-r*uStep;vec2 q=projected;vec3 n=field(tex,q,texture2D(source,q).rgb);"+
        "vec2 s=(q-z)/uStep+phase*decode(n);float e=length(s);vec2 dr=s-r;float denom=dot(dr,dr);"+
        // A bounded secant step solves smooth nonuniform flow without
        // repeatedly chasing vectors across a discontinuity.
        "if(e>.125&&denom>.0001){float k=clamp(-dot(r,dr)/denom,0.,1.5);if(k>.05&&abs(k-1.)>.10){"+
        "vec2 v=p-k*r*uStep;vec3 f=field(tex,v,texture2D(source,v).rgb);float d=length((v-z)/uStep+phase*decode(f));"+
        "if(d<e){q=v;n=f;e=d;}}}"+
        "if(e<error){p=q;m=n;error=e;}"+
        // At motion boundaries the initial vector may describe a better real
        // correspondence than the interpolated field at the new location.
        // Evaluate both at their own source anchors. The projected candidate
        // is exact in time; subsequent reciprocal and evidence checks still apply.
        "vec3 oldA=texture2D(source,projected).rgb,oldB=texture2D(targetImage,projected+decode(initial)*uStep).rgb;"+
        "vec3 newA=texture2D(source,p).rgb,newB=texture2D(targetImage,p+decode(m)*uStep).rgb;"+
        "float oldCost=peakRGB(abs(oldA-oldB)),newCost=peakRGB(abs(newA-newB));"+
        "if(inside(projected)*inside(projected+decode(initial)*uStep)>0.&&oldCost+.004<newCost&&initial.b>=m.b*.8){p=projected;m=initial;error=0.;}}"+
        "geom=1.-smoothstep(.15,1.5,error);return m;}"+
        "float diff(vec3 x,vec3 y){return peakRGB(abs(x-y))*shadowScale(max(peakRGB(x),peakRGB(y)));}"+
        "float consistent(vec2 d,vec2 rev){float scale=length(d);return 1.-smoothstep(.65+.09*scale,2.8+.23*scale,length(d+rev));}"+
        // Shared lighting parameters must refer to the same physical path.
        // Equal and opposite vectors alone do not establish this.
        "float sameTrajectory(vec2 pa,vec2 matchB,vec2 pb,vec2 matchA){float separation=max(length((pa-matchA)/uStep),length((pb-matchB)/uStep));return 1.-smoothstep(.25,1.25,separation);}"+
        "vec2 shareMotionEvidence(float evA,float evB,float trajectory,float ownership){float transfer=max(evA,evB)*trajectory*ownership;return max(vec2(evA,evB),vec2(transfer));}"+
        "float photo(float err){return 1.-smoothstep(.025,.135,err);}"+
        "float photoError(vec3 x,vec3 y,vec3 light,float penalty){return min(diff(x,y),diff(x,y+light)+penalty);}"+
        "float affinePhoto(vec3 x,vec3 y,vec3 light,float penalty,float gain,float offset,float trust){float old=photoError(x,y,light,penalty);if(trust<=0.)return old;float e=diff(x,y*gain+vec3(offset))+.08*(abs(offset)+abs(gain-1.)*peakRGB(y));return mix(old,min(old,e),trust);}"+
        "float evidence(float zero,float err){return smoothstep(.025,.40,(zero-err)/max(zero,.012));}"+
        // Evaluate improvement at the actual source anchor, not solely at the output pixel.
        // Low contrast matches still need positive evidence, reciprocal geometry and photometry.
        "float anchorEvidence(float zero,float err,float geom,float fit){return max(evidence(zero,err),smoothstep(.003,.018,zero-err)*smoothstep(.65,.95,geom)*smoothstep(.65,.95,fit));}"+
        "void main(){vec2 z=vUV;float t=clamp(uPhase,0.,1.);"+
        "if(t<=.00001){gl_FragColor=vec4(texture2D(a,z).rgb,0.);return;}if(t>=.99999){gl_FragColor=vec4(texture2D(b,z).rgb,0.);return;}"+
        "vec3 baseA=texture2D(a,z).rgb,baseB=texture2D(b,z).rgb;"+
        // A missed GPU deadline uses this pair at its true phase, not stale flow.
        "if(uSceneValid>.5&&texture2D(scene,vec2(.5)).r>.5){gl_FragColor=vec4(t<.5?baseA:baseB,0.);return;}"+
        "if(uFallback>.5){gl_FragColor=vec4(mix(baseA,baseB,t),96./255.);return;}"+
        "vec2 pa,pb;float invA,invB;vec3 f=inverseField(forwardFlow,a,b,z,t,pa,invA),g=inverseField(backwardFlow,b,a,z,1.-t,pb,invB);"+
        // Both weights are exactly zero below the confidence floor. Avoid
        // reciprocal and RGB sampling in rejected regions; preserve RGB phase.
        "if(max(f.b,g.b)<=FG_CONF_LOW){gl_FragColor=vec4(mix(baseA,baseB,t),96./255.);return;}"+
        "vec2 df=decode(f),dg=decode(g);vec2 matchB=pa+df*uStep,matchA=pb+dg*uStep;float samePath=sameTrajectory(pa,matchB,pb,matchA);"+
        "vec3 rev=texture2D(backwardFlow,matchB).rgb,fwd=texture2D(forwardFlow,matchA).rgb;"+
        "vec3 ca=texture2D(a,pa).rgb,cb=texture2D(b,pb).rgb;"+
        "vec3 pairedB=texture2D(b,matchB).rgb,pairedA=texture2D(a,matchA).rgb;"+
        // When the reciprocal sample straddles a displacement boundary,
        // resolve the competing surfaces using the destination pixel's guide.
        "float mismatchA=length(df+decode(rev)),mismatchB=length(dg+decode(fwd));"+
        "if(mismatchA>1.8)rev=mix(rev,field(backwardFlow,matchB,pairedB),smoothstep(1.8,2.2,mismatchA));"+
        "if(mismatchB>1.8)fwd=mix(fwd,field(forwardFlow,matchA,pairedA),smoothstep(1.8,2.2,mismatchB));"+
        // Only a common signed lighting change on reciprocal paths may
        // relax photometry. Both output colors still use the real phase.
        "vec3 da=ca-pairedB,db=pairedA-cb;float light=dot(da+db,vec3(.125,.25,.125));"+
        "float stable=(1.-smoothstep(.01,.05,peakRGB(abs(da-db))))*consistent(df,dg)*min(f.b,g.b)*samePath;"+
        "vec3 sharedLight=vec3(clamp(light,-.12,.12)*stable);"+
        "float penalty=.08*abs(light);vec3 deltaA=ca-pairedA,deltaB=pairedB-cb;float spreadB=dot(deltaB,deltaB);float gain=clamp(dot(deltaA,deltaB)/max(spreadB,.0004),.65,1.55);"+
        "float offset=clamp(dot((ca+pairedA)-(pairedB+cb)*gain,vec3(.125,.25,.125)),-.12,.12);"+
        "float affineFit=max(peakRGB(abs(ca-pairedB*gain-vec3(offset))),peakRGB(abs(pairedA-cb*gain-vec3(offset))));"+
        "float affineTrust=smoothstep(.001,.008,spreadB)*(1.-smoothstep(.008,.04,affineFit))*consistent(df,dg)*min(f.b,g.b)*samePath*smoothstep(.04,.16,abs(gain-1.));"+
        "float inverseGain=1./gain,inverseOffset=-offset*inverseGain;float ea=affinePhoto(ca,pairedB,sharedLight,penalty,gain,offset,affineTrust),eb=affinePhoto(cb,pairedA,-sharedLight,penalty,inverseGain,inverseOffset,affineTrust);"+
        "float ga=consistent(df,decode(rev))*inside(pa)*inside(matchB)*invA,gb=consistent(dg,decode(fwd))*inside(pb)*inside(matchA)*invB;"+
        // A reliable direction is not vetoed by the other direction's low confidence.
        "float confA=min(f.b,min(ga,photo(ea))),confB=min(g.b,min(gb,photo(eb)));"+
        // Search-limit vectors are clipped hypotheses, not reliable motion.
        "float limitA=1.-smoothstep(24.,29.,max(abs(df.x),abs(df.y))),limitB=1.-smoothstep(24.,29.,max(abs(dg.x),abs(dg.y)));confA*=limitA;confB*=limitB;"+
        "float zero=diff(baseA,baseB),pairErr=affinePhoto(ca,cb,sharedLight,penalty,gain,offset,affineTrust);"+
        // Compare hypotheses at the SAME source anchor under the same lighting
        // model. The destination's exposure error cannot prove a displacement
        // at another coordinate; even reciprocal vectors can match the wrong
        // stationary surface. Do not promote agreement between displaced
        // endpoints into independent motion evidence.
        "float zeroA=affinePhoto(ca,texture2D(b,pa).rgb,sharedLight,penalty,gain,offset,affineTrust),zeroB=affinePhoto(cb,texture2D(a,pb).rgb,-sharedLight,penalty,inverseGain,inverseOffset,affineTrust);"+
        "float evA=anchorEvidence(zeroA,ea,ga,photo(ea)),evB=anchorEvidence(zeroB,eb,gb,photo(eb));"+
        // One side of a moving edge can be locally flat. Share positive
        // anchor evidence only if both paths represent the same trajectory;
        // two unproven anchors never acquire evidence from the output pixel.
        "float trajectory=consistent(df,dg)*min(min(ga,gb),min(photo(ea),photo(eb)));"+
        "vec2 ownedEvidence=shareMotionEvidence(evA,evB,trajectory,samePath);evA=ownedEvidence.x;evB=ownedEvidence.y;"+
        // Flow is measured in quarter-resolution luma texels. A valid 1-2
        // source-pixel motion must not be suppressed as though it were noise.
        // Keep reciprocal geometry, photometry and positive evidence gates.
        "float moveA=smoothstep(.10,.35,length(df)),moveB=smoothstep(.10,.35,length(dg));"+
        "float wa=min(smoothstep(FG_CONF_LOW,FG_CONF_HIGH,confA),evA)*moveA;"+
        "float wb=min(smoothstep(FG_CONF_LOW,FG_CONF_HIGH,confB),evB)*moveB;"+
        // Shadow safety: dark, inconsistent matches stay close to the unwarped local blend.
        "float peak=max(max(peakRGB(baseA),peakRGB(baseB)),max(peakRGB(ca),peakRGB(cb)));"+
        "float shadow=mix(.25,1.,smoothstep(.035,.22,peak));"+
        "float reciprocal=min(consistent(df,dg),min(ga,gb))*min(photo(ea),photo(eb));"+
        "float shadowTrust=smoothstep(.60,.90,reciprocal)*smoothstep(.15,.55,min(evA,evB));shadowTrust=max(shadowTrust,affineTrust*smoothstep(.75,.95,reciprocal)*smoothstep(.25,.65,min(evA,evB)));"+
        "wa*=mix(shadow,1.,max(confA,shadowTrust));wb*=mix(shadow,1.,max(confB,shadowTrust));"+
        // Soft local visibility arbitration, not a hard full-screen A/B switch.
        "float disagree=smoothstep(.035,.18,pairErr);"+
        "float advantage=smoothstep(.04,.34,abs(confA-confB)+(1.-consistent(df,dg))*.20);"+
        // Do not change visibility preference merely because the display phase changes.
        "float preferA=smoothstep(-.12,.12,confA-confB);"+
        "float va=wa*(1.-disagree*advantage*(1.-preferA)),vb=wb*(1.-disagree*advantage*preferA);"+
        "float aWeight=(1.-t)*va,bWeight=t*vb,sum=aWeight+bWeight;"+
        // Discarded vectors cannot select different fallback phases on adjacent blocks.
        "float confidence=max(confA,confB),speed=max(length(df)*smoothstep(0.,FG_CONF_LOW,confA),length(dg)*smoothstep(0.,FG_CONF_LOW,confB));"+
        // The fallback is a sample at the requested display time, not an
        // early copy of B. Previously the local confidence changed its phase
        // (t=.5 could become 1), so a shadow and its lit surroundings could
        // appear at different times and then jump when the next pair arrived.
        // Keep the accepted motion/visibility weights, but never let rejected
        // motion change the temporal coordinate of the unwarped endpoints.
        "float weight=max(va,vb)*smoothstep(0.,.025,sum);"+
        // Weak, disagreeing motion must not create a flash on a locally unchanged
        // surface. Strong reciprocal motion can still reveal a moving thin edge.
        "float stableLocal=1.-smoothstep(.004,.035,zero);"+
        "float conflicting=disagree*(1.-smoothstep(.35,.8,min(confA,confB)));"+
        "weight*=1.-stableLocal*conflicting;"+
        "weight*=1.-smoothstep(8.,16.,speed)*(1.-smoothstep(.30,.70,confidence));"+
        // Visibility chooses geometry, not temporal phase. Each accepted path
        // interpolates both matched endpoint colors at the display time.
        "vec3 pathA=mix(ca,pairedB,t),pathB=mix(pairedA,cb,t);"+
        "vec3 base=mix(baseA,baseB,t),warped=(aWeight*pathA+bWeight*pathB)/max(sum,.00001);"+
        "if(uOcclusion>.5){float onlyA=smoothstep(.55,.85,wa)*(1.-smoothstep(.10,.30,wb))*(1.-smoothstep(.2,.45,gb));float onlyB=smoothstep(.55,.85,wb)*(1.-smoothstep(.10,.30,wa))*(1.-smoothstep(.2,.45,ga));warped=mix(warped,ca,onlyA);warped=mix(warped,cb,onlyB);weight=max(weight,max(onlyA,onlyB));}"+
        // If a dark region has conflicting geometry, fade the displacement
        // correction at both endpoints. Keep reliable motion untouched.
        // RGB always shares one temporal phase and one scalar weight.
        "float ambiguous=(1.-shadow)*disagree*(1.-shadowTrust);"+
        "weight*=mix(1.,4.*t*(1.-t),ambiguous);"+
        // Diagnostic byte: three bits cause, two confidence, three warp weight.
        // 0=both valid,1=forward only,2=backward only,3=weak flow,
        // 4=geometry/bounds,5=photometry,6=no motion evidence,7=low visibility.
        "float reason=7.;if(weight>=.5){reason=wa>=.5&&wb>=.5?0.:(wa>=wb?1.:2.);}"+
        "else if(max(f.b,g.b)<FG_CONF_LOW)reason=3.;else if(max(ga,gb)<.35)reason=4.;"+
        "else if(max(photo(ea),photo(eb))<.35)reason=5.;else if(max(evA,evB)<.35||max(length(df),length(dg))<.10)reason=6.;"+
        "float meta=(reason*32.+floor(clamp(confidence,0.,1.)*3.+.5)*8.+floor(clamp(weight,0.,1.)*7.+.5))/255.;"+
        "gl_FragColor=vec4(mix(base,warped,weight),meta);}";
}
