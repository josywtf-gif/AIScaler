package com.josywtf.aiscaler;

import android.content.SharedPreferences;
import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.os.SystemClock;
import android.view.Surface;
import java.nio.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

// GPU-only external texture pipeline. The latest producer buffer wins.
final class GameRenderer implements GLSurfaceView.Renderer {
    private int sourceWidth,sourceHeight;private boolean resizing;
    interface Listener {void surface(Surface surface);void frame(int source,int output,int generated);void generationError(String message);void upscaleError(String message);void error(String message);}
    private final GLSurfaceView view;private final SharedPreferences prefs;private final Listener listener;
    private final AtomicBoolean pending=new AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicInteger callbacks=new java.util.concurrent.atomic.AtomicInteger(),coalesced=new java.util.concurrent.atomic.AtomicInteger();
    private int captureEmpty,captureSlow,drawSlow,phaseAdjusts;private long maxRingCopy,maxPhaseAdjust,maxPresentSubmitGap,lastPresentSubmit,maxRenderSubmit,maxInit;private long phaseOffset,maxRebase,maxPlayoutLag;private int targetRebases;private final OriginalCadence.Clock sourceClock=new OriginalCadence.Clock();private final OriginalCadence.CadenceLock cadenceLock=new OriginalCadence.CadenceLock();private long captureArrival,maxClockError,maxCaptureToRender,clockSlewAbs;private int cadenceSwitches,precomputeDeferred,prepCpuBusy,prepDeadline,prepCaptureBusy,prepNewPulse;
    private final FloatBuffer quad=ByteBuffer.allocateDirect(16*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final float[] matrix=new float[16],cropTransform=new float[16];
    private final ContentCrop crop=new ContentCrop();private volatile android.graphics.RectF activeCrop=new android.graphics.RectF(0,0,1,1);private long nextCropProbe,cropSettleUntil;private boolean lastStretch;
    android.graphics.RectF sourceCrop(){return new android.graphics.RectF(activeCrop);}
    private volatile SurfaceTexture texture;private Surface surface;
    private final boolean rgbaInput;private volatile RgbaCapture rgbaCapture;private RgbaCapture retiredCapture;private long resizeWaitUntil;
    private int sourceTarget(){return rgbaInput?GLES20.GL_TEXTURE_2D:GLES11Ext.GL_TEXTURE_EXTERNAL_OES;}
    private void frameAvailable(){callbacks.incrementAndGet();if(pending.getAndSet(true))coalesced.incrementAndGet();if(FrameGeneration.mode(prefs)==0||generationFault)view.requestRender();}
    private void rgbaAvailable(android.media.ImageReader reader){RgbaCapture c=rgbaCapture;if(c!=null&&c.reader==reader)frameAvailable();}
    private RgbaCapture newRgbaCapture(int w,int h){return new RgbaCapture(w,h,true,this::rgbaAvailable);}
    private int inputTexture(){return rgbaInput&&rgbaCapture!=null?rgbaCapture.sourceTexture(tex):tex;}
    private boolean fsrActive,stagingAllocated;
    private int program,tex,imageUniform,position,uv,transform,cropUniform,quality,sat,step,post;private final AIUpscaler upscaler=new AIUpscaler();
    private final long[] drawFences=new long[8],drawFenceTimes=new long[8];private int drawFenceSamples,drawFenceDropped;private long drawFenceMax;private final long[] drawFenceObserved=new long[256];private int drawFenceObservedCount,diagnosticFrame;
    private long observedPercentile(double p){int n=Math.min(drawFenceObservedCount,drawFenceObserved.length);if(n==0)return 0;long[] a=java.util.Arrays.copyOf(drawFenceObserved,n);java.util.Arrays.sort(a);return a[(int)Math.ceil(p*n)-1]/1000;}
    private void pollDrawFences(boolean add){if(!es3)return;int free=-1;for(int i=0;i<drawFences.length;i++){long f=drawFences[i];if(f==0){if(free<0)free=i;continue;}int status=GLES30.glClientWaitSync(f,0,0);if(status==GLES30.GL_ALREADY_SIGNALED||status==GLES30.GL_CONDITION_SATISFIED||status==GLES30.GL_WAIT_FAILED){if(status!=GLES30.GL_WAIT_FAILED){drawFenceSamples++;long age=System.nanoTime()-drawFenceTimes[i];drawFenceMax=Math.max(drawFenceMax,age);drawFenceObserved[drawFenceObservedCount++%drawFenceObserved.length]=age;}else drawFenceDropped++;GLES30.glDeleteSync(f);drawFences[i]=0;if(free<0)free=i;}}if(add){if(free<0)drawFenceDropped++;else{drawFenceTimes[free]=System.nanoTime();drawFences[free]=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);if(drawFences[free]==0)drawFenceDropped++;}}}
    private void clearDrawFences(){for(int i=0;i<drawFences.length;i++){if(drawFences[i]!=0)GLES30.glDeleteSync(drawFences[i]);drawFences[i]=0;}}
    private boolean es3;private int spareTex;private long texFence,spareFence,texFenceAt,spareFenceAt;private int gpuBusy,gpuFenceSamples;private long gpuFenceMax;
    private boolean stagingReady(){if(!es3||!rgbaInput||spareTex==0)return true;if(spareFence==0)return true;int status=GLES30.glClientWaitSync(spareFence,0,0);if(status==GLES30.GL_ALREADY_SIGNALED||status==GLES30.GL_CONDITION_SATISFIED){GLES30.glDeleteSync(spareFence);spareFence=0;gpuFenceSamples++;gpuFenceMax=Math.max(gpuFenceMax,System.nanoTime()-spareFenceAt);return true;}if(status==GLES30.GL_WAIT_FAILED)throw new IllegalStateException("RGBA staging fence wait failed");gpuBusy++;return false;}
    private void swapStaging(){if(spareTex==0)return;int id=tex;tex=spareTex;spareTex=id;long f=texFence;texFence=spareFence;spareFence=f;long at=texFenceAt;texFenceAt=spareFenceAt;spareFenceAt=at;}
    private void clearStaging(){if(texFence!=0)GLES30.glDeleteSync(texFence);if(spareFence!=0)GLES30.glDeleteSync(spareFence);texFence=spareFence=0;}
    // The shared uploader has its own slots. Allocate the CPU fallback pair only on demand.
    private void ensureStaging(RgbaCapture capture){
        if(stagingAllocated)return;
        capture.allocateTexture(tex);allocateSpare(capture);stagingAllocated=true;
    }
    private void allocateSpare(RgbaCapture capture){if(!es3||!rgbaInput)return;if(spareTex==0){int[] ids=new int[1];GLES20.glGenTextures(1,ids,0);spareTex=ids[0];}GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,spareTex);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);capture.allocateTexture(spareTex);}
    private int outW=1,outH=1,count,outputCount,generatedCount;private long since,lastTimestamp;private boolean valid,first;
    private LiteInterpolator interpolation;private int lastMode,lastTarget;private long sourceId,lastOriginal=-1,submittedId=-1,submittedTimestamp=Long.MIN_VALUE,lastDirectSourceId=-1;private int lastDirectTexture;private float shownPhase;private long clockDue,slotInterval,timeAnchor,playbackDelay,presentationTarget;private double period=AIFrameGen.DEFAULT_PERIOD;
    private volatile long nextDue=Long.MAX_VALUE,nextAllowed,pulseTime;private long usedPulse;private volatile int displayCap=60;private volatile boolean generationFault;
    private boolean generationPaused,doubleCadence,gridStarted,recovering;private final OriginalCadence.GridPhase sourceGrid=new OriginalCadence.GridPhase(),playoutGrid=new OriginalCadence.GridPhase();private final OriginalCadence.SourceTimeline sourceTimeline=new OriginalCadence.SourceTimeline();private long logicalTimestamp,maxTimelineAdjustment,recoveryUntil;private final GpuDiagnostics gpuDiagnostics=new GpuDiagnostics();private int drainedFrames,recoveryFrames;private long lastGrid,phaseDrift;
    private final long[] sourceIntervals=new long[AIFrameGen.RATE_WINDOW];private int intervalCount,intervalIndex;private long intervalSum;
    private double sourcePeriod=AIFrameGen.DEFAULT_PERIOD;
    private void clearIntervals(){intervalCount=intervalIndex=0;intervalSum=0;sourcePeriod=AIFrameGen.DEFAULT_PERIOD;}
    private void observeInterval(long delta){if(delta<AIFrameGen.RATE_MIN_INTERVAL||delta>AIFrameGen.RATE_MAX_INTERVAL){clearIntervals();return;}if(intervalCount==sourceIntervals.length)intervalSum-=sourceIntervals[intervalIndex];else intervalCount++;sourceIntervals[intervalIndex]=delta;intervalSum+=delta;intervalIndex=(intervalIndex+1)%sourceIntervals.length;sourcePeriod=intervalSum/(double)intervalCount;}
    private volatile SessionLog log;private int displaySlots,gaps,skipped,redraws,probes,sourceWins,lateSlots,historyResets,repeatSlots,originalSlots;private long maxGap,maxCapture,maxMotion,maxDraw,maxCrop,lastDraw,maxOutputGap,lastOutput,pairGap=AIFrameGen.DEFAULT_PERIOD,maxPulseDelay;
    void sessionLog(SessionLog value){log=value;}
    private void event(String message){SessionLog v=log;if(v!=null)v.event(message);}
    boolean needsPulse(long frameTime){
        if(!pending.get()&&frameTime+AIFrameGen.PULSE_TOLERANCE<nextDue)return false;
        pulseTime=frameTime;return true;
    }
    // These are GL-thread events, before pausing and after resuming GLSurfaceView.
    void pauseGeneration(){event("pause");generationPaused=true;resetGeneration();}
    void resumeGeneration(){event("resume");generationPaused=false;nextAllowed=0;view.requestRender();}
    private void resetGeneration(){
        cadenceLock.reset();sourceClock.reset(0);sourceGrid.reset();playoutGrid.reset();sourceTimeline.reset();recovering=false;recoveryUntil=0;
        if(interpolation!=null){interpolation.release();interpolation=null;}
        upscaler.invalidate();lastDirectSourceId=-1;
        doubleCadence=false;gridStarted=false;lastGrid=phaseDrift=0;phaseOffset=0;shownPhase=0f;clockDue=slotInterval=0;timeAnchor=playbackDelay=presentationTarget=0;submittedId=-1;submittedTimestamp=Long.MIN_VALUE;
        nextDue=Long.MAX_VALUE;nextAllowed=0;
    }
    void displayCap(int cap){displayCap=Math.max(1,cap);}
    private static final String VERTEX="attribute vec2 aPos; attribute vec2 aUV; varying vec2 vUV; void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    static final String FRAGMENT=
        "#extension GL_OES_EGL_image_external : require\n"+
        "precision highp float; varying vec2 vUV; uniform highp samplerExternalOES image; uniform mat4 uMatrix,uCrop; uniform vec2 uStep; uniform float uQuality,uSat;"+
        "vec3 qualitySample(vec2 p){vec2 z=(uMatrix*vec4(p,0.,1.)).xy;return texture2D(image,z).rgb;}"+
        ImageQuality.SHADER+
        "void main(){vec2 p=(uCrop*vec4(vUV,0.,1.)).xy;vec3 c=qualitySample(p);if(uQuality<=0.&&abs(uSat-1.)<.0001){gl_FragColor=vec4(c,1.);return;}gl_FragColor=vec4(enhance(c,c,p,uStep,uQuality,uSat),1.);}";
    GameRenderer(GLSurfaceView v,SharedPreferences p,int width,int height,Listener l){sourceWidth=width;sourceHeight=height;view=v;prefs=p;listener=l;rgbaInput=true;quad.put(new float[]{-1,-1,0,0, 1,-1,1,0, -1,1,0,1, 1,1,1,1}).position(0);}
    @Override public void onSurfaceCreated(GL10 unused,EGLConfig config){
        try{
            release();resizing=false;valid=false;first=false;generationFault=false;resetTiming();
            String glVersion=GLES20.glGetString(GLES20.GL_VERSION);es3=glVersion!=null&&glVersion.startsWith("OpenGL ES 3");event("gl_version="+glVersion);program=link(VERTEX,PostProcess.quality(rgbaInput?RgbaCapture.sampler2D(FRAGMENT):FRAGMENT));
            int[] bits=new int[4];GLES20.glGetIntegerv(GLES20.GL_RED_BITS,bits,0);GLES20.glGetIntegerv(GLES20.GL_GREEN_BITS,bits,1);GLES20.glGetIntegerv(GLES20.GL_BLUE_BITS,bits,2);GLES20.glGetIntegerv(GLES20.GL_ALPHA_BITS,bits,3);event("egl rgba="+java.util.Arrays.toString(bits)+" renderer="+GLES20.glGetString(GLES20.GL_RENDERER));
            imageUniform=uniform("image");position=GLES20.glGetAttribLocation(program,"aPos");uv=GLES20.glGetAttribLocation(program,"aUV");transform=uniform("uMatrix");cropUniform=uniform("uCrop");quality=uniform("uQuality");sat=uniform("uSat");step=uniform("uStep");post=uniform("uPost");
            int[] ids=new int[1];GLES20.glGenTextures(1,ids,0);tex=ids[0];int target=sourceTarget();GLES20.glBindTexture(target,tex);
            GLES20.glTexParameteri(target,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(target,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(target,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);GLES20.glTexParameteri(target,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
            if(rgbaInput){
                rgbaCapture=newRgbaCapture(sourceWidth,sourceHeight);
                surface=rgbaCapture.surface();if(es3)rgbaCapture.startAsync(this::rgbaAvailable);else ensureStaging(rgbaCapture);
            }else{
                texture=new SurfaceTexture(tex);texture.setDefaultBufferSize(sourceWidth,sourceHeight);texture.setOnFrameAvailableListener(t->{if(t==texture)frameAvailable();});
                surface=new Surface(texture);
            }
            // Compile shaders and allocate the bounded ring before starting the producer.
            if(!generationPaused&&FrameGeneration.mode(prefs)>0){long init=System.nanoTime();try{interpolation=new LiteInterpolator(sourceWidth,sourceHeight,rgbaInput);lastMode=FrameGeneration.mode(prefs);lastTarget=FrameGeneration.cap(lastMode,displayCap);event("fg_warmup=ok mode="+lastMode+" cap="+lastTarget);}catch(RuntimeException|LinkageError failure){generationFault=true;event("fg_warmup=failed "+failure);listener.generationError(failure.toString());}finally{maxInit=Math.max(maxInit,System.nanoTime()-init);}}
            valid=true;event("capture_backend="+(rgbaInput?"rgba_reader":"surface_texture"));listener.surface(surface);
        }catch(RuntimeException e){listener.error("OpenGL: "+e.getMessage());}
    }
    @Override public void onSurfaceChanged(GL10 gl,int width,int height){outW=width;outH=height;}
    @Override public void onDrawFrame(GL10 gl){
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glDisable(GLES20.GL_DITHER);GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glColorMask(true,true,true,true);GLES20.glViewport(0,0,outW,outH);GLES20.glClearColor(0,0,0,1);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        if(!valid||(rgbaInput?rgbaCapture==null:texture==null)||resizing)return;
        gpuDiagnostics.beginFrame(log!=null&&es3);
        try{
            long now=System.nanoTime();long pulse=pulseTime;boolean newPulse=pulse>usedPulse;long tick=newPulse?pulse:now;if(newPulse){usedPulse=pulse;maxPulseDelay=Math.max(maxPulseDelay,now-pulse);}boolean fresh=false,sourceUpdated=false;long oldTimestamp=lastTimestamp;
            int grade=PostProcess.normalize(prefs.getInt(PostProcess.KEY,0));int requested=FrameGeneration.mode(prefs);if(requested==0)generationFault=false;
            int mode=generationFault||generationPaused?0:requested;boolean fsr=AIRenderScale.enabled(prefs);
            if(fsr!=fsrActive){
                if(fsr)upscaler.diagnostics(gpuDiagnostics);else upscaler.release();
                fsrActive=fsr;
            }
            int cap=FrameGeneration.cap(mode,displayCap);
            if(mode!=lastMode){
                resetGeneration();lastMode=mode;lastTarget=cap;event("mode="+mode+" cap="+cap+" display="+displayCap);
            }else if(cap!=lastTarget){
                // Refresh-rate changes must not destroy the live frame ring or rewind playout.
                lastTarget=cap;clockDue=0;gridStarted=false;lastGrid=0;nextAllowed=0;cadenceLock.reset();playoutGrid.reset();doubleCadence=false;phaseOffset=0;event("display cap="+cap);
            }
            nextDue=Long.MAX_VALUE;
            if(mode==0)nextAllowed=0;
            // Unscheduled UI redraws must not overwrite an original still being displayed.
            // Consume the wake before checking readiness; a concurrent callback must not be erased.
            if(rgbaInput)pending.getAndSet(false);
            boolean captureDue=!rgbaInput||rgbaCapture.captureReady()&&(!rgbaCapture.synchronous()||stagingReady()); // Never wait for a busy upload texture.
            if(captureDue&&(rgbaInput||pending.getAndSet(false))){
                long ts;
                if(rgbaInput){long start=System.nanoTime();if(rgbaCapture.synchronous()){ensureStaging(rgbaCapture);ts=rgbaCapture.uploadLatest(spareTex!=0?spareTex:tex,matrix);if(ts!=Long.MIN_VALUE){swapStaging();rgbaCapture.synchronousFrame();}}else ts=rgbaCapture.acquireAsync(matrix);long duration=System.nanoTime()-start;maxCapture=Math.max(maxCapture,duration);if(duration>16_666_667L)captureSlow++;}
                else{texture.updateTexImage();texture.getTransformMatrix(matrix);ts=texture.getTimestamp();}
                if(ts==Long.MIN_VALUE)captureEmpty++;if(rgbaInput&&rgbaCapture.captureReady())pending.set(true);
                sourceUpdated=ts!=Long.MIN_VALUE;fresh=acceptSource(ts,now);
            }
            if(!first){
                if(resizeWaitUntil!=0&&now>=resizeWaitUntil){resizeWaitUntil=0;event("resize waiting for first frame "+sourceWidth+"x"+sourceHeight+(rgbaCapture==null?"":rgbaCapture.takeStats()));}
                return;
            }
            boolean stretch=prefs.getBoolean("stretch",true);
            if(!stretch){if(lastStretch){crop.reset();activeCrop=new android.graphics.RectF(0,0,1,1);nextCropProbe=cropSettleUntil=0;}}
            else if(crop.pending()||now>=nextCropProbe&&(fresh||!lastStretch||crop.confirming())){
                if(cropSettleUntil==0)cropSettleUntil=now+5_000_000_000L;
                boolean wasPending=crop.pending();
                long cropStart=System.nanoTime();android.graphics.RectF previousCrop=activeCrop;activeCrop=crop.sample(wasPending?0:inputTexture(),matrix,rgbaInput,es3);maxCrop=Math.max(maxCrop,System.nanoTime()-cropStart);
                if(!activeCrop.equals(previousCrop))event("content crop="+activeCrop.toShortString()+" effective_src="+Math.round(sourceWidth*activeCrop.width())+"x"+Math.round(sourceHeight*activeCrop.height()));
                if(crop.pending()){
                    // On ES3 never wait for the probe on the render thread.
                    if(mode==0)view.postDelayed(view::requestRender,50);
                }else{
                    probes++;
                    // Games can publish their inset only after the display resize settles.
                    // Keep the low-rate asynchronous probe alive with FG enabled as well.
                    nextCropProbe=now+(crop.confirming()||now<cropSettleUntil?750_000_000L:6_000_000_000L);
                    if(crop.confirming()&&mode==0)view.postDelayed(view::requestRender,800);
                }
            }
            lastStretch=stretch;
            // Crop is applied only at presentation; never recreate a Vulkan context for a border change.
            android.graphics.RectF c=activeCrop;
            android.opengl.Matrix.setIdentityM(cropTransform,0);
            cropTransform[0]=c.width();cropTransform[5]=c.height();cropTransform[12]=c.left;cropTransform[13]=1f-c.bottom;
            android.graphics.Rect r=fit(outW,outH,sourceWidth,sourceHeight,stretch);
            // Keep one output pipeline in FG mode even when source FPS meets the cap.
            // Pair selection bypasses synthesis without switching to a newer live texture.
            if(mode>0){
                try{
                    if(interpolation==null){long init=System.nanoTime();interpolation=new LiteInterpolator(sourceWidth,sourceHeight,rgbaInput);maxInit=Math.max(maxInit,System.nanoTime()-init);}
                    // Capture and presentation have independent clocks; a bounded
                    // four-frame ring holds only recent producer images.
                    interpolation.diagnostics(gpuDiagnostics);
                    for(int drain=0;drain<2;drain++){
                    if(sourceId!=submittedId){
                        if(submittedTimestamp!=Long.MIN_VALUE){
                            long gap=lastTimestamp-submittedTimestamp;
                            if(gap<=0||gap>AIFrameGen.HISTORY_MIN_GAP){
                                interpolation.reset();historyResets++;recovering=true;sourceGrid.reset();playoutGrid.reset();sourceTimeline.reset();event("history reset gap_ns="+gap);
                                submittedTimestamp=Long.MIN_VALUE;clockDue=0;
                            }else pairGap=gap;
                        }
                        slotInterval=1_000_000_000L/cap;
                        // Enabled generation always targets the display-capped 60Hz grid.
                        sourceGrid.observe(lastTimestamp,slotInterval);
                        boolean wasLocked=doubleCadence;doubleCadence=cadenceLock.update(sourcePeriod,slotInterval,intervalCount);
                        if(wasLocked!=doubleCadence){cadenceSwitches++;event("cadence lock="+doubleCadence+" ratio="+sourcePeriod/slotInterval);}
                        long desiredDelay=OriginalCadence.liveDelay(sourcePeriod,slotInterval,doubleCadence);
                        if(submittedTimestamp==Long.MIN_VALUE){
                            timeAnchor=captureArrival-lastTimestamp;sourceClock.reset(timeAnchor);cadenceLock.reset();doubleCadence=false;playbackDelay=desiredDelay;phaseOffset=0;phaseDrift=0;gridStarted=false;lastGrid=0;
                            presentationTarget=lastTimestamp;
                            clockDue=recovering?tick:tick+playbackDelay;if(recovering){recoveryFrames++;recoveryUntil=tick+playbackDelay;recovering=false;}else recoveryUntil=0;
                            event("uniform playout delay_us="+playbackDelay/1000);
                        }else{
                            long previous=timeAnchor;timeAnchor=sourceClock.observe(captureArrival,lastTimestamp,slotInterval);
                            long adjust=timeAnchor-previous;phaseDrift+=adjust;clockSlewAbs+=Math.abs(adjust);
                            maxClockError=Math.max(maxClockError,Math.abs(sourceClock.error));
                            if(adjust!=0){phaseAdjusts++;maxPhaseAdjust=Math.max(maxPhaseAdjust,Math.abs(adjust));}
                            if(intervalCount>=12)playbackDelay=OriginalCadence.slewDelay(playbackDelay,desiredDelay,slotInterval);
                        }
                        logicalTimestamp=sourceTimeline.accept(lastTimestamp,sourcePeriod,slotInterval,intervalCount>=8);playoutGrid.observe(logicalTimestamp,slotInterval);maxTimelineAdjustment=Math.max(maxTimelineAdjustment,Math.abs(sourceTimeline.adjustment));
                        long t=System.nanoTime();interpolation.capture(inputTexture(),matrix,logicalTimestamp,lastTimestamp,fsr||!(intervalCount>=4&&OriginalCadence.nativeRate(sourcePeriod,slotInterval)));maxRingCopy=Math.max(maxRingCopy,System.nanoTime()-t);
                        submittedId=sourceId;submittedTimestamp=lastTimestamp;lastOriginal=sourceId;
                    }
                    if(rgbaInput&&rgbaCapture!=null)rgbaCapture.sealSource();
                    if(newPulse||drain!=0||!rgbaInput||rgbaCapture.synchronous()||!rgbaCapture.captureReady()||System.nanoTime()-now>4_000_000L)break;
                    long extra=rgbaCapture.acquireAsync(matrix);sourceUpdated|=extra!=Long.MIN_VALUE;if(!acceptSource(extra,now))break;fresh=true;drainedFrames++;pending.set(rgbaCapture.captureReady());
                    }
                    if(rgbaInput&&rgbaCapture!=null)rgbaCapture.sealSource();
                    if(clockDue==0)clockDue=tick;
                    boolean fullRate=cap==displayCap&&slotInterval<=1_000_000_000L/displayCap+500_000L;
                    boolean scheduled=newPulse&&(fullRate&&gridStarted||tick+AIFrameGen.PULSE_TOLERANCE>=clockDue);
                    long target=presentationTarget;
                    if(scheduled){
                        long missed=fullRate&&gridStarted?OriginalCadence.vsyncMissed(lastGrid,tick,slotInterval):OriginalCadence.missedSlots(clockDue,tick,slotInterval);
                        lateSlots+=missed;
                        long grid=fullRate?tick:clockDue+missed*slotInterval;
                        lastGrid=grid;gridStarted=true;
                        long baseTarget=grid-timeAnchor-playbackDelay;
                        if(presentationTarget!=0&&missed==0&&recoveryUntil==0)baseTarget=OriginalCadence.boundedAdvance(presentationTarget-phaseOffset,baseTarget,slotInterval);
                        // Align stable 30fps originals/midpoints to the logical grid, never to a previously selected image.
                        // Fractional rates retain an exact uniform output timeline.
                        long desiredOffset=doubleCadence?playoutGrid.offset(baseTarget,phaseOffset,slotInterval):0;
                        long slew=slotInterval/96;
                        phaseOffset+=Math.max(-slew,Math.min(slew,desiredOffset-phaseOffset));
                        target=baseTarget+phaseOffset;
                        long bounded=OriginalCadence.uniformTarget(target,interpolation.oldestTimestamp(),logicalTimestamp,playbackDelay,slotInterval);
                        if(tick<recoveryUntil){target=OriginalCadence.recoveryTarget(target,interpolation.oldestTimestamp(),tick,recoveryUntil);bounded=target;}
                        else if(recoveryUntil!=0){recoveryUntil=0;event("recovery buffer restored");}
                        if(bounded!=target&&Math.abs(bounded-target)<=slotInterval/8){target=bounded;}else if(bounded!=target&&fresh&&bounded>presentationTarget){targetRebases++;maxRebase=Math.max(maxRebase,Math.abs(bounded-target));timeAnchor=grid-playbackDelay-bounded;sourceClock.reset(timeAnchor);phaseOffset=0;target=bounded;}
                        maxPlayoutLag=Math.max(maxPlayoutLag,logicalTimestamp-target);
                        presentationTarget=target;
                    }else redraws++;
                    // VSync controls presentation, source timing only bounds the phase.
                    boolean nativeRate=intervalCount>=4&&OriginalCadence.nativeRate(sourcePeriod,slotInterval);
                    long maxPair=OriginalCadence.pairLimit(sourcePeriod,slotInterval,doubleCadence);
                    boolean gridAligned=!doubleCadence&&!nativeRate&&sourceGrid.aligned();
                    shownPhase=interpolation.select(target,slotInterval,scheduled,maxPair,doubleCadence,nativeRate,gridAligned);
                    if(scheduled){
                        clockDue=fullRate?tick+slotInterval:OriginalCadence.nextDue(clockDue,tick,slotInterval);
                    }
                    nextDue=clockDue;nextAllowed=clockDue;
                    if(shownPhase>0f)pairGap=interpolation.pairGap();
                    sourceWins+=interpolation.takeDroppedOriginals();skipped+=interpolation.takeSkippedSynthesis();
                    if(shownPhase>0f){
                        long t=System.nanoTime();interpolation.estimate();maxMotion=Math.max(maxMotion,System.nanoTime()-t);
                    }
                    GLES20.glViewport(r.left,outH-r.bottom,r.width(),r.height());
                    long renderStart=System.nanoTime();interpolation.render(shownPhase,cropTransform,ImageQuality.amount(prefs),ImageQuality.saturation(prefs),grade,r.left,outH-r.bottom,r.width(),r.height(),fsr?upscaler:null);if(fsr)reportUpscaleFailure();
                    long submitted=System.nanoTime();maxRenderSubmit=Math.max(maxRenderSubmit,submitted-renderStart);
                    if(scheduled){
                        if(lastPresentSubmit!=0)maxPresentSubmitGap=Math.max(maxPresentSubmitGap,submitted-lastPresentSubmit);lastPresentSubmit=submitted;
                        displaySlots++;boolean generated=shownPhase>0f&&!interpolation.staticPair();
                        if(interpolation.changed()){
                            markOutput(now,mode,cap);if(generated)generatedCount++;else originalSlots++;
                        }else {repeatSlots++;if(log!=null&&repeatSlots==1)event("frame_hold target_us="+target/1000+" latest_us="+logicalTimestamp/1000+" capture_age_us="+(now-captureArrival)/1000+" missed="+lateSlots+" fresh="+fresh);}
                        gpuDiagnostics.noteOutput(interpolation.changed()?(generated?2:1):3);
                        interpolation.presented(shownPhase);
                    }
                    if(es3&&!nativeRate&&((scheduled&&shownPhase==0f)||(!scheduled&&fresh))){
                        long prep=System.nanoTime();
                        long budget=scheduled&&fullRate?OriginalCadence.preparationBudget(tick,prep,slotInterval):Math.max(0,clockDue-prep);
                        if(prep-now>=slotInterval/4){precomputeDeferred++;prepCpuBusy++;}
                        else if(budget<slotInterval/3){precomputeDeferred++;prepDeadline++;}
                        else if(pulseTime>tick){precomputeDeferred++;prepNewPulse++;}
                        else if(rgbaInput&&rgbaCapture!=null&&rgbaCapture.captureReady()){precomputeDeferred++;prepCaptureBusy++;}
                        else{interpolation.prepareNext(target+slotInterval,slotInterval,maxPair,doubleCadence,false,gridAligned);maxMotion=Math.max(maxMotion,System.nanoTime()-prep);}
                    }
                    if(scheduled)interpolation.sampleContent(log!=null&&es3,shownPhase);
                    nextAllowed=clockDue;finishDraw(now);report();return;
                }catch(RuntimeException|LinkageError e){
                    event("generation error "+e);generationFault=true;if(interpolation!=null){interpolation.release();interpolation=null;}
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);nextDue=Long.MAX_VALUE;nextAllowed=0;listener.generationError(e.toString());
                }
            }
            
            if(sourceId!=lastOriginal){lastOriginal=sourceId;markOutput(now,mode,cap);originalSlots++;}
            int directTexture=inputTexture();boolean retainedSource=!sourceUpdated&&lastDirectSourceId==sourceId&&lastDirectTexture==directTexture;lastDirectSourceId=sourceId;lastDirectTexture=directTexture;
            if(fsr&&upscaler.render(directTexture,sourceTarget(),sourceWidth,sourceHeight,matrix,cropTransform,ImageQuality.amount(prefs),ImageQuality.saturation(prefs),grade,r.left,outH-r.bottom,r.width(),r.height(),retainedSource)){finishDraw(now);report();return;}if(fsr)reportUpscaleFailure();
            GLES20.glViewport(r.left,outH-r.bottom,r.width(),r.height());GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(sourceTarget(),directTexture);GLES20.glUniform1i(imageUniform,0);
            GLES20.glUniformMatrix4fv(transform,1,false,matrix,0);GLES20.glUniformMatrix4fv(cropUniform,1,false,cropTransform,0);GLES20.glUniform2f(step,1f/sourceWidth,1f/sourceHeight);
            GLES20.glUniform1f(quality,ImageQuality.amount(prefs));GLES20.glUniform1f(sat,ImageQuality.saturation(prefs));GLES20.glUniform1f(post,grade);
            quad.position(0);GLES20.glEnableVertexAttribArray(position);GLES20.glVertexAttribPointer(position,2,GLES20.GL_FLOAT,false,16,quad);
            quad.position(2);GLES20.glEnableVertexAttribArray(uv);GLES20.glVertexAttribPointer(uv,2,GLES20.GL_FLOAT,false,16,quad);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);GLES20.glDisableVertexAttribArray(position);GLES20.glDisableVertexAttribArray(uv);finishDraw(now);report();
        }catch(RuntimeException e){event("render error "+e);valid=false;listener.error("GPU: "+e.getMessage());}finally{
            gpuDiagnostics.endFrame();
            // WHEN_DIRTY consumes one render request, not one request per ready image.
            // A coalesced callback or busy staging fence must not strand the mailbox.
            RgbaCapture capture=rgbaCapture;
            if(valid&&!resizing&&capture!=null&&capture.captureReady()){
                pending.set(true);
                if(FrameGeneration.mode(prefs)==0||generationFault){
                    if(capture.synchronous())view.postDelayed(view::requestRender,4);
                    else view.requestRender();
                }
            }
        }
    }
    private void reportUpscaleFailure(){String failure=upscaler.takeFailure();if(failure!=null){event("fsr_error="+failure);listener.upscaleError(failure);}}
    private boolean acceptSource(long ts,long now){
        if(ts==Long.MIN_VALUE||ts==lastTimestamp)return false;
        long old=lastTimestamp;if(!first)event("source transform="+java.util.Arrays.toString(matrix));
        lastTimestamp=ts;sourceId++;count++;captureArrival=rgbaInput?rgbaCapture.captureArrival():now;if(captureArrival<=0||captureArrival>System.nanoTime())captureArrival=now;maxCaptureToRender=Math.max(maxCaptureToRender,Math.max(0,System.nanoTime()-captureArrival));
        if(first){long delta=ts-old;maxGap=Math.max(maxGap,delta);if(delta>period*1.65)gaps++;
            if(delta<=0||delta>AIFrameGen.HISTORY_MIN_GAP){if(delta<=0)clearIntervals();if(interpolation!=null){interpolation.reset();historyResets++;event("history reset capture_gap_ns="+delta);}clockDue=0;submittedTimestamp=Long.MIN_VALUE;submittedId=-1;recovering=true;sourceGrid.reset();playoutGrid.reset();sourceTimeline.reset();}
            else{observeInterval(delta);if(delta>=6_000_000L){double weight=(delta>period*1.5||delta<period*.65)?.055:.18;period=period*(1.-weight)+delta*weight;}}
        }else{first=true;resizeWaitUntil=0;if(retiredCapture!=null){event("resize first frame "+sourceWidth+"x"+sourceHeight);retiredCapture.close();retiredCapture=null;}listener.frame(0,0,0);}
        return true;
    }
    private void markOutput(long now,int mode,int cap){outputCount++;if(lastOutput!=0)maxOutputGap=Math.max(maxOutputGap,now-lastOutput);lastOutput=now;nextAllowed=mode>0&&displayCap>cap?now+1_000_000_000L/cap:0;}
    private void finishDraw(long start){if(rgbaInput&&rgbaCapture!=null)rgbaCapture.sealSource();if(log!=null)pollDrawFences(++diagnosticFrame%8==0);else if(diagnosticFrame!=0){clearDrawFences();diagnosticFrame=0;}if(es3&&rgbaInput&&spareTex!=0&&rgbaCapture!=null&&rgbaCapture.synchronous()){if(texFence!=0)GLES30.glDeleteSync(texFence);texFence=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);texFenceAt=System.nanoTime();}long end=System.nanoTime();maxDraw=Math.max(maxDraw,end-start);if(end-start>16_666_667L)drawSlow++;lastDraw=end;}
    private void report(){
        long now=SystemClock.elapsedRealtime(),elapsed=now-since;
        if(elapsed>=1000){
            int in=Math.round(count*1000f/elapsed),out=Math.round(outputCount*1000f/elapsed),fg=Math.round(generatedCount*1000f/elapsed);
            listener.frame(in,out,fg);
            SessionLog v=log;if(v!=null)v.sample("in="+in+" out="+out+" fg="+fg+" backend=gpu capture="+(rgbaInput?"rgba_reader":"surface_texture")+" scheduled_fps="+Math.round(displaySlots*1000f/elapsed)+(interpolation==null?"":interpolation.takeSkipReasons()+interpolation.takeContentStats(elapsed,displaySlots))+" mode="+lastMode+" cap="+lastTarget+" quality="+ImageQuality.effectiveQuality(prefs)+" sat="+ImageQuality.effectiveSaturation(prefs)+" native_capture="+!AIRenderScale.enabled(prefs)+" stretch="+lastStretch+" crop="+activeCrop.toShortString()+" src="+sourceWidth+"x"+sourceHeight+" dst="+outW+"x"+outH+" period_us="+(long)(period/1000)+" output_gap_max_us="+maxOutputGap/1000+" gap_max_us="+maxGap/1000+" gaps="+gaps+" skipped_fg="+skipped+" source_wins="+sourceWins+" late_slots="+lateSlots+" history_resets="+historyResets+" source_period_us="+(long)(sourcePeriod/1000)+" ratio="+(slotInterval>0?sourcePeriod/slotInterval:0)+" double_cadence="+doubleCadence+" original_slots="+originalSlots+" repeat_slots="+repeatSlots+" playout_delay_us="+playbackDelay/1000+" pulse_delay_max_us="+maxPulseDelay/1000+" pair_gap_us="+pairGap/1000+" redraws="+redraws+" crop_probes="+probes+" crop_cpu_max_us="+maxCrop/1000+" capture_cpu_max_us="+maxCapture/1000+" motion_cpu_max_us="+maxMotion/1000+" draw_cpu_max_us="+maxDraw/1000+" capture_callbacks="+callbacks.getAndSet(0)+" coalesced_callbacks="+coalesced.getAndSet(0)+" capture_empty="+captureEmpty+" capture_over_16ms="+captureSlow+" draw_over_16ms="+drawSlow+" ring_copy_cpu_max_us="+maxRingCopy/1000+" render_submit_max_us="+maxRenderSubmit/1000+" submit_gap_max_us="+maxPresentSubmitGap/1000+" fg_init_cpu_max_us="+maxInit/1000+" phase_adjusts="+phaseAdjusts+" phase_adjust_max_us="+maxPhaseAdjust/1000+" pair_limit_us="+(slotInterval>0?OriginalCadence.pairLimit(sourcePeriod,slotInterval,doubleCadence)/1000:0)+" producer_drift_us="+phaseDrift/1000+" phase_offset_us="+phaseOffset/1000+" target_rebases="+targetRebases+" rebase_max_us="+maxRebase/1000+" playout_lag_max_us="+maxPlayoutLag/1000+" es3="+es3+" gpu_completion_samples="+drawFenceSamples+" gpu_completion_observed_max_us="+drawFenceMax/1000+" gpu_completion_observed_p50_us="+observedPercentile(.50)+" gpu_completion_observed_p95_us="+observedPercentile(.95)+" gpu_completion_observed_p99_us="+observedPercentile(.99)+" gpu_completion_dropped="+drawFenceDropped+" clock_error_us="+sourceClock.error/1000+" clock_error_max_us="+maxClockError/1000+" clock_slew_abs_us="+clockSlewAbs/1000+" capture_to_render_max_us="+maxCaptureToRender/1000+" cadence_switches="+cadenceSwitches+" precompute_deferred="+precomputeDeferred+" prep_cpu_busy="+prepCpuBusy+" prep_deadline="+prepDeadline+" prep_capture_busy="+prepCaptureBusy+" prep_new_pulse="+prepNewPulse+" timeline_adjust_max_us="+maxTimelineAdjustment/1000+" source_grid_aligned="+sourceGrid.aligned()+" capture_drain_extra="+drainedFrames+" recovery_immediate="+recoveryFrames+gpuDiagnostics.takeStats()+" staging_busy="+gpuBusy+" staging_fence_samples="+gpuFenceSamples+" staging_fence_age_max_us="+gpuFenceMax/1000+(rgbaCapture==null?"":rgbaCapture.takeStats())+" fsr="+AIRenderScale.enabled(prefs)+" fsr_scale="+AIRenderScale.mode(prefs)+" fsr_ratio="+AIRenderScale.ratio(AIRenderScale.mode(prefs))+upscaler.takeStats());
            count=outputCount=generatedCount=displaySlots=gaps=skipped=redraws=probes=sourceWins=lateSlots=historyResets=repeatSlots=originalSlots=0;maxGap=maxCapture=maxMotion=maxDraw=maxCrop=maxOutputGap=maxPulseDelay=0;captureEmpty=captureSlow=drawSlow=phaseAdjusts=0;maxRingCopy=maxPhaseAdjust=maxPresentSubmitGap=maxRenderSubmit=maxInit=maxRebase=maxPlayoutLag=0;targetRebases=gpuBusy=gpuFenceSamples=0;gpuFenceMax=drawFenceMax=0;drawFenceSamples=drawFenceDropped=drawFenceObservedCount=0;maxClockError=maxCaptureToRender=clockSlewAbs=0;cadenceSwitches=precomputeDeferred=prepCpuBusy=prepDeadline=prepCaptureBusy=prepNewPulse=drainedFrames=recoveryFrames=0;maxTimelineAdjustment=0;since=now;
        }
    }
    private void resetTiming(){upscaler.invalidate();lastDirectSourceId=-1;diagnosticFrame=0;sourceGrid.reset();playoutGrid.reset();sourceTimeline.reset();maxTimelineAdjustment=0;recovering=false;recoveryUntil=0;cadenceLock.reset();sourceClock.reset(0);captureArrival=0;gridStarted=false;lastGrid=phaseDrift=0;phaseOffset=0;lastPresentSubmit=0;clearIntervals();shownPhase=0f;lastOutput=0;pairGap=AIFrameGen.DEFAULT_PERIOD;clockDue=0;count=outputCount=generatedCount=displaySlots=0;doubleCadence=false;lastTimestamp=Long.MIN_VALUE;since=SystemClock.elapsedRealtime();lastOriginal=submittedId=-1;submittedTimestamp=Long.MIN_VALUE;sourceId=0;nextDue=Long.MAX_VALUE;nextAllowed=0;period=AIFrameGen.DEFAULT_PERIOD;lastMode=lastTarget=0;slotInterval=timeAnchor=playbackDelay=presentationTarget=0;}
    // GL-thread only. Keep the same SurfaceTexture and EGL context on normal rotation.
    Surface prepareResize(int w,int h){
        event("resize "+w+"x"+h);resizing=true;resizeWaitUntil=0;boolean changed=w!=sourceWidth||h!=sourceHeight;sourceWidth=w;sourceHeight=h;first=false;pending.set(false);crop.reset();activeCrop=new android.graphics.RectF(0,0,1,1);nextCropProbe=cropSettleUntil=0;
        if(interpolation!=null){interpolation.release();interpolation=null;}resetTiming();
        if(rgbaInput&&changed){
            RgbaCapture next=newRgbaCapture(w,h);
            try{clearStaging();stagingAllocated=false;if(!es3)ensureStaging(next);}catch(RuntimeException e){next.close();throw e;}
            if(retiredCapture!=null)retiredCapture.close();
            retiredCapture=rgbaCapture;rgbaCapture=next;surface=next.surface();if(es3)next.startAsync(this::rgbaAvailable);
        }else if(texture!=null)texture.setDefaultBufferSize(w,h);
        return surface;
    }
    void completeResize(){
        // Keep the previous consumer alive until the replacement delivers a frame.
        resizing=false;resizeWaitUntil=System.nanoTime()+1_000_000_000L;
        if(rgbaInput)pending.set(true);view.requestRender();
        if(log!=null)view.postDelayed(view::requestRender,1050);
    }
    static android.graphics.Rect fit(int width,int height,int sourceWidth,int sourceHeight,boolean stretch){
        if(stretch||width<=0||height<=0)return new android.graphics.Rect(0,0,width,height);
        float s=Math.min(width/(float)sourceWidth,height/(float)sourceHeight);int w=Math.round(sourceWidth*s),h=Math.round(sourceHeight*s);
        return new android.graphics.Rect((width-w)/2,(height-h)/2,(width-w)/2+w,(height-h)/2+h);
    }
    private int uniform(String name){return GLES20.glGetUniformLocation(program,name);}
    private static int shader(int type,String src){int id=GLES20.glCreateShader(type);GLES20.glShaderSource(id,src);GLES20.glCompileShader(id);int[] ok=new int[1];GLES20.glGetShaderiv(id,GLES20.GL_COMPILE_STATUS,ok,0);if(ok[0]==0){String msg=GLES20.glGetShaderInfoLog(id);GLES20.glDeleteShader(id);throw new IllegalStateException(msg);}return id;}
    static int link(String v,String f){int a=shader(GLES20.GL_VERTEX_SHADER,v),b=shader(GLES20.GL_FRAGMENT_SHADER,f),p=GLES20.glCreateProgram();GLES20.glAttachShader(p,a);GLES20.glAttachShader(p,b);GLES20.glLinkProgram(p);GLES20.glDeleteShader(a);GLES20.glDeleteShader(b);int[] ok=new int[1];GLES20.glGetProgramiv(p,GLES20.GL_LINK_STATUS,ok,0);if(ok[0]==0)throw new IllegalStateException(GLES20.glGetProgramInfoLog(p));return p;}
    void release(){stagingAllocated=fsrActive=false;upscaler.release();gpuDiagnostics.reset();crop.release();activeCrop=new android.graphics.RectF(0,0,1,1);nextCropProbe=cropSettleUntil=0;lastStretch=false;valid=false;resizeWaitUntil=0;pending.set(false);nextDue=Long.MAX_VALUE;nextAllowed=0;if(interpolation!=null){interpolation.release();interpolation=null;}if(rgbaCapture!=null){rgbaCapture.close();rgbaCapture=null;}if(retiredCapture!=null){retiredCapture.close();retiredCapture=null;}if(surface!=null){if(!rgbaInput)surface.release();surface=null;}if(texture!=null){texture.setOnFrameAvailableListener(null);texture.release();texture=null;}if(program!=0)GLES20.glDeleteProgram(program);clearStaging();clearDrawFences();if(tex!=0)GLES20.glDeleteTextures(1,new int[]{tex},0);if(spareTex!=0)GLES20.glDeleteTextures(1,new int[]{spareTex},0);program=0;tex=spareTex=0;}
}
