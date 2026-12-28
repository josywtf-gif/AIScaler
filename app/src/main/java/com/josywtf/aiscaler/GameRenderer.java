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
                if(DiagnosticLevel.pixels(session.level))session.event("gpu_trace=continuous strip=64x8_center tiles=64x8 tile_order=bottom_up lsfg_atlas_min_ms=8000 rgba_source_only="+rgbaInput);
            }
        }
        tracing=session!=null&&es3&&DiagnosticLevel.pixels(session.level);
        frameLog=session!=null&&DiagnosticLevel.frames(session.level)?session:null;
        if(rgbaCapture!=null)rgbaCapture.traceStrips=tracing;
        // Actual presentation timestamps are only needed for a visible FPS HUD or a session log.
        ImageQuality.Settings config=settings;
        gpuDiagnostics.beginFrame(session,submissionId,config.mode>0&&config.fpsHud);
        evidence.begin(tracing?session:null,settings.mode>0?8_000_000_000L:EvidenceCodec.INTERVAL);
    }
    void windowSize(int w,int h){windowSize=((long)w<<32)|(h&0xffffffffL);view.requestRender();}
    private final AtomicBoolean pending=new AtomicBoolean();
    private final java.util.concurrent.atomic.AtomicInteger callbacks=new java.util.concurrent.atomic.AtomicInteger(),coalesced=new java.util.concurrent.atomic.AtomicInteger();
    private int captureEmpty,captureSlow,drawSlow;private long captureArrival,maxCaptureToRender,maxPulseDelay;
    private final float[] matrix=new float[16],cropTransform=new float[16];
    private android.graphics.Rect cachedFit;private long fitWindow;private int fitOutW,fitOutH,fitSourceW,fitSourceH;private boolean fitStretch;
    private boolean lastStretch;
    static android.graphics.RectF sourceCrop(int width,int height){float inset=UpscaleGeometry.stretchInset(width,height);return new android.graphics.RectF(inset,0,1f-inset,1);}
    private volatile SurfaceTexture texture;private Surface surface;
    private final boolean rgbaInput;private final int capturePath;private volatile RgbaCapture rgbaCapture;private RgbaCapture retiredCapture;private long resizeWaitUntil;
    private int sourceTarget(){return rgbaInput?GLES20.GL_TEXTURE_2D:GLES11Ext.GL_TEXTURE_EXTERNAL_OES;}
    private void frameAvailable(){callbacks.incrementAndGet();if(pending.getAndSet(true))coalesced.incrementAndGet();if(settings.mode==0)view.requestRender();}
    private void rgbaAvailable(android.media.ImageReader reader){RgbaCapture c=rgbaCapture;if(c!=null&&c.reader==reader)frameAvailable();}
    private RgbaCapture newRgbaCapture(int w,int h){return new RgbaCapture(w,h,CapturePolicy.hardwareImport(capturePath),this::rgbaAvailable);}
    private int inputTexture(){return rgbaInput&&rgbaCapture!=null?rgbaCapture.sourceTexture(tex):tex;}
    private boolean stagingAllocated;
    private int tex;private SuperResolution presentation;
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
    private int outW=1,outH=1,count,outputCount,generatedCount,repeatCount;private long since,lastTimestamp;private boolean valid,first;
    private final FrameTiming.Pacer displayClock=new FrameTiming.Pacer();private long sourceId,lastOriginal=-1;
    private volatile long pulseTime;private long usedPulse;private volatile int displayCap=60;
    private boolean generationPaused;private LsfgInterpolator lsfg;private final LsfgPacing lsfgPacing=new LsfgPacing();private long thermalPoll;private final ThermalGuard thermal=new ThermalGuard();private final GpuDiagnostics gpuDiagnostics=new GpuDiagnostics();
    private double period=33_333_333.;
    private volatile SessionLog log;private int gaps,originalSlots,lastTarget;private long maxGap,maxCapture,maxDraw,lastDraw,maxOutputGap,lastOutput;
    void sessionLog(SessionLog value){log=value;}
    private void event(String message){SessionLog v=log;if(v!=null)v.event(message);}
    boolean needsPulse(long frameTime){
        ImageQuality.Settings config=settings;
        if(config.mode<=0||!displayClock.claim(frameTime,FrameGeneration.cap(config.mode,displayCap),displayCap))return false;
        pulseTime=frameTime;return true;
    }
    void pauseGeneration(){event("pause");stopLsfg();if(rgbaCapture!=null)rgbaCapture.retireSyncImport(true);generationPaused=true;displayClock.reset();}
    private void stopLsfg(){if(lsfg!=null){lsfg.release();lsfg=null;if(presentation!=null)presentation.invalidateReuse();}lsfgPacing.resetCredit();}
    private boolean generationFault;
    private String lsfgBypass="off";
    private void scheduleLsfgWork(LsfgInterpolator owner){
        view.queueEvent(()->{
            if(!valid||resizing||generationPaused||settings.mode==0||lsfg!=owner||!owner.currentContext()||
                EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW).equals(EGL14.EGL_NO_SURFACE))return;
            try{owner.service(FrameGeneration.cap(settings.mode,displayCap),period);}
            catch(RuntimeException|LinkageError failure){event("lsfg_worker_error="+failure);stopLsfg();generationFault=true;listener.generationError(failure.toString());view.requestRender();}
        });
    }
    private void updateThermal(long now){
        if(now>=thermalPoll){thermalPoll=now+2_000_000_000L;android.os.PowerManager pm=view.getContext().getSystemService(android.os.PowerManager.class);thermal.observeTemperature(pm==null?0:pm.getCurrentThermalStatus(),SystemClock.elapsedRealtime());}
    }
    private boolean resumeWindow;
    void resumeGeneration(){
        event("resume");
        if(generationPaused){resetReport(SystemClock.elapsedRealtime());lastOutput=0;resumeWindow=true;}
        generationPaused=false;lsfgPacing.resetRate();displayClock.reset();view.requestRender();
    }
    void displayCap(int cap){displayCap=Math.max(1,cap);}
    GameRenderer(GLSurfaceView v,SharedPreferences p,int width,int height,Listener l){sourceWidth=width;sourceHeight=height;view=v;prefs=p;settingsChanged();frameSettings=settings;listener=l;rgbaInput=true;int stored=p.getInt(CapturePolicy.KEY,CapturePolicy.DEFAULT);boolean migrated=p.getBoolean(CapturePolicy.IMPORT_MIGRATION_KEY,false);boolean eligible=CapturePolicy.gpuOnly(true,android.os.Build.VERSION.SDK_INT,((android.app.ActivityManager)v.getContext().getSystemService(android.content.Context.ACTIVITY_SERVICE)).getDeviceConfigurationInfo().reqGlEsVersion>=0x30000,GpuNative.AVAILABLE);capturePath=CapturePolicy.migrate(stored,migrated,eligible);if(!migrated){SharedPreferences.Editor editor=p.edit().putBoolean(CapturePolicy.IMPORT_MIGRATION_KEY,true);if(capturePath!=stored)editor.putInt(CapturePolicy.KEY,capturePath);editor.apply();}}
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
    @Override public void onSurfaceChanged(GL10 gl,int width,int height){outW=width;outH=height;}
    @Override public void onDrawFrame(GL10 gl){
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glDisable(GLES20.GL_DITHER);GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glColorMask(true,true,true,true);
        if(!valid||(rgbaInput?rgbaCapture==null:texture==null)||resizing){clearOutput();return;}
        submissionId++;
        updateTrace();
        try{
            if(rgbaInput)rgbaCapture.checkAvailable();
            long now=System.nanoTime();long pulse=pulseTime;if(pulse>usedPulse){usedPulse=pulse;maxPulseDelay=Math.max(maxPulseDelay,now-pulse);}boolean fresh=false;
            ImageQuality.Settings config=settings;frameSettings=config;
            int grade=generationPaused?0:config.grade;int saturation=generationPaused?100:config.saturation;
            lastTarget=FrameGeneration.cap(config.mode,displayCap);
            // Consume the wake before checking readiness; a concurrent callback must not be erased.
            if(rgbaInput)pending.getAndSet(false);
            boolean captureDue=!rgbaInput||rgbaCapture.captureReady()&&(!rgbaCapture.synchronous()||stagingReady()); // Never wait for a busy upload texture.
            if(captureDue&&(rgbaInput||pending.getAndSet(false))){
                long ts;
                if(rgbaInput){long start=System.nanoTime();int timer=gpuDiagnostics.beginPass(10);try{if(rgbaCapture.synchronous()){ensureStaging(rgbaCapture);ts=rgbaCapture.uploadLatest(spareTex!=0?spareTex:tex,matrix);if(ts!=Long.MIN_VALUE){swapStaging();rgbaCapture.synchronousFrame();}}else ts=rgbaCapture.acquireAsync(matrix);}finally{if(timer!=0)gpuDiagnostics.endPass();}long duration=System.nanoTime()-start;maxCapture=Math.max(maxCapture,duration);if(duration>16_666_667L)captureSlow++;}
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
            // Stretch the central 16:9 region horizontally, only in final presentation.
            // Do not infer bars from dark pixels or change capture/LSFG geometry.
            lastStretch=stretch;
            android.graphics.Rect r=presentationFit(stretch);
            if(r.left!=0||r.top!=0||r.right!=outW||r.bottom!=outH)clearOutput();
            int qualityLevel=generationPaused?0:config.quality;
            int directTexture=inputTexture(),selected=directTexture,kind=-1;
            boolean lsfgSourceCopied=false;
            long presentedId=sourceId;float[] selectedMatrix=matrix;
            if(config.mode==0)generationFault=false;
            if(config.mode>0)updateThermal(now);
            lsfgBypass=config.mode==0?"off":generationPaused?"paused":generationFault?"fault":!es3||!rgbaInput?"unsupported":
                thermal.bypass()?"thermal":"none";
            boolean useLsfg="none".equals(lsfgBypass);
            if(!useLsfg){
                if(config.mode==0||generationPaused||generationFault||!es3||!rgbaInput){
                    stopLsfg();if(config.mode==0)lsfgPacing.resetWorkload();
                }else if(lsfg!=null)lsfg.suspend();
                if(fresh&&config.mode>0)lsfgPacing.baseline(period);
            }else{
                try{
                    // Native LSFG allocates scale-dependent resources at init.
                    // A selected scale applies to a session, never recreates it mid-game.
                    int scale=lsfg==null?lsfgPacing.accuracy(config.motionScale):lsfg.scale();
                    if(lsfg==null){
                        LsfgInterpolator candidate=new LsfgInterpolator(sourceWidth,sourceHeight,scale,lsfgPacing,this::scheduleLsfgWork);
                        if(candidate.ensure(LosslessFile.cachePath(view.getContext()),LosslessFile.digest(prefs))){lsfg=candidate;event("lsfg_init scale="+scale+" flow_divisor="+FrameTiming.flowDivisor(sourceWidth,sourceHeight,scale));}
                        else lsfgBypass="retiring";
                    }
                    if(lsfg!=null){
                        selected=lsfg.select(directTexture,matrix,sourceId,lastTimestamp,System.nanoTime(),lastTarget,period,lastOriginal,
                            rgbaCapture!=null&&rgbaCapture.gpuOnly()&&rgbaCapture.synchronous());
                        kind=lsfg.kind();presentedId=lsfg.selectedId();lsfgSourceCopied=lsfg.sourceCopied();
                        if(kind>=0)selectedMatrix=SuperResolution.IDENTITY;
                    }
                }catch(RuntimeException|LinkageError failure){
                    event("lsfg_error="+failure);stopLsfg();generationFault=true;listener.generationError(failure.toString());
                    selected=directTexture;selectedMatrix=matrix;kind=-1;presentedId=sourceId;
                }
            }
            boolean synth=kind==2,original=(kind==1||kind<0)&&presentedId>lastOriginal;
            if(original){lastOriginal=presentedId;originalSlots++;}
            if(synth)generatedCount++;else if(!original)repeatCount++;
            if(config.mode>0||original)markOutput(now);
            gpuDiagnostics.noteOutput(synth?2:original?1:3);
            if(tracing&&fresh){
                integrity.capture(directTexture,matrix,0,lastTimestamp,rgbaCapture);
                if(!synth&&presentedId==sourceId)integrity.selected(selected,selectedMatrix,false,lastTimestamp,lastTimestamp,0,submissionId);
            }
            present(selected,rgbaInput,selectedMatrix,qualityLevel,config.qualityMode,grade,saturation,r,kind==0||kind==1?presentedId:-1);
            // Submit the next pair immediately after the final output read,
            // ahead of log/evidence GPU work; no change to AHB fence ownership.
            if(useLsfg&&lsfg!=null){
                try{
                    lsfg.afterPresent(lastTarget,period);
                }catch(RuntimeException|LinkageError failure){
                    event("lsfg_after_present_error="+failure);stopLsfg();generationFault=true;listener.generationError(failure.toString());
                }
            }
            if(frameLog!=null)frameLog.frame("kind="+(synth?"lsfg":original?"direct":"repeat")+" submission_id="+submissionId+" monotonic_ns="+System.nanoTime()+" source_id="+sourceId+" source_pts_ns="+lastTimestamp+" texture="+selected+" presented_source_id="+presentedId+" presented_pts_ns="+(kind>=0&&lsfg!=null?lsfg.selectedStamp():lastTimestamp)+" fresh="+fresh+" capture_age_us="+(System.nanoTime()-captureArrival)/1000);
            if(tracing&&fresh&&evidence.due(System.nanoTime())){
                // External OES cannot be attached as a read FBO; the final viewport is still valid evidence.
                evidence.capture(submissionId,System.nanoTime(),sourceWidth,sourceHeight,rgbaInput?directTexture:0,0,0,0,0,0,0,
                    r.left,outH-r.bottom,r.width(),r.height(),"direct="+(!synth&&presentedId==sourceId)+" source_pts_ns="+lastTimestamp+" texture="+selected+" presented_source_id="+presentedId);
            }
            if(rgbaInput&&rgbaCapture!=null)rgbaCapture.sealSource();
            // Protect staging writes and every actual source read. An internal
            // LSFG output on an empty capture tick does not touch staging.
            finishDraw(now,captureDue||fresh||kind<0||lsfgSourceCopied);report();
        }catch(RuntimeException e){event("render error "+e);valid=false;listener.error("GPU: "+e.getMessage());}finally{
            gpuDiagnostics.endFrame();
            // WHEN_DIRTY consumes one render request, not one request per ready image.
            // A coalesced callback or busy staging fence must not strand the mailbox.
            RgbaCapture capture=rgbaCapture;
            if(valid&&!resizing&&capture!=null&&capture.hasPendingWork()){
                pending.set(true);
                if(settings.mode==0){
                    if(capture.synchronous())view.postDelayed(view::requestRender,4);
                    else view.requestRender();
                }
            }
        }
    }

    private void clearOutput(){GLES20.glViewport(0,0,outW,outH);GLES20.glClearColor(0,0,0,1);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);}
    private android.graphics.Rect presentationFit(boolean stretch){
        long dimensions=windowSize;
        if(cachedFit==null||fitWindow!=dimensions||fitOutW!=outW||fitOutH!=outH||fitSourceW!=sourceWidth||fitSourceH!=sourceHeight||fitStretch!=stretch){
            android.opengl.Matrix.setIdentityM(cropTransform,0);
            if(stretch){float inset=UpscaleGeometry.stretchInset(sourceWidth,sourceHeight);cropTransform[0]=1f-2f*inset;cropTransform[12]=inset;}
            cachedFit=fitPresentation(outW,outH,(int)(dimensions>>>32),(int)dimensions,sourceWidth,sourceHeight,stretch);
            fitWindow=dimensions;fitOutW=outW;fitOutH=outH;fitSourceW=sourceWidth;fitSourceH=sourceHeight;fitStretch=stretch;
        }
        return cachedFit;
    }
    private void present(int texture,boolean rgba,float[] transform,int level,int qualityMode,int grade,int saturation,android.graphics.Rect r,long heldOriginal){
        presentation.render(texture,rgba,transform,cropTransform,sourceWidth,sourceHeight,level,qualityMode,saturation/100f,grade,r.left,outH-r.bottom,r.width(),r.height(),gpuDiagnostics,heldOriginal);
        String failure=presentation.takeFailure();if(failure!=null)event("fsr1_error="+failure);
        if(tracing)integrity.output(r.left,outH-r.bottom,r.width(),r.height(),submissionId);
    }
    private boolean acceptSource(long ts,long now){
        if(ts==Long.MIN_VALUE||ts==lastTimestamp)return false;
        long old=lastTimestamp;if(!first)event("source transform="+java.util.Arrays.toString(matrix));
        lastTimestamp=ts;sourceId++;count++;captureArrival=rgbaInput?rgbaCapture.captureArrival():now;if(captureArrival<=0||captureArrival>System.nanoTime())captureArrival=now;
        if(frameLog!=null&&old!=Long.MIN_VALUE&&ts<old)frameLog.event("AUTO_CAPTURE_PTS_REVERSED submission_id="+submissionId+" sample_ns="+System.nanoTime()+" pts_ns="+ts+" previous_pts_ns="+old);
        if(frameLog!=null)frameLog.frame("kind=capture submission_id="+submissionId+" source_id="+sourceId+" pts_ns="+ts+" previous_pts_ns="+old+" arrival_ns="+captureArrival+" monotonic_ns="+System.nanoTime()+" texture="+inputTexture()+" size="+sourceWidth+"x"+sourceHeight+" rgba="+rgbaInput+" staging_fence="+(spareFence!=0));maxCaptureToRender=Math.max(maxCaptureToRender,Math.max(0,System.nanoTime()-captureArrival));
        if(first){long delta=ts-old;maxGap=Math.max(maxGap,delta);if(delta>period*1.65)gaps++;
            if(log!=null&&delta>55_000_000L)event((resumeWindow?"resume_gap":"source_gap")+" gap_us="+delta/1000+" pts_us="+ts/1000+" age_us="+(System.nanoTime()-captureArrival)/1000);
            if(delta>=6_000_000L&&delta<=100_000_000L){double weight=(delta>period*1.5||delta<period*.65)?.055:.18;period=period*(1.-weight)+delta*weight;}
        }else{first=true;resizeWaitUntil=0;if(retiredCapture!=null){event("resize first frame "+sourceWidth+"x"+sourceHeight);retiredCapture.close();retiredCapture=null;}listener.frame(0,0,0);}
        return true;
    }
    private void markOutput(long now){outputCount++;if(lastOutput!=0)maxOutputGap=Math.max(maxOutputGap,now-lastOutput);lastOutput=now;}
    private void finishDraw(long start,boolean stagingUsed){if(tracing)pollDrawFences(++diagnosticFrame%30==0);else if(diagnosticFrame!=0){clearDrawFences();diagnosticFrame=0;}if(stagingUsed&&es3&&rgbaInput&&spareTex!=0&&rgbaCapture!=null&&rgbaCapture.synchronous()){if(texFence!=0)GLES30.glDeleteSync(texFence);texFence=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);texFenceAt=System.nanoTime();}if(rgbaCapture!=null)rgbaCapture.pollImport();long end=System.nanoTime();maxDraw=Math.max(maxDraw,end-start);if(end-start>16_666_667L)drawSlow++;lastDraw=end;}
    private void report(){
        long now=SystemClock.elapsedRealtime(),elapsed=now-since;
        if(elapsed>=1000){
            int in=Math.round(count*1000f/elapsed),out=Math.round(outputCount*1000f/elapsed),fg=Math.round(generatedCount*1000f/elapsed);
            int useful=Math.round((originalSlots+generatedCount)*1000f/elapsed);
            boolean actual=gpuDiagnostics.hasActualOutput();
            if(actual){out=Math.round(gpuDiagnostics.actualOutput()*1000f/elapsed);useful=Math.round(gpuDiagnostics.actualUseful()*1000f/elapsed);fg=Math.round(gpuDiagnostics.actualSynth()*1000f/elapsed);}
            listener.frame(in,useful,fg);
            SessionLog v=log;
            String lsfgStats=v!=null?lsfgPacing.takeStats():"";
            String gpuStats=v!=null?gpuDiagnostics.takeStats():"";
            if(v==null){gpuDiagnostics.resetWindow();lsfgPacing.resetStats();}
            if(v!=null)v.sample("in="+in+" out="+out+" fg="+fg+" window="+(resumeWindow?"resume":"play")+" mode="+frameSettings.mode+" cap="+lastTarget+" fg_synthesis="+(lsfg==null||!"none".equals(lsfgBypass)?"off":"lsfg_vk")+" useful_fps="+useful+" fps_basis="+(actual?"egl_present":"submission")+" lsfg_bypass="+lsfgBypass+" lsfg_state="+(lsfg==null?"off":lsfg.state())+lsfgStats+" repeat_slots="+repeatCount+" capture_path="+CapturePolicy.label(capturePath)+" src="+sourceWidth+"x"+sourceHeight+" dst="+outW+"x"+outH+" quality="+frameSettings.quality+" quality_mode="+(frameSettings.qualityMode==AIQuality.FSR1?"fsr1":"normal")+" sat="+frameSettings.saturation+" stretch="+lastStretch+" original_slots="+originalSlots+" gaps="+gaps+" source_period_us="+(long)(period/1000)+" capture_cpu_max_us="+maxCapture/1000+" draw_cpu_max_us="+maxDraw/1000+" pulse_delay_max_us="+maxPulseDelay/1000+" staging_busy="+gpuBusy+" output_gap_max_us="+maxOutputGap/1000+" gap_max_us="+maxGap/1000+" capture_to_render_max_us="+maxCaptureToRender/1000+" capture_callbacks="+callbacks.getAndSet(0)+" coalesced_callbacks="+coalesced.getAndSet(0)+gpuStats+(tracing?evidence.stats()+integrity.stats()+" draw_fence_observed_p95_us="+observedPercentile(.95)+" draw_fence_n="+drawFenceSamples:" integrity=disabled_live")+(rgbaCapture==null?"":rgbaCapture.takeStats()));
            resetReport(now);
            resumeWindow=false;
        }
    }
    private void resetReport(long now){
        count=outputCount=generatedCount=repeatCount=gaps=originalSlots=captureEmpty=captureSlow=drawSlow=gpuBusy=gpuFenceSamples=0;
        maxGap=maxCapture=maxDraw=maxOutputGap=maxPulseDelay=maxCaptureToRender=gpuFenceMax=drawFenceMax=0;
        drawFenceSamples=drawFenceDropped=drawFenceObservedCount=0;since=now;
    }
    private void resetTiming(){cachedFit=null;if(presentation!=null)presentation.invalidateReuse();stopLsfg();lsfgPacing.resetWorkload();lsfgPacing.resetRate();displayClock.reset();diagnosticFrame=0;captureArrival=lastOutput=sourceId=usedPulse=0;lastTimestamp=Long.MIN_VALUE;lastOriginal=-1;period=33_333_333.;lastTarget=0;resetReport(SystemClock.elapsedRealtime());}
    // GL-thread only. Keep the same SurfaceTexture and EGL context on normal rotation.
    Surface prepareResize(int w,int h){
        evidence.release();integrity.release();event("resize "+w+"x"+h);resizing=true;resizeWaitUntil=0;boolean changed=w!=sourceWidth||h!=sourceHeight;sourceWidth=w;sourceHeight=h;first=false;pending.set(false);
        resetTiming();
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
    // SurfaceFlinger scales the fixed session-sized buffer to the actual window.
    // Fit in physical coordinates first so letterbox and touch agree on wide screens.
    static android.graphics.Rect fitPresentation(int bw,int bh,int vw,int vh,int sw,int sh,boolean stretch){
        if(stretch||vw<=0||vh<=0)return fit(bw,bh,sw,sh,stretch);
        android.graphics.Rect r=fit(vw,vh,sw,sh,false);
        return new android.graphics.Rect(Math.round(r.left*bw/(float)vw),Math.round(r.top*bh/(float)vh),Math.round(r.right*bw/(float)vw),Math.round(r.bottom*bh/(float)vh));
    }
    private static int shader(int type,String src){int id=GLES20.glCreateShader(type);GLES20.glShaderSource(id,src);GLES20.glCompileShader(id);int[] ok=new int[1];GLES20.glGetShaderiv(id,GLES20.GL_COMPILE_STATUS,ok,0);if(ok[0]==0){String msg=GLES20.glGetShaderInfoLog(id);GLES20.glDeleteShader(id);throw new IllegalStateException(msg);}return id;}
    static int link(String v,String f){int a=shader(GLES20.GL_VERTEX_SHADER,v),b=shader(GLES20.GL_FRAGMENT_SHADER,f),p=GLES20.glCreateProgram();GLES20.glAttachShader(p,a);GLES20.glAttachShader(p,b);GLES20.glLinkProgram(p);GLES20.glDeleteShader(a);GLES20.glDeleteShader(b);int[] ok=new int[1];GLES20.glGetProgramiv(p,GLES20.GL_LINK_STATUS,ok,0);if(ok[0]==0)throw new IllegalStateException(GLES20.glGetProgramInfoLog(p));return p;}
    void release(){stopLsfg();stagingAllocated=false;evidence.release();integrity.release();gpuDiagnostics.reset();lastStretch=false;valid=false;resizeWaitUntil=0;pending.set(false);if(rgbaCapture!=null){rgbaCapture.close();rgbaCapture=null;}if(retiredCapture!=null){retiredCapture.close();retiredCapture=null;}if(GpuNative.AVAILABLE)GpuNative.releaseImports();if(surface!=null){if(!rgbaInput)surface.release();surface=null;}if(texture!=null){texture.setOnFrameAvailableListener(null);texture.release();texture=null;}if(presentation!=null){presentation.release();presentation=null;}clearStaging();clearDrawFences();if(tex!=0)GLES20.glDeleteTextures(1,new int[]{tex},0);if(spareTex!=0)GLES20.glDeleteTextures(1,new int[]{spareTex},0);tex=spareTex=0;}
}
