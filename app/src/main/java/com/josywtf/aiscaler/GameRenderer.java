package com.josywtf.aiscaler;

import android.content.SharedPreferences;
import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.os.SystemClock;
import android.view.Surface;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

// GPU-only external texture pipeline. The latest producer buffer wins.
final class GameRenderer implements GLSurfaceView.Renderer {
    private int sourceWidth,sourceHeight;private boolean resizing;
    interface Listener {void surface(Surface surface);void frame(int source,int output,int generated);void generationError(String message);void error(String message);}
    private final GLSurfaceView view;private final SharedPreferences prefs;private final Listener listener;
    private volatile ImageQuality.Settings settings;private ImageQuality.Settings frameSettings;
    private volatile long windowSize;
    private volatile boolean traceRequested;
    private SessionLog tracedLog;
    private long submissionId;
    private SessionLog frameLog;
    private long lastAutoCadence;
    private boolean tracing;
    private final FrameIntegrity integrity=new FrameIntegrity();
    private final EvidenceCapture evidence=new EvidenceCapture();
    void settingsChanged(){
        settings=new ImageQuality.Settings(prefs);
        traceRequested=DiagnosticLevel.pixels(SessionLog.level(prefs));
    }
    private void updateTrace(){
        SessionLog session=log;
        if(session!=tracedLog){
            tracedLog=session;lastAutoCadence=0;
            if(session!=null){
                session.event("diagnostic_start level="+session.level+" es3="+es3+" rgba_input="+rgbaInput+
                    " gl_vendor="+GLES20.glGetString(GLES20.GL_VENDOR)+" gl_renderer="+GLES20.glGetString(GLES20.GL_RENDERER)+
                    " gl_version="+GLES20.glGetString(GLES20.GL_VERSION)+" glsl="+GLES20.glGetString(GLES20.GL_SHADING_LANGUAGE_VERSION)+
                    " egl_vendor="+EGL14.eglQueryString(EGL14.eglGetCurrentDisplay(),EGL14.EGL_VENDOR)+" egl_version="+EGL14.eglQueryString(EGL14.eglGetCurrentDisplay(),EGL14.EGL_VERSION));
                if(DiagnosticLevel.frames(session.level))session.event("AUTO_TEST start visual_probe="+(DiagnosticLevel.pixels(session.level)&&es3)+" no_manual_marks=true");
                if(DiagnosticLevel.pixels(session.level))session.event("gpu_trace=continuous strip=64x8_center tiles=64x8 tile_order=bottom_up rgba_source_only="+rgbaInput);
            }
        }
        tracing=session!=null&&es3&&DiagnosticLevel.pixels(session.level);
        frameLog=session!=null&&DiagnosticLevel.frames(session.level)?session:null;
        if(rgbaCapture!=null)rgbaCapture.traceStrips=tracing;
        gpuDiagnostics.beginFrame(session,submissionId);
        evidence.begin(tracing?session:null);
    }
    void windowSize(int w,int h){windowSize=((long)w<<32)|(h&0xffffffffL);view.requestRender();}
    private final android.os.PowerManager power;private long nextThermalPoll;private final ThermalGuard thermal=new ThermalGuard();private int thermalQuery,thermalTick;private boolean thermalTimerChecked,thermalTimerSupported;
    private final AtomicBoolean pending=new AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicInteger callbacks=new java.util.concurrent.atomic.AtomicInteger(),coalesced=new java.util.concurrent.atomic.AtomicInteger();
    private int captureEmpty,captureSlow,drawSlow,phaseAdjusts;private long maxRingCopy,maxPhaseAdjust,maxPresentSubmitGap,lastPresentSubmit,maxRenderSubmit,maxInit;private long maxRebase,maxPlayoutLag;private int targetRebases;private final OriginalCadence.Clock sourceClock=new OriginalCadence.Clock();private long captureArrival,maxClockError,maxCaptureToRender,clockSlewAbs;private int precomputeDeferred,prepCpuBusy,prepDeadline,prepCaptureBusy,prepNewPulse;
    private final float[] matrix=new float[16],cropTransform=new float[16];
    private final android.graphics.RectF activeCrop=new android.graphics.RectF(0,0,1,1);private boolean lastStretch;
    android.graphics.RectF sourceCrop(){return new android.graphics.RectF(activeCrop);}
    private volatile SurfaceTexture texture;private Surface surface;
    private final boolean rgbaInput;private final int capturePath;private boolean lastSimple;private volatile RgbaCapture rgbaCapture;private RgbaCapture retiredCapture;private long resizeWaitUntil;
    private int sourceTarget(){return rgbaInput?GLES20.GL_TEXTURE_2D:GLES11Ext.GL_TEXTURE_EXTERNAL_OES;}
    private void frameAvailable(){callbacks.incrementAndGet();if(pending.getAndSet(true))coalesced.incrementAndGet();if(settings.limiter==0&&(settings.mode==0||generationFault))view.requestRender();}
    private void rgbaAvailable(android.media.ImageReader reader){RgbaCapture c=rgbaCapture;if(c!=null&&c.reader==reader)frameAvailable();}
    private RgbaCapture newRgbaCapture(int w,int h){return new RgbaCapture(w,h,CapturePolicy.hardwareImport(capturePath),this::rgbaAvailable);}
    private int inputTexture(){return rgbaInput&&rgbaCapture!=null?rgbaCapture.sourceTexture(tex):tex;}
    private boolean stagingAllocated;
    private int tex;private SuperResolution presentation;
    private final long[] drawFences=new long[8],drawFenceTimes=new long[8];private int drawFenceSamples,drawFenceDropped;private long drawFenceMax;private final long[] drawFenceObserved=new long[256];private int drawFenceObservedCount,diagnosticFrame;
    private long observedPercentile(double p){int n=Math.min(drawFenceObservedCount,drawFenceObserved.length);if(n==0)return 0;long[] a=java.util.Arrays.copyOf(drawFenceObserved,n);java.util.Arrays.sort(a);return a[(int)Math.ceil(p*n)-1]/1000;}
    private void pollDrawFences(boolean add){if(!es3)return;int free=-1;for(int i=0;i<drawFences.length;i++){long f=drawFences[i];if(f==0){if(free<0)free=i;continue;}int status=GLES30.glClientWaitSync(f,0,0);if(status==GLES30.GL_ALREADY_SIGNALED||status==GLES30.GL_CONDITION_SATISFIED||status==GLES30.GL_WAIT_FAILED){if(status!=GLES30.GL_WAIT_FAILED){drawFenceSamples++;long age=System.nanoTime()-drawFenceTimes[i];drawFenceMax=Math.max(drawFenceMax,age);drawFenceObserved[drawFenceObservedCount++%drawFenceObserved.length]=age;}else drawFenceDropped++;GLES30.glDeleteSync(f);drawFences[i]=0;if(free<0)free=i;}}if(add){if(free<0)drawFenceDropped++;else{drawFenceTimes[free]=System.nanoTime();drawFences[free]=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);if(drawFences[free]==0)drawFenceDropped++;}}}
    private long prepFenceSubmission,prepFenceAt;private boolean prepFencePendingLogged;
    private boolean preparationReady(){
        if(prepFence==0)return true;long start=System.nanoTime();int status=GLES30.glClientWaitSync(prepFence,0,0);
        if(frameLog!=null&&(status!=GLES30.GL_TIMEOUT_EXPIRED||!prepFencePendingLogged)){
            long now=System.nanoTime();frameLog.frame("kind=fence stage=motion submission_id="+prepFenceSubmission+" observed_by="+submissionId+
                " status="+(status==GLES30.GL_TIMEOUT_EXPIRED?"pending":status==GLES30.GL_WAIT_FAILED?"failed":"signaled")+
                " poll_cpu_ns="+(now-start)+" observed_age_ns="+(now-prepFenceAt));
        }
        if(status==GLES30.GL_TIMEOUT_EXPIRED){prepFencePendingLogged=true;return false;}
        GLES30.glDeleteSync(prepFence);prepFence=0;return status!=GLES30.GL_WAIT_FAILED;
    }
    private void trackPreparation(boolean ready){
        if(es3&&ready&&prepFence==0){prepFence=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
            prepFenceAt=System.nanoTime();prepFenceSubmission=submissionId;prepFencePendingLogged=false;
            if(prepFence==0&&frameLog!=null)frameLog.frame("kind=fence stage=motion submission_id="+submissionId+" status=create_failed");}
    }
    private void clearPreparation(){if(prepFence!=0)GLES30.glDeleteSync(prepFence);prepFence=0;prepFencePendingLogged=false;}
    private void clearDrawFences(){for(int i=0;i<drawFences.length;i++){if(drawFences[i]!=0)GLES30.glDeleteSync(drawFences[i]);drawFences[i]=0;}}
    private boolean es3;private long prepFence;private int prepGpuBusy;private int spareTex;private long texFence,spareFence,texFenceAt,spareFenceAt;private int gpuBusy,gpuFenceSamples;private long gpuFenceMax;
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
    private LiteInterpolator interpolation;private int lastMode,lastTarget,lastAccuracy;private final FrameTiming.Pacer limiterClock=new FrameTiming.Pacer();private long sourceId,lastOriginal=-1,submittedId=-1,submittedTimestamp=Long.MIN_VALUE;private float shownPhase;private long clockDue,slotInterval,timeAnchor,playbackDelay,presentationTarget;private double period=AIFrameGen.DEFAULT_PERIOD;
    private volatile long nextDue=Long.MAX_VALUE,nextAllowed,pulseTime;private long usedPulse;private volatile int displayCap=60;private volatile boolean generationFault;
    private boolean generationPaused,gridStarted,recovering;private final OriginalCadence.SourceTimeline sourceTimeline=new OriginalCadence.SourceTimeline();private final OriginalCadence.GridPhase sourceGrid=new OriginalCadence.GridPhase();private long gridOffset;private long logicalTimestamp,maxTimelineAdjustment,recoveryUntil;private final GpuDiagnostics gpuDiagnostics=new GpuDiagnostics();private int drainedFrames,recoveryFrames;private long lastGrid,phaseDrift;
    private final long[] sourceIntervals=new long[AIFrameGen.RATE_WINDOW];private int intervalCount,intervalIndex;private long intervalSum;
    private double sourcePeriod=AIFrameGen.DEFAULT_PERIOD;
    private final OriginalCadence.NativeBypass nativeBypass=new OriginalCadence.NativeBypass();
    private boolean originalsOnly(){return lastTarget==60&&nativeBypass.active()||OriginalCadence.originalsOnly(sourcePeriod,slotInterval,intervalCount,false);}
    private void clearIntervals(){intervalCount=intervalIndex=0;intervalSum=0;sourcePeriod=AIFrameGen.DEFAULT_PERIOD;nativeBypass.reset();}
    private void observeInterval(long delta){if(delta<AIFrameGen.RATE_MIN_INTERVAL||delta>AIFrameGen.RATE_MAX_INTERVAL){clearIntervals();return;}if(intervalCount==sourceIntervals.length)intervalSum-=sourceIntervals[intervalIndex];else intervalCount++;sourceIntervals[intervalIndex]=delta;intervalSum+=delta;intervalIndex=(intervalIndex+1)%sourceIntervals.length;sourcePeriod=OriginalCadence.sourcePeriod(sourceIntervals,intervalCount,intervalSum);boolean before=nativeBypass.active();nativeBypass.observe(sourcePeriod,intervalCount,lastTarget);if(before!=nativeBypass.active())event("native_bypass="+nativeBypass.active());}
    private long maxSynthesisSubmit,maxOutputSubmit,maxFlowSubmit,maxPrepSubmit;
    private int slowEvents;
    private long latestSourceGap;
    private volatile SessionLog log;private int displaySlots,gaps,skipped,redraws,probes,sourceWins,lateSlots,historyResets,repeatSlots,originalSlots;private long maxGap,maxCapture,maxMotion,maxDraw,maxCrop,lastDraw,maxOutputGap,lastOutput,pairGap=AIFrameGen.DEFAULT_PERIOD,maxPulseDelay;
    void sessionLog(SessionLog value){log=value;}
    private void event(String message){SessionLog v=log;if(v!=null)v.event(message);}
    boolean needsPulse(long frameTime){
        // Do not swap an extra held buffer on high-refresh panels between
        // output slots. Pending capture still wakes an idle renderer.
        ImageQuality.Settings config=settings;
        int mode=generationFault?0:config.mode;
        if(config.limiter>0){
            if(!limiterClock.due(frameTime,FrameGeneration.cap(mode,displayCap,config.limiter)))return false;
        }else if(mode==0||!OriginalCadence.needsPulse(frameTime,nextDue,pending.get()))return false;
        pulseTime=frameTime;return true;
    }
    // These are GL-thread events, before pausing and after resuming GLSurfaceView.
    void pauseGeneration(){event("pause");if(rgbaCapture!=null)rgbaCapture.retireSyncImport(true);generationPaused=true;limiterClock.reset();resetGeneration();}
    private boolean resumeWindow;
    void resumeGeneration(){
        event("resume");
        if(generationPaused){
            // A ready slot may predate the pause even if it is the only one.
            if(rgbaCapture!=null&&settings.mode>0){
                long cutoff=System.nanoTime()-AIFrameGen.STALE_ORIGINAL;
                rgbaCapture.discardBefore(cutoff);
                if(captureArrival<cutoff){first=false;clearIntervals();}
            }
            resetReport(SystemClock.elapsedRealtime());
            lastOutput=lastPresentSubmit=0;
            resumeWindow=true;
        }
        generationPaused=false;limiterClock.reset();nextAllowed=0;view.requestRender();
    }
    private void resetSourceGrid(){sourceGrid.reset();gridOffset=0;}
    private void resetGeneration(){
        clearPreparation();resetSourceGrid();
        sourceClock.reset(0);sourceTimeline.reset();recovering=false;recoveryUntil=0;
        if(interpolation!=null){interpolation.returnSource(rgbaCapture);interpolation.release();interpolation=null;}
        gridStarted=false;lastGrid=phaseDrift=0;shownPhase=0f;clockDue=slotInterval=0;timeAnchor=playbackDelay=presentationTarget=0;submittedId=-1;submittedTimestamp=Long.MIN_VALUE;
        nextDue=Long.MAX_VALUE;nextAllowed=0;
    }
    void displayCap(int cap){displayCap=Math.max(1,cap);}
    GameRenderer(GLSurfaceView v,SharedPreferences p,int width,int height,Listener l){sourceWidth=width;sourceHeight=height;view=v;prefs=p;settingsChanged();frameSettings=settings;listener=l;rgbaInput=true;int stored=p.getInt(CapturePolicy.KEY,CapturePolicy.DEFAULT);boolean migrated=p.getBoolean(CapturePolicy.IMPORT_MIGRATION_KEY,false);boolean eligible=CapturePolicy.gpuOnly(true,android.os.Build.VERSION.SDK_INT,((android.app.ActivityManager)v.getContext().getSystemService(android.content.Context.ACTIVITY_SERVICE)).getDeviceConfigurationInfo().reqGlEsVersion>=0x30000,GpuNative.AVAILABLE);capturePath=CapturePolicy.migrate(stored,migrated,eligible);if(!migrated){SharedPreferences.Editor editor=p.edit().putBoolean(CapturePolicy.IMPORT_MIGRATION_KEY,true);if(capturePath!=stored)editor.putInt(CapturePolicy.KEY,capturePath);editor.apply();}power=v.getContext().getSystemService(android.os.PowerManager.class);}
    @Override public void onSurfaceCreated(GL10 unused,EGLConfig config){
        try{
            release();resizing=false;valid=false;first=false;generationFault=false;resetTiming();
            String glVersion=GLES20.glGetString(GLES20.GL_VERSION);es3=glVersion!=null&&glVersion.startsWith("OpenGL ES 3");event("gl_version="+glVersion);presentation=new SuperResolution(rgbaInput);
            int[] bits=new int[4];GLES20.glGetIntegerv(GLES20.GL_RED_BITS,bits,0);GLES20.glGetIntegerv(GLES20.GL_GREEN_BITS,bits,1);GLES20.glGetIntegerv(GLES20.GL_BLUE_BITS,bits,2);GLES20.glGetIntegerv(GLES20.GL_ALPHA_BITS,bits,3);event("egl rgba="+java.util.Arrays.toString(bits)+" renderer="+GLES20.glGetString(GLES20.GL_RENDERER));
            int[] ids=new int[1];GLES20.glGenTextures(1,ids,0);tex=ids[0];int target=sourceTarget();GLES20.glBindTexture(target,tex);
            GLES20.glTexParameteri(target,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(target,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(target,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);GLES20.glTexParameteri(target,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
            if(rgbaInput){
                rgbaCapture=newRgbaCapture(sourceWidth,sourceHeight);
                surface=rgbaCapture.surface();if(es3&&CapturePolicy.shared(capturePath))rgbaCapture.startAsync(this::rgbaAvailable);else ensureStaging(rgbaCapture);
                event("capture_path="+CapturePolicy.label(capturePath));
            }else{
                texture=new SurfaceTexture(tex);texture.setDefaultBufferSize(sourceWidth,sourceHeight);texture.setOnFrameAvailableListener(t->{if(t==texture)frameAvailable();});
                surface=new Surface(texture);
            }
            valid=true;event("capture_backend="+(rgbaInput?"rgba_reader":"surface_texture"));listener.surface(surface);
        }catch(RuntimeException e){listener.error("OpenGL: "+e.getMessage());}
    }
    // The activity has settled launch orientation and chosen its final surface.
    void warmGeneration(){
        if(!valid||resizing||interpolation!=null||generationFault||generationPaused||settings.mode<=0||thermal.bypass())return;
        long init=System.nanoTime();
        try{
            ImageQuality.Settings config=settings;lastSimple=!es3||config.simpleSynthesis;lastAccuracy=thermal.accuracy(config.motionScale);
            interpolation=new LiteInterpolator(sourceWidth,sourceHeight,rgbaInput,lastSimple,lastAccuracy);
            if(traceRequested&&log!=null&&!lastSimple)interpolation.warmProbe();
            lastMode=config.mode;lastTarget=FrameGeneration.cap(lastMode,displayCap,config.limiter);
            event("fg_warmup=ok mode="+lastMode+" cap="+lastTarget+" size="+sourceWidth+"x"+sourceHeight);
        }catch(RuntimeException|LinkageError failure){
            generationFault=true;event("fg_warmup=failed "+failure);listener.generationError(failure.toString());
        }finally{maxInit=Math.max(maxInit,System.nanoTime()-init);}
    }
    @Override public void onSurfaceChanged(GL10 gl,int width,int height){outW=width;outH=height;}
    @Override public void onDrawFrame(GL10 gl){
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glDisable(GLES20.GL_DITHER);GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glColorMask(true,true,true,true);
        if(!valid||(rgbaInput?rgbaCapture==null:texture==null)||resizing){clearOutput();return;}
        ImageQuality.Settings pacing=settings;
        int pacingMode=generationFault||generationPaused?0:pacing.mode;
        limiterClock.await(!generationPaused&&pacing.limiter>0?FrameGeneration.cap(pacingMode,displayCap,pacing.limiter):0,pulseTime);
        submissionId++;
        updateTrace();
        boolean thermalSample=beginThermalTimer();
        try{
            if(rgbaInput)rgbaCapture.checkAvailable();
            long now=System.nanoTime();long pulse=pulseTime;boolean newPulse=pulse>usedPulse;long tick=newPulse?pulse:now;if(newPulse){usedPulse=pulse;maxPulseDelay=Math.max(maxPulseDelay,now-pulse);}boolean fresh=false,stagingUsed=false;
            ImageQuality.Settings config=settings;frameSettings=config;int hz=displayCap;
            int grade=generationPaused?0:config.grade;int saturation=generationPaused?100:config.saturation;int requested=config.mode;if(requested==0)generationFault=false;
            updateThermal();
            int mode=generationFault||generationPaused||thermal.bypass()?0:requested;
            int effectiveAccuracy=thermal.accuracy(config.motionScale);
            int cap=FrameGeneration.cap(mode,hz,config.limiter);
            boolean simple=!es3||config.simpleSynthesis; // Keep Blend on ES2.
            if((mode>0)!=(lastMode>0)||mode>0&&(lastSimple!=simple||lastAccuracy!=effectiveAccuracy)){
                resetGeneration();lastMode=mode;lastSimple=simple;lastAccuracy=effectiveAccuracy;lastTarget=cap;
                event("mode="+mode+" cap="+cap+" display="+displayCap+" motion_accuracy="+lastAccuracy+" fg_synthesis="+(lastSimple?"blend":"motion"));
            }else if(cap!=lastTarget||mode!=lastMode){
                // Timing changes do not destroy valid motion history or rewind playout.
                lastMode=mode;lastTarget=cap;nativeBypass.reset();slotInterval=1_000_000_000L/cap;clockDue=0;gridStarted=false;lastGrid=0;nextAllowed=0;resetSourceGrid();event("display cap="+cap);
            }
            nextDue=Long.MAX_VALUE;
            if(mode==0)nextAllowed=0;
            // Unscheduled UI redraws must not overwrite an original still being displayed.
            // Consume the wake before checking readiness; a concurrent callback must not be erased.
            if(rgbaInput)pending.getAndSet(false);
            boolean captureDue=!rgbaInput||rgbaCapture.captureReady()&&(!rgbaCapture.synchronous()||stagingReady()); // Never wait for a busy upload texture.
            if(captureDue&&(rgbaInput||pending.getAndSet(false))){
                long ts;
                if(rgbaInput){long start=System.nanoTime();int timer=gpuDiagnostics.beginPass(10);try{if(rgbaCapture.synchronous()){ensureStaging(rgbaCapture);ts=rgbaCapture.uploadLatest(spareTex!=0?spareTex:tex,matrix);if(ts!=Long.MIN_VALUE){swapStaging();rgbaCapture.synchronousFrame();stagingUsed=true;}}else ts=rgbaCapture.acquireAsync(matrix);}finally{if(timer!=0)gpuDiagnostics.endPass();}long duration=System.nanoTime()-start;maxCapture=Math.max(maxCapture,duration);if(duration>16_666_667L)captureSlow++;}
                else{texture.updateTexImage();texture.getTransformMatrix(matrix);ts=texture.getTimestamp();}
                if(ts==Long.MIN_VALUE)captureEmpty++;if(rgbaInput&&rgbaCapture.captureReady())pending.set(true);
                fresh=acceptSource(ts,now);
            }
            if(!first){
                clearOutput();if(resizeWaitUntil!=0&&now>=resizeWaitUntil){resizeWaitUntil=0;event("resize waiting for first frame "+sourceWidth+"x"+sourceHeight+(rgbaCapture==null?"":rgbaCapture.takeStats()));}
                return;
            }
            integrity.begin(tracing&&rgbaInput,now,fresh,sourceWidth,sourceHeight,frameLog);
            boolean stretch=config.stretch;
            // Geometry comes from the producer transform and the output viewport.
            // Dark game content is not reliable evidence of padding; never zoom based on pixels.
            lastStretch=stretch;
            android.opengl.Matrix.setIdentityM(cropTransform,0);
            long dimensions=windowSize;
            android.graphics.Rect r=fitPresentation(outW,outH,(int)(dimensions>>>32),(int)dimensions,sourceWidth,sourceHeight,stretch);
            if(r.left!=0||r.top!=0||r.right!=outW||r.bottom!=outH)clearOutput();
            int qualityLevel=generationPaused?0:config.quality;
            // Keep one output pipeline in FG mode even when source FPS meets the cap.
            // Only a stable 2:1 stream uses fixed midpoints. Other rates follow display time.
            if(mode>0){
                try{
                    if(interpolation==null){long init=System.nanoTime();interpolation=new LiteInterpolator(sourceWidth,sourceHeight,rgbaInput,simple,effectiveAccuracy);if(traceRequested&&log!=null&&!simple)interpolation.warmProbe();maxInit=Math.max(maxInit,System.nanoTime()-init);}
                    // Capture and presentation have independent clocks; a bounded
                    // six-frame ring holds only recent producer images.
                    interpolation.diagnostics(gpuDiagnostics,tracing?integrity:null);
                    for(int drain=0;drain<2;drain++){
                    if(sourceId!=submittedId){
                        if(submittedTimestamp!=Long.MIN_VALUE){
                            long gap=lastTimestamp-submittedTimestamp;
                            if(gap<=0||gap>AIFrameGen.HISTORY_MIN_GAP){
                                if(gap<=0)clearIntervals();interpolation.reset();historyResets++;recovering=true;sourceTimeline.reset();resetSourceGrid();event("history reset gap_ns="+gap);
                                if(gap<=0)timeAnchor=0;
                                submittedTimestamp=Long.MIN_VALUE;clockDue=0;
                            }else pairGap=gap;
                        }
                        slotInterval=1_000_000_000L/cap;
                        // All source rates, including 30 FPS, share the adaptive display timeline.
                        long desiredDelay=lastTarget==60&&nativeBypass.active()?OriginalCadence.delay(Math.min(sourcePeriod,20_000_000.),slotInterval):OriginalCadence.liveDelay(sourcePeriod,slotInterval);
                        if(submittedTimestamp==Long.MIN_VALUE){
                            timeAnchor=sourceClock.restart(captureArrival,lastTimestamp,recovering&&timeAnchor!=0);playbackDelay=desiredDelay;phaseDrift=0;gridStarted=false;lastGrid=0;
                            presentationTarget=lastTimestamp;
                            clockDue=recovering?tick:tick+playbackDelay;if(recovering){recoveryFrames++;recoveryUntil=tick+playbackDelay;recovering=false;}else recoveryUntil=0;
                            event("adaptive playout delay_us="+playbackDelay/1000);
                        }else{
                            long previous=timeAnchor;timeAnchor=sourceClock.observe(captureArrival,lastTimestamp,slotInterval);
                            long adjust=timeAnchor-previous;phaseDrift+=adjust;clockSlewAbs+=Math.abs(adjust);
                            maxClockError=Math.max(maxClockError,Math.abs(sourceClock.error));
                            if(adjust!=0){phaseAdjusts++;maxPhaseAdjust=Math.max(maxPhaseAdjust,Math.abs(adjust));}
                            if(intervalCount>=12)playbackDelay=OriginalCadence.slewDelay(playbackDelay,desiredDelay,slotInterval);
                        }
                        if(tracing){
                            logicalTimestamp=sourceTimeline.accept(lastTimestamp,sourcePeriod,slotInterval,intervalCount>=8);
                            maxTimelineAdjustment=Math.max(maxTimelineAdjustment,Math.abs(logicalTimestamp-lastTimestamp));
                        }
                        sourceGrid.observe(lastTimestamp,slotInterval);
                        stagingUsed=true;long t=System.nanoTime();interpolation.capture(inputTexture(),matrix,lastTimestamp,!originalsOnly(),rgbaCapture,tracing?integrity:null);maxRingCopy=Math.max(maxRingCopy,System.nanoTime()-t);
                        if(rgbaInput&&rgbaCapture!=null)rgbaCapture.sealSource();
                        submittedId=sourceId;submittedTimestamp=lastTimestamp;lastOriginal=sourceId;
                    }
                    if(newPulse||drain!=0||!rgbaInput||rgbaCapture.synchronous()||!rgbaCapture.captureReady()||System.nanoTime()-now>4_000_000L)break;
                    long extra=rgbaCapture.acquireAsync(matrix);if(!acceptSource(extra,now))break;fresh=true;drainedFrames++;pending.set(rgbaCapture.captureReady());
                    }
                    if(clockDue==0)clockDue=tick;
                    boolean fullRate=cap==hz&&slotInterval<=1_000_000_000L/hz+500_000L;
                    boolean scheduled=newPulse&&(fullRate&&gridStarted||tick+AIFrameGen.PULSE_TOLERANCE>=clockDue);
                    long target=presentationTarget;
                    if(scheduled){
                        long missed=fullRate&&gridStarted?OriginalCadence.vsyncMissed(lastGrid,tick,slotInterval):OriginalCadence.missedSlots(clockDue,tick,slotInterval);
                        lateSlots+=missed;
                        long grid=fullRate?tick:clockDue+missed*slotInterval;
                        boolean continuing=gridStarted;lastGrid=grid;gridStarted=true;
                        long baseTarget=grid-timeAnchor-playbackDelay;
                        // Track the producer lattice, not selection error. The same adaptive
                        // sampler remains active at every rate; non-lattice input loses the offset.
                        if(!originalsOnly()&&recoveryUntil==0){
                            gridOffset=sourceGrid.offset(baseTarget,gridOffset,slotInterval);
                            if(playbackDelay>=48_000_000L)
                                gridOffset=Math.max(playbackDelay-AIFrameGen.MAX_DELAY,Math.min(playbackDelay-43_000_000L,gridOffset));
                            baseTarget+=gridOffset;
                        }else gridOffset=0;
                        if(continuing&&presentationTarget!=0&&missed==0&&recoveryUntil==0)baseTarget=OriginalCadence.boundedAdvance(presentationTarget,baseTarget,slotInterval);
                        target=baseTarget;
                        long bounded=OriginalCadence.uniformTarget(target,interpolation.oldestTimestamp(),lastTimestamp,playbackDelay,slotInterval);
                        if(tick<recoveryUntil){target=OriginalCadence.recoveryTarget(target,interpolation.oldestTimestamp(),tick,recoveryUntil);bounded=target;}
                        else if(recoveryUntil!=0){recoveryUntil=0;event("recovery buffer restored");}
                        long corrected=OriginalCadence.rebaseTarget(target,bounded,presentationTarget,slotInterval,fresh);
                        if(corrected!=target&&Math.abs(corrected-target)>slotInterval/8){targetRebases++;maxRebase=Math.max(maxRebase,Math.abs(corrected-target));gridOffset=0;event("playout_rebase_us="+(corrected-target)/1000+" capture_clock_preserved=true");}
                        target=corrected; // A playout correction must not alter the measured producer clock.
                        maxPlayoutLag=Math.max(maxPlayoutLag,lastTimestamp-target);
                        presentationTarget=target;
                    }else redraws++;
                    // VSync controls presentation, source timing only bounds the phase.
                    boolean nativeRate=originalsOnly();
                    long maxPair=OriginalCadence.pairLimit(sourcePeriod,slotInterval,false);
                    shownPhase=interpolation.select(target,slotInterval,scheduled,maxPair,false,nativeRate);
                    if(scheduled){
                        clockDue=fullRate?tick+slotInterval:OriginalCadence.nextDue(clockDue,tick,slotInterval);
                    }
                    nextDue=clockDue;nextAllowed=clockDue;
                    if(shownPhase>0f)pairGap=interpolation.pairGap();
                    sourceWins+=interpolation.takeDroppedOriginals();skipped+=interpolation.takeSkippedSynthesis();
                    boolean gpuReady=!es3||preparationReady();
                    if(scheduled)interpolation.budget(gpuReady,clockDue-System.nanoTime()<slotInterval/2);
                    long flowNs=0;int flowStatus=1;
                    if(shownPhase>0f&&!simple&&!interpolation.holding()&&!interpolation.staticPair()){
                        long t=System.nanoTime();flowStatus=interpolation.estimate(OriginalCadence.allowOnDemand(gpuReady&&thermal.level()==0,clockDue-t,slotInterval));flowNs=System.nanoTime()-t;maxFlowSubmit=Math.max(maxFlowSubmit,flowNs);maxMotion=Math.max(maxMotion,flowNs);
                        if(flowStatus==2){trackPreparation(true);gpuReady=false;}
                    }
                    long renderStart=System.nanoTime();int frame=interpolation.render(shownPhase,flowStatus!=0);
                    boolean logging=log!=null;long synthesisEnd=logging?System.nanoTime():renderStart;
                    if(tracing)interpolation.traceSelected(integrity,submissionId,shownPhase);
                    present(frame,true,SuperResolution.IDENTITY,qualityLevel,grade,saturation,r);
                    long submitted=System.nanoTime();maxRenderSubmit=Math.max(maxRenderSubmit,submitted-renderStart);
                    if(frameLog!=null)frameLog.frame("kind=output submission_id="+submissionId+" monotonic_ns="+submitted+
                        " source_id="+sourceId+" source_pts_ns="+lastTimestamp+" a_us="+interpolation.shownAUs()+" b_us="+interpolation.shownBUs()+
                        " target_ns="+target+" phase_permille="+Math.round(shownPhase*1000)+" texture="+frame+
                        " generated="+interpolation.shownGenerated()+" held="+interpolation.holding()+" same_output="+interpolation.sameOutput()+
                        " scheduled="+scheduled+" fresh="+fresh+" flow_status="+flowStatus+" gpu_ready="+gpuReady+" prep_fence="+(prepFence!=0)+
                        " ring_frames="+interpolation.ringFrames()+" slot_ns="+slotInterval+" pulse_ns="+pulse+" capture_age_us="+(submitted-captureArrival)/1000+
                        " flow_cpu_us="+flowNs/1000+" synth_cpu_us="+(synthesisEnd-renderStart)/1000+" output_cpu_us="+(submitted-synthesisEnd)/1000+
                        " budget_blend="+interpolation.shownFallback()+" late="+(scheduled&&submitted-now>slotInterval)+
                        " cadence_gap="+(scheduled&&lastPresentSubmit!=0&&DiagnosticLevel.cadenceGap(submitted-lastPresentSubmit,slotInterval))+
                        (tracing?" "+interpolation.evidenceState():""));
                    if(logging){
                        maxSynthesisSubmit=Math.max(maxSynthesisSubmit,synthesisEnd-renderStart);
                        maxOutputSubmit=Math.max(maxOutputSubmit,submitted-synthesisEnd);
                        if(scheduled&&submitted-now>slotInterval&&slowEvents++<4){
                            event("slow_frame total_us="+(submitted-now)/1000+" flow_us="+flowNs/1000+
                                " synth_us="+(synthesisEnd-renderStart)/1000+" output_us="+(submitted-synthesisEnd)/1000+
                                " generated="+interpolation.shownGenerated()+" held="+interpolation.holding()+
                                " phase_permille="+Math.round(shownPhase*1000)+" pair_us="+interpolation.pairGap()/1000+
                                " shown_a_pts_us="+interpolation.shownAUs()+" shown_b_pts_us="+interpolation.shownBUs()+
                                " fresh="+fresh+" source_gap_us="+latestSourceGap/1000+
                                " ring_frames="+interpolation.ringFrames()+" ring_span_us="+(lastTimestamp-interpolation.oldestTimestamp())/1000+
                                " capture_ready="+(rgbaCapture!=null&&rgbaCapture.captureReady())+
                                " latest_source_pts_us="+lastTimestamp/1000+" latest_capture_age_us="+(submitted-captureArrival)/1000);
                        }
                    }
                    if(scheduled){
                        if(frameLog!=null&&lastPresentSubmit!=0&&DiagnosticLevel.cadenceGap(submitted-lastPresentSubmit,slotInterval)
                            &&(lastAutoCadence==0||submitted-lastAutoCadence>=250_000_000L)){
                            lastAutoCadence=submitted;
                            frameLog.event("AUTO_CADENCE submission_id="+submissionId+" sample_ns="+submitted+" gap_ns="+(submitted-lastPresentSubmit)+
                                " slot_ns="+slotInterval+" gpu_ready="+gpuReady+" flow_status="+flowStatus+" held="+interpolation.holding()+" fresh="+fresh);
                        }
                        if(lastPresentSubmit!=0)maxPresentSubmitGap=Math.max(maxPresentSubmitGap,submitted-lastPresentSubmit);lastPresentSubmit=submitted;
                        displaySlots++;boolean generated=interpolation.shownGenerated();
                        boolean unique=interpolation.changed()&&!interpolation.sameOutput();
                        if(unique){
                            markOutput(now,mode,cap);if(generated)generatedCount++;else originalSlots++;
                        }else repeatSlots++; // Aggregate holds in the periodic CPU snapshot.
                        gpuDiagnostics.noteOutput(unique?(generated?2:1):3);
                        interpolation.presented(shownPhase);
                        // Keep the display clock alive while holding an unchanged image.
                        // The interpolator returns the existing texture without motion or synthesis.
                    }
                    // Sample before optional precompute consumes the idle slot. Never wait for diagnostic fences.
                    if(es3&&!simple){
                        boolean spare=tracing&&scheduled&&gpuReady&&prepFence==0&&clockDue-System.nanoTime()>slotInterval/3
                            &&(rgbaCapture==null||!rgbaCapture.captureReady());
                        interpolation.sampleContent(tracing?frameLog:null,spare,shownPhase,submissionId);
                    }
                    if(tracing&&scheduled){
                        boolean sameProbe=interpolation.sampledContent(submissionId);
                        if(evidence.due(System.nanoTime(),sameProbe)){
                            boolean budget=gpuReady&&prepFence==0&&clockDue-System.nanoTime()>slotInterval/3
                                &&(rgbaCapture==null||!rgbaCapture.captureReady());
                            if(budget)interpolation.captureEvidence(evidence,submissionId,submitted,shownPhase,r.left,outH-r.bottom,r.width(),r.height());
                            else evidence.skipped(submissionId,sameProbe);
                        }else if(sameProbe)evidence.backoff(submissionId);
                    }
                    // GLSurfaceView swaps after onDrawFrame returns. Enqueuing
                    // the next pair here used to put its GPU commands before
                    // that swap. Keep preparation on this GL thread/context,
                    // but execute it after the current buffer is submitted.
                    if(es3&&!simple&&!nativeRate&&(scheduled||fresh)&&!interpolation.drained(pending.get()||(rgbaCapture!=null&&rgbaCapture.hasPendingWork())))
                        queuePreparation(scheduled?target+slotInterval:clockDue-timeAnchor-playbackDelay+gridOffset,slotInterval,maxPair,clockDue);
                    nextAllowed=clockDue;finishDraw(now,stagingUsed);report();return;
                }catch(RuntimeException|LinkageError e){
                    event("generation error "+e);generationFault=true;if(interpolation!=null){interpolation.returnSource(rgbaCapture);interpolation.release();interpolation=null;}
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);nextDue=Long.MAX_VALUE;nextAllowed=0;listener.generationError(e.toString());
                }
            }
            
            if(sourceId!=lastOriginal){lastOriginal=sourceId;markOutput(now,mode,cap);originalSlots++;}
            int directTexture=inputTexture();
            gpuDiagnostics.noteOutput(fresh?1:3);
            if(tracing&&fresh){
                integrity.capture(directTexture,matrix,0,lastTimestamp,rgbaCapture);
                integrity.selected(directTexture,matrix,false,lastTimestamp,lastTimestamp,0,submissionId);
            }
            present(directTexture,rgbaInput,matrix,qualityLevel,grade,saturation,r);
            if(frameLog!=null)frameLog.frame("kind=direct submission_id="+submissionId+" monotonic_ns="+System.nanoTime()+" source_id="+sourceId+" source_pts_ns="+lastTimestamp+" texture="+directTexture+" fresh="+fresh+" capture_age_us="+(System.nanoTime()-captureArrival)/1000);
            if(tracing&&fresh&&evidence.due(System.nanoTime())){
                // External OES cannot be attached as a read FBO; the final viewport is still valid evidence.
                evidence.capture(submissionId,System.nanoTime(),sourceWidth,sourceHeight,rgbaInput?directTexture:0,0,0,0,0,0,0,
                    r.left,outH-r.bottom,r.width(),r.height(),"direct=true source_pts_ns="+lastTimestamp+" texture="+directTexture);
            }
            if(rgbaInput&&rgbaCapture!=null)rgbaCapture.sealSource();
            finishDraw(now,true);report();
        }catch(RuntimeException e){event("render error "+e);valid=false;listener.error("GPU: "+e.getMessage());}finally{
            if(thermalSample)GpuNative.endTimer();
            gpuDiagnostics.endFrame();
            // WHEN_DIRTY consumes one render request, not one request per ready image.
            // A coalesced callback or busy staging fence must not strand the mailbox.
            RgbaCapture capture=rgbaCapture;
            if(valid&&!resizing&&capture!=null&&capture.hasPendingWork()){
                pending.set(true);
                if(settings.limiter==0&&(settings.mode==0||generationFault)){
                    if(capture.synchronous())view.postDelayed(view::requestRender,4);
                    else view.requestRender();
                }
            }
        }
    }

    private void queuePreparation(long target,long slot,long maxPair,long deadline){
        if(deadline-System.nanoTime()<slot/4){precomputeDeferred++;prepDeadline++;return;}
        final LiteInterpolator owner=interpolation;final long id=submissionId;
        final EGLContext context=EGL14.eglGetCurrentContext();
        view.queueEvent(()->{
            // A pause, context replacement, resize or mode switch can run
            // ahead of this queued event. Never use its old GL textures.
            if(!valid||resizing||generationPaused||generationFault||settings.mode==0||settings.simpleSynthesis||
                originalsOnly()||!thermal.canPrepare(settings.motionScale,lastAccuracy)||owner!=interpolation||id!=submissionId||!context.equals(EGL14.eglGetCurrentContext())||
                context.equals(EGL14.EGL_NO_CONTEXT)||EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW).equals(EGL14.EGL_NO_SURFACE))return;
            long prep=System.nanoTime();
            if(deadline-prep<slot/4){precomputeDeferred++;prepDeadline++;return;}
            if(!preparationReady()){precomputeDeferred++;prepGpuBusy++;return;}
            if(rgbaInput&&rgbaCapture!=null&&rgbaCapture.captureReady()){precomputeDeferred++;prepCaptureBusy++;return;}
            try{
                boolean submitted=owner.prepareNext(target,slot,maxPair,false,false);
                trackPreparation(submitted);
                // No swap follows this event. Submit queued commands now;
                // a zero-time fence poll must not depend on the next swap.
                if(submitted)GLES20.glFlush();
                long ns=System.nanoTime()-prep;maxPrepSubmit=Math.max(maxPrepSubmit,ns);maxMotion=Math.max(maxMotion,ns);
            }catch(RuntimeException|LinkageError failure){
                event("generation preparation error "+failure);generationFault=true;clearPreparation();
                if(interpolation==owner){owner.returnSource(rgbaCapture);owner.release();interpolation=null;}
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);nextDue=Long.MAX_VALUE;nextAllowed=0;
                listener.generationError(failure.toString());view.requestRender();
            }
        });
    }
    private void clearOutput(){GLES20.glViewport(0,0,outW,outH);GLES20.glClearColor(0,0,0,1);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);}
    private boolean beginThermalTimer(){
        if(!es3||!GpuNative.AVAILABLE)return false;
        if(!thermalTimerChecked){thermalTimerChecked=true;thermalTimerSupported=GpuNative.timerSupported();}
        if(!thermalTimerSupported)return false;
        if(thermalQuery!=0){long ns=GpuNative.pollTimer(thermalQuery);if(ns!=-1){thermalQuery=0;if(ns>=0)thermal.observeGpu(ns,FrameTiming.period(FrameGeneration.cap(settings.mode,displayCap,settings.limiter)),SystemClock.elapsedRealtime());}}
        if(thermalQuery!=0||gpuDiagnostics.sampling()||settings.mode<=0||++thermalTick%15!=0)return false;
        thermalQuery=GpuNative.beginTimer();return thermalQuery!=0;
    }
    private void updateThermal(){
        long now=SystemClock.elapsedRealtime();
        if(now>=nextThermalPoll){
            nextThermalPoll=now+2000;
            int state=power==null?0:power.getCurrentThermalStatus();int before=thermal.level();
            thermal.observeTemperature(state,now);
            if(before!=thermal.level())event("thermal_guard="+thermal.level()+" android_thermal_status="+state);
        }
    }
    private void present(int texture,boolean rgba,float[] transform,int level,int grade,int saturation,android.graphics.Rect r){
        presentation.render(texture,rgba,transform,cropTransform,sourceWidth,sourceHeight,level,saturation/100f,grade,r.left,outH-r.bottom,r.width(),r.height(),gpuDiagnostics);
        if(tracing)integrity.output(r.left,outH-r.bottom,r.width(),r.height(),submissionId);
    }
    private boolean acceptSource(long ts,long now){
        if(ts==Long.MIN_VALUE||ts==lastTimestamp)return false;
        long old=lastTimestamp;if(!first)event("source transform="+java.util.Arrays.toString(matrix));
        lastTimestamp=ts;sourceId++;count++;captureArrival=rgbaInput?rgbaCapture.captureArrival():now;if(captureArrival<=0||captureArrival>System.nanoTime())captureArrival=now;
        if(frameLog!=null&&old!=Long.MIN_VALUE&&ts<old)frameLog.event("AUTO_CAPTURE_PTS_REVERSED submission_id="+submissionId+" sample_ns="+System.nanoTime()+" pts_ns="+ts+" previous_pts_ns="+old);
        if(frameLog!=null)frameLog.frame("kind=capture submission_id="+submissionId+" source_id="+sourceId+" pts_ns="+ts+" previous_pts_ns="+old+" arrival_ns="+captureArrival+" monotonic_ns="+System.nanoTime()+" texture="+inputTexture()+" size="+sourceWidth+"x"+sourceHeight+" rgba="+rgbaInput+" staging_fence="+(spareFence!=0));maxCaptureToRender=Math.max(maxCaptureToRender,Math.max(0,System.nanoTime()-captureArrival));
        latestSourceGap=first?ts-old:0;
        if(first){long delta=latestSourceGap;maxGap=Math.max(maxGap,delta);if(delta>period*1.65)gaps++;
            if(log!=null&&delta>AIFrameGen.MAX_PAIR)event((resumeWindow?"resume_gap":"source_gap")+" gap_us="+delta/1000+" pts_us="+ts/1000+" age_us="+(System.nanoTime()-captureArrival)/1000);
            if(delta<=0||delta>AIFrameGen.HISTORY_MIN_GAP){if(delta<=0){clearIntervals();timeAnchor=0;}if(interpolation!=null){interpolation.reset();historyResets++;event("history reset capture_gap_ns="+delta);}clockDue=0;submittedTimestamp=Long.MIN_VALUE;submittedId=-1;recovering=true;sourceTimeline.reset();resetSourceGrid();}
            else{observeInterval(delta);if(delta>=6_000_000L){double weight=(delta>period*1.5||delta<period*.65)?.055:.18;period=period*(1.-weight)+delta*weight;}}
        }else{first=true;resizeWaitUntil=0;if(retiredCapture!=null){event("resize first frame "+sourceWidth+"x"+sourceHeight);retiredCapture.close();retiredCapture=null;}listener.frame(0,0,0);}
        return true;
    }
    private void markOutput(long now,int mode,int cap){outputCount++;if(lastOutput!=0)maxOutputGap=Math.max(maxOutputGap,now-lastOutput);lastOutput=now;nextAllowed=mode>0&&displayCap>cap?now+1_000_000_000L/cap:0;}
    private void finishDraw(long start,boolean stagingUsed){if(tracing)pollDrawFences(++diagnosticFrame%15==0);else if(diagnosticFrame!=0){clearDrawFences();diagnosticFrame=0;}if(stagingUsed&&es3&&rgbaInput&&spareTex!=0&&rgbaCapture!=null&&rgbaCapture.synchronous()){if(texFence!=0)GLES30.glDeleteSync(texFence);texFence=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);texFenceAt=System.nanoTime();}if(rgbaCapture!=null)rgbaCapture.pollImport();long end=System.nanoTime();maxDraw=Math.max(maxDraw,end-start);if(end-start>16_666_667L)drawSlow++;lastDraw=end;}
    private void report(){
        long now=SystemClock.elapsedRealtime(),elapsed=now-since;
        if(elapsed>=1000){
            int in=Math.round(count*1000f/elapsed),out=Math.round(outputCount*1000f/elapsed),fg=Math.round(generatedCount*1000f/elapsed);
            listener.frame(in,out,fg);
            SessionLog v=log;if(v!=null)v.sample("in="+in+" out="+out+" fg="+fg+" window="+(resumeWindow?"resume":"play")+" scheduled_fps="+Math.round(displaySlots*1000f/elapsed)+" mode="+lastMode+" cap="+lastTarget+" fg_synthesis="+(lastSimple?"blend":"motion")+" capture_path="+CapturePolicy.label(capturePath)+" src="+sourceWidth+"x"+sourceHeight+" dst="+outW+"x"+outH+" quality="+frameSettings.quality+" sat="+frameSettings.saturation+" stretch="+lastStretch+" repeat_slots="+repeatSlots+" original_slots="+originalSlots+" gaps="+gaps+" history_resets="+historyResets+" late_slots="+lateSlots+" skipped_fg="+skipped+" source_period_us="+(long)(sourcePeriod/1000)+" target_ratio_permille="+Math.round(lastTarget*sourcePeriod/1e6)+" playout_delay_us="+playbackDelay/1000+" source_grid_aligned="+sourceGrid.aligned()+" source_grid_offset_us="+gridOffset/1000+" native_bypass="+(lastTarget==60&&nativeBypass.active())+" pair_gap_us="+pairGap/1000+" capture_cpu_max_us="+maxCapture/1000+" fg_init_max_us="+maxInit/1000+" draw_cpu_max_us="+maxDraw/1000+" ring_copy_cpu_max_us="+maxRingCopy/1000+" motion_cpu_max_us="+maxMotion/1000+" flow_submit_max_us="+maxFlowSubmit/1000+" prep_submit_max_us="+maxPrepSubmit/1000+" synth_submit_max_us="+maxSynthesisSubmit/1000+" output_submit_max_us="+maxOutputSubmit/1000+" pulse_delay_max_us="+maxPulseDelay/1000+" submit_gap_max_us="+maxPresentSubmitGap/1000+" slow_frames="+slowEvents+" queue_lag_max_us="+maxPlayoutLag/1000+" prep_gpu_busy="+prepGpuBusy+" prep_capture_busy="+prepCaptureBusy+" staging_busy="+gpuBusy+" prep_deadline="+prepDeadline+" render_submit_max_us="+maxRenderSubmit/1000+" output_gap_max_us="+maxOutputGap/1000+" gap_max_us="+maxGap/1000+" capture_to_render_max_us="+maxCaptureToRender/1000+" clock_error_max_us="+maxClockError/1000+" capture_callbacks="+callbacks.getAndSet(0)+" coalesced_callbacks="+coalesced.getAndSet(0)+gpuDiagnostics.takeStats()+(tracing?evidence.stats()+integrity.stats()+" predictor_delta_max_us="+maxTimelineAdjustment/1000+" draw_fence_observed_p95_us="+observedPercentile(.95)+" draw_fence_n="+drawFenceSamples:" integrity=disabled_live")+(interpolation==null?"":interpolation.takeSkipReasons()+(es3&&!lastSimple?interpolation.takeContentStats(elapsed,displaySlots):""))+(rgbaCapture==null?"":rgbaCapture.takeStats()));
            resetReport(now);
            resumeWindow=false;
        }
    }
    private void resetReport(long now){
            maxSynthesisSubmit=maxOutputSubmit=maxFlowSubmit=maxPrepSubmit=0;slowEvents=0;
            count=outputCount=generatedCount=displaySlots=gaps=skipped=redraws=probes=sourceWins=lateSlots=historyResets=repeatSlots=originalSlots=0;maxGap=maxCapture=maxMotion=maxDraw=maxCrop=maxOutputGap=maxPulseDelay=0;captureEmpty=captureSlow=drawSlow=phaseAdjusts=0;maxRingCopy=maxPhaseAdjust=maxPresentSubmitGap=maxRenderSubmit=maxInit=maxRebase=maxPlayoutLag=0;targetRebases=gpuBusy=gpuFenceSamples=0;gpuFenceMax=drawFenceMax=0;drawFenceSamples=drawFenceDropped=drawFenceObservedCount=0;maxClockError=maxCaptureToRender=clockSlewAbs=0;precomputeDeferred=prepCpuBusy=prepDeadline=prepCaptureBusy=prepNewPulse=prepGpuBusy=drainedFrames=recoveryFrames=0;maxTimelineAdjustment=0;since=now;
    }
    private void resetTiming(){limiterClock.reset();clearPreparation();resetSourceGrid();diagnosticFrame=0;sourceTimeline.reset();maxTimelineAdjustment=0;recovering=false;recoveryUntil=0;sourceClock.reset(0);captureArrival=0;gridStarted=false;lastGrid=phaseDrift=0;lastPresentSubmit=0;clearIntervals();shownPhase=0f;lastOutput=0;pairGap=AIFrameGen.DEFAULT_PERIOD;clockDue=0;count=outputCount=generatedCount=displaySlots=0;lastTimestamp=Long.MIN_VALUE;since=SystemClock.elapsedRealtime();lastOriginal=submittedId=-1;submittedTimestamp=Long.MIN_VALUE;sourceId=0;nextDue=Long.MAX_VALUE;nextAllowed=0;period=AIFrameGen.DEFAULT_PERIOD;lastMode=lastTarget=0;slotInterval=timeAnchor=playbackDelay=presentationTarget=0;}
    // GL-thread only. Keep the same SurfaceTexture and EGL context on normal rotation.
    Surface prepareResize(int w,int h){
        evidence.release();integrity.release();event("resize "+w+"x"+h);resizing=true;resizeWaitUntil=0;boolean changed=w!=sourceWidth||h!=sourceHeight;sourceWidth=w;sourceHeight=h;first=false;pending.set(false);
        if(interpolation!=null){interpolation.returnSource(rgbaCapture);interpolation.release();interpolation=null;}resetTiming();
        if(rgbaInput&&changed){
            // The old capture must retire its producer image before a new import can start.
            if(rgbaCapture!=null)rgbaCapture.retireSyncImport(true);
            RgbaCapture next=newRgbaCapture(w,h);
            try{clearStaging();stagingAllocated=false;if(!es3||!CapturePolicy.shared(capturePath))ensureStaging(next);}catch(RuntimeException e){next.close();throw e;}
            if(retiredCapture!=null)retiredCapture.close();
            retiredCapture=rgbaCapture;rgbaCapture=next;surface=next.surface();if(es3&&CapturePolicy.shared(capturePath))next.startAsync(this::rgbaAvailable);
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
    // SurfaceFlinger scales the fixed 720p buffer to the actual window.
    // Fit in physical coordinates first so letterbox and touch agree on wide screens.
    static android.graphics.Rect fitPresentation(int bw,int bh,int vw,int vh,int sw,int sh,boolean stretch){
        if(stretch||vw<=0||vh<=0)return fit(bw,bh,sw,sh,stretch);
        android.graphics.Rect r=fit(vw,vh,sw,sh,false);
        return new android.graphics.Rect(Math.round(r.left*bw/(float)vw),Math.round(r.top*bh/(float)vh),Math.round(r.right*bw/(float)vw),Math.round(r.bottom*bh/(float)vh));
    }
    private static int shader(int type,String src){int id=GLES20.glCreateShader(type);GLES20.glShaderSource(id,src);GLES20.glCompileShader(id);int[] ok=new int[1];GLES20.glGetShaderiv(id,GLES20.GL_COMPILE_STATUS,ok,0);if(ok[0]==0){String msg=GLES20.glGetShaderInfoLog(id);GLES20.glDeleteShader(id);throw new IllegalStateException(msg);}return id;}
    static int linkCompute(String source){
        int shader=shader(GLES31.GL_COMPUTE_SHADER,source),program=GLES20.glCreateProgram();
        try{
            GLES20.glAttachShader(program,shader);GLES20.glLinkProgram(program);
            int[] ok=new int[1];GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,ok,0);
            if(ok[0]==0)throw new IllegalStateException(GLES20.glGetProgramInfoLog(program));
            return program;
        }catch(RuntimeException failure){GLES20.glDeleteProgram(program);throw failure;}
        finally{GLES20.glDeleteShader(shader);}
    }
    static int link(String v,String f){int a=shader(GLES20.GL_VERTEX_SHADER,v),b=shader(GLES20.GL_FRAGMENT_SHADER,f),p=GLES20.glCreateProgram();GLES20.glAttachShader(p,a);GLES20.glAttachShader(p,b);GLES20.glLinkProgram(p);GLES20.glDeleteShader(a);GLES20.glDeleteShader(b);int[] ok=new int[1];GLES20.glGetProgramiv(p,GLES20.GL_LINK_STATUS,ok,0);if(ok[0]==0)throw new IllegalStateException(GLES20.glGetProgramInfoLog(p));return p;}
    void release(){if(thermalQuery!=0&&GpuNative.AVAILABLE)GpuNative.deleteTimer(thermalQuery);thermalQuery=thermalTick=0;thermalTimerChecked=thermalTimerSupported=false;stagingAllocated=false;evidence.release();integrity.release();gpuDiagnostics.reset();lastStretch=false;valid=false;resizeWaitUntil=0;pending.set(false);nextDue=Long.MAX_VALUE;nextAllowed=0;if(interpolation!=null){interpolation.returnSource(rgbaCapture);interpolation.release();interpolation=null;}if(rgbaCapture!=null){rgbaCapture.close();rgbaCapture=null;}if(retiredCapture!=null){retiredCapture.close();retiredCapture=null;}if(GpuNative.AVAILABLE)GpuNative.releaseImports();if(surface!=null){if(!rgbaInput)surface.release();surface=null;}if(texture!=null){texture.setOnFrameAvailableListener(null);texture.release();texture=null;}if(presentation!=null){presentation.release();presentation=null;}clearStaging();clearDrawFences();clearPreparation();if(tex!=0)GLES20.glDeleteTextures(1,new int[]{tex},0);if(spareTex!=0)GLES20.glDeleteTextures(1,new int[]{spareTex},0);tex=spareTex=0;}
}
