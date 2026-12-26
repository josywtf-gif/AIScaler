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
    static final String FEATURES_ES3="#version 300 es\nprecision mediump float;precision mediump int;in highp vec2 vUV;out vec4 fgColor;\nuniform highp sampler2D image;uniform highp vec2 uStep;uniform float uSource;\nfloat lum(highp vec2 p){vec4 c=textureLod(image,p,0.);return uSource>.5?dot(c.rgb,vec3(.2126,.7152,.0722)):c.a;}\nint bit(float v,float c,float eps,int shift){return v>c+eps?(1<<shift):0;}\nvoid main(){highp vec2 x=vec2(uStep.x,0.),y=vec2(0.,uStep.y);\nfloat c=lum(vUV),l=lum(vUV-x),r=lum(vUV+x),d=lum(vUV-y),u=lum(vUV+y);\nfloat ld=lum(vUV-x-y),rd=lum(vUV+x-y),lu=lum(vUV-x+y),ru=lum(vUV+x+y);\nfloat lo=min(min(c,min(min(l,r),min(d,u))),min(min(ld,rd),min(lu,ru))),hi=max(max(c,max(max(l,r),max(d,u))),max(max(ld,rd),max(lu,ru)));\nif(hi-lo<.015){fgColor=vec4(0.,.5,0.,c);return;}\nfloat eps=mix(0.0015,0.008,smoothstep(0.02,0.25,c));\nvec2 grad=clamp(vec2(r-l,u-d)/max(.035,hi-lo),-.99,.99);\nint census=bit(l,c,eps,0)|bit(r,c,eps,1)|bit(d,c,eps,2)|bit(u,c,eps,3)|bit(ld,c,eps,4)|bit(rd,c,eps,5)|bit(lu,c,eps,6)|bit(ru,c,eps,7);\nfgColor=vec4(grad*.5+.5,float(census)/255.,c);}";
    static final String SEARCH_ES3="#version 300 es\nprecision mediump float;precision mediump int;in highp vec2 vUV;out vec4 fgColor;\nuniform highp sampler2D a,b,seed,scene;uniform highp vec2 uStep,uLevelStep;\nuniform float uSeeded,uFine,uSceneValid;\n\nvec4 descriptor(highp sampler2D t,highp vec2 p){ivec2 n=textureSize(t,0);ivec2 q=clamp(ivec2(floor(p*vec2(n))),ivec2(0),n-1);return texelFetch(t,q,0);}\nfloat hamming(float a,float b){int x=int(floor(a*255.+.5))^int(floor(b*255.+.5));int n=0;for(int k=0;k<8;k++)n+=(x>>k)&1;return float(n)*.125;}\nfloat structure(vec4 a,vec4 b){bool flatA=a.r<.002,flatB=b.r<.002;if(flatA||flatB)return flatA==flatB?0.:.5;return .55*dot(abs(a.rg-b.rg),vec2(.5))+.45*hamming(a.b,b.b);}\nfloat inside(highp vec2 p){return step(0.,p.x)*step(0.,p.y)*step(p.x,1.)*step(p.y,1.);}\n\nvec2 unpack(vec2 p){return (p*255.-128.)*.25;}\nvec4 pack(vec2 d,float c,float guide){return vec4((d*4.+128.)/255.,clamp(c,0.,1.),guide);}\nfloat tap(highp vec2 p,vec2 d){highp vec2 q=p+d*uStep;return structure(descriptor(a,p),descriptor(b,q))+.5*(1.-inside(q));}\nfloat cost(vec2 d){return .5*tap(vUV,d)+.25*tap(vUV+vec2(uLevelStep.x,0.),d)+.25*tap(vUV+vec2(0.,uLevelStep.y),d);}\nfloat score(vec2 d){return cost(d)+.0005*length(d);}\nvoid candidate(vec2 d,inout vec2 best,inout float s){d=clamp(d,vec2(-29.),vec2(29.));float k=score(d);if(k<s){s=k;best=d;}}\nfloat subpixel(float l,float c,float r){float den=l+r-2.*c;return den>.003?clamp(.5*(l-r)/den,-.5,.5):0.;}\nvoid main(){vec4 c=descriptor(a,vUV);float guide=.01+.99*c.a;\nif(c.r<.002){fgColor=pack(vec2(0.),0.,guide);return;}\nif(uSceneValid>.5&&textureLod(scene,vec2(.5),0.).r>.5){fgColor=pack(vec2(0.),0.,guide);return;}\nvec2 stride=uLevelStep/uStep;float zero=cost(vec2(0.));vec2 best=vec2(0.);float s=zero;\nfloat strength=length(c.rg-vec2(.5));\nif(zero<.008){fgColor=pack(best,strength>.025?1.:0.,guide);return;}\nvec2 start=vec2(0.);\nif(uSeeded>.5){start=round(unpack(textureLod(seed,vUV,0.).rg)/stride)*stride;candidate(start,best,s);}\nint radius=uSeeded>.5?1:2;\nfor(int j=-2;j<=2;j++)for(int i=-2;i<=2;i++){if(abs(i)>radius||abs(j)>radius||(i==0&&j==0))continue;candidate(start+vec2(float(i),float(j))*stride,best,s);}\nif(uFine>.5&&cost(best)>.012){\nvec2 prior=best;\nfor(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++){if(i==0&&j==0)continue;candidate(vec2(float(i),float(j))*stride*4.,best,s);}\nif(length(best-prior)>.1&&cost(best)>.012){vec2 center=best;for(int j=-1;j<=1;j++)for(int i=-1;i<=1;i++){if(i==0&&j==0)continue;candidate(center+vec2(float(i),float(j))*stride,best,s);}}}\nfloat fit=cost(best);float gain=smoothstep(.02,.35,(zero-fit)/max(zero,.02));float confidence=(1.-smoothstep(.10,.40,fit))*gain;\nif(uFine>.5&&length(best)>.1&&confidence>.2){vec2 x=vec2(stride.x,0.),y=vec2(0.,stride.y);\nvec2 sub=vec2(subpixel(cost(best-x),fit,cost(best+x)),subpixel(cost(best-y),fit,cost(best+y)));\nbest=clamp(best+sub*stride,vec2(-29.),vec2(29.));}\nfgColor=pack(best,confidence,guide);}";
    static final String SMOOTH_ES3="#version 300 es\nprecision mediump float;precision mediump int;in highp vec2 vUV;out vec4 fgColor;\nuniform highp sampler2D field;uniform highp vec2 uStep,uMotionPixels;\nvec2 decode(vec2 p){return (p*255.-128.)*.25;}\nvoid main(){vec4 c=textureLod(field,vUV,0.);if(c.b<=.001){fgColor=c;return;}vec2 d=decode(c.rg),sum=d;float weights=1.;\nhighp vec2 peerSum=vec2(0.);highp float peerSq=0.,peerWeight=0.;int peers=0;\nfor(int y=-1;y<=1;y++)for(int x=-1;x<=1;x++){if(x==0&&y==0)continue;\nvec4 n=textureLod(field,vUV+vec2(float(x),float(y))*uStep,0.);vec2 v=decode(n.rg);\nfloat support=n.b*(1.-smoothstep(.025,.12,abs(n.a-c.a)));highp vec2 pixels=v*uMotionPixels;\npeerSum+=support*pixels;peerSq+=support*dot(pixels,pixels);peerWeight+=support;if(support>.15)peers++;\nfloat w=support*(1.-smoothstep(.5,2.,length(v-d)));sum+=w*v;weights+=w;}vec2 v=sum/weights;\nif(peers>=4&&peerWeight>=1.5){highp vec2 mean=peerSum/peerWeight;highp float variance=max(0.,peerSq/peerWeight-dot(mean,mean));if(variance<=4.&&length(d*uMotionPixels-mean)>2.)v=mean/uMotionPixels;}\nfgColor=vec4((v*4.+128.)/255.,c.ba);}";
    static final String SCENE_ES3="#version 300 es\nprecision mediump float;precision mediump int;in highp vec2 vUV;out vec4 fgColor;\nuniform highp sampler2D a,b;\n\nvec4 descriptor(highp sampler2D t,highp vec2 p){ivec2 n=textureSize(t,0);ivec2 q=clamp(ivec2(floor(p*vec2(n))),ivec2(0),n-1);return texelFetch(t,q,0);}\nfloat hamming(float a,float b){int x=int(floor(a*255.+.5))^int(floor(b*255.+.5));int n=0;for(int k=0;k<8;k++)n+=(x>>k)&1;return float(n)*.125;}\nfloat structure(vec4 a,vec4 b){bool flatA=a.r<.002,flatB=b.r<.002;if(flatA||flatB)return flatA==flatB?0.:.5;return .55*dot(abs(a.rg-b.rg),vec2(.5))+.45*hamming(a.b,b.b);}\nfloat inside(highp vec2 p){return step(0.,p.x)*step(0.,p.y)*step(p.x,1.)*step(p.y,1.);}\n\nvoid main(){float cut=0.;for(int j=0;j<5;j++)for(int i=0;i<5;i++){highp vec2 p=(vec2(float(i),float(j))+1.)/6.;vec4 x=descriptor(a,p),y=descriptor(b,p);\nfloat l=abs(x.a-y.a),s=structure(x,y);cut+=step(.65,l)+ (1.-step(.65,l))*step(.24,l)*step(.32,s);}\nfgColor=vec4(step(19.,cut),0.,0.,1.);}";
    // Gradient/Census supplies motion confidence; synthesis does not re-test RGB exposure.
    // Final fields are linearly filtered. Each direction is projected once, with
    // reciprocal geometry checked at its matched endpoint. Local unreliable motion
    // fades to the latest original; only global cut/deadline fallback uses nearest.
    static final String SYNTH=
        "precision highp float;varying vec2 vUV;uniform highp sampler2D a,b,forwardFlow,backwardFlow,scene;uniform vec2 uStep,uOutputSize;uniform float uPhase,uFallback,uSceneValid;"+
        "vec2 decode(vec3 m){return (m.rg*255.-128.)*.25;}"+
        "float inside(vec2 p){return step(0.,p.x)*step(0.,p.y)*step(p.x,1.)*step(p.y,1.);}"+
        "float consistent(vec2 d,vec2 rev){float scale=max(length(d),length(rev));return 1.-smoothstep(.65+.09*scale,2.8+.23*scale,length(d+rev));}"+
        "float bounded(vec2 d){return 1.-smoothstep(24.,29.,max(abs(d.x),abs(d.y)));}"+
        "float trusted(vec3 m,vec2 p,vec2 match){return m.b*bounded(decode(m))*inside(p)*inside(match);}"+
        "float meta(float reason,float confidence,float weight){return (reason*32.+floor(clamp(confidence,0.,1.)*3.+.5)*8.+floor(clamp(weight,0.,1.)*7.+.5))/255.;}"+
        // Snap interpolated raster UV to the same pixel center as compute.
        "void main(){vec2 z=(floor(vUV*uOutputSize)+.5)/uOutputSize;float t=clamp(uPhase,0.,1.);"+
        "if(t<=.00001){gl_FragColor=vec4(texture2D(a,z).rgb,0.);return;}if(t>=.99999){gl_FragColor=vec4(texture2D(b,z).rgb,0.);return;}"+
        "if(uFallback>.5||(uSceneValid>.5&&texture2D(scene,vec2(.5)).r>.5)){gl_FragColor=vec4(t<.5?texture2D(a,z).rgb:texture2D(b,z).rgb,meta(3.,0.,0.));return;}"+
        "vec3 f=texture2D(forwardFlow,z).rgb,g=texture2D(backwardFlow,z).rgb;vec2 df=decode(f),dg=decode(g);"+
        "if(max(f.b,g.b)<=.08){gl_FragColor=vec4(texture2D(b,z).rgb,meta(3.,max(f.b,g.b),0.));return;}"+
        "vec2 pa=z-t*df*uStep,pb=z-(1.-t)*dg*uStep,matchB=pa+df*uStep,matchA=pb+dg*uStep;"+
        "float confA=trusted(f,pa,matchB),confB=trusted(g,pb,matchA);"+
        "vec3 rev=texture2D(backwardFlow,matchB).rgb,fwd=texture2D(forwardFlow,matchA).rgb;"+
        "float geoA=consistent(df,decode(rev)),geoB=consistent(dg,decode(fwd));"+
        "confA*=mix(1.,geoA,smoothstep(.15,.55,rev.b));confB*=mix(1.,geoB,smoothstep(.15,.55,fwd.b));"+
        "float wa=smoothstep(.08,.30,confA)*max(smoothstep(.25,.55,geoA),smoothstep(.40,.60,confA));"+
        "float wb=smoothstep(.08,.30,confB)*max(smoothstep(.25,.55,geoB),smoothstep(.40,.60,confB));"+
        "float confidence=max(confA,confB);"+
        "float pathError=max(length((matchB-pb)/uStep),length((matchA-pa)/uStep));"+
        "float agreement=consistent(df,dg)*(1.-smoothstep(.35,2.2,pathError));"+
        "float both=min(wa,wb)*smoothstep(.25,.55,agreement);"+
        "float onlyA=wa*max(1.-smoothstep(.10,.45,wb),smoothstep(.10,.30,confA-confB));"+
        "float onlyB=wb*max(1.-smoothstep(.10,.45,wa),smoothstep(.10,.30,confB-confA));"+
        "float weight=max(both,max(onlyA,onlyB))*smoothstep(.025,.15,max(length(df),length(dg)));"+
        "weight=smoothstep(0.25,0.75,weight);vec3 baseB=texture2D(b,z).rgb;"+
        "if(weight<=0.){gl_FragColor=vec4(baseB,meta(4.,confidence,0.));return;}"+
        "float aw=both*(1.-t)+onlyA,bw=both*t+onlyB;"+
        "vec3 ca=aw>0.?texture2D(a,pa).rgb:baseB,cb=bw>0.?texture2D(b,pb).rgb:baseB;"+
        "vec3 warped=(aw*ca+bw*cb)/max(aw+bw,.00001);"+
        "float reason=both>=max(onlyA,onlyB)?0.:(onlyA>=onlyB?1.:2.);"+
        "gl_FragColor=vec4(mix(baseB,warped,weight),meta(reason,confidence,weight));}";
}
