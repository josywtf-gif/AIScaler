package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES30;
import java.nio.*;
import java.util.function.Consumer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** GLES owns import/copy/queries; one worker owns all Vulkan operations.
 * AHB input/output ownership crosses APIs only behind completion fences.
 * One active pair and a bounded FIFO of real originals. No generated-image copy.
 * Vulkan output AHBs stay exclusively readable by GLES until the last selected phase is drawn.
 */
final class LsfgInterpolator {
    private static final ExecutorService GPU=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"AIScaler-LSFG");t.setDaemon(true);return t;});
    private static LsfgInterpolator owner;
    private static boolean quarantined;
    private static synchronized boolean claim(LsfgInterpolator s){
        if(quarantined)throw new IllegalStateException("Предыдущий Vulkan-контекст не освободил буферы");
        if(owner!=null)return false;owner=s;return true;
    }
    private static synchronized void relinquish(LsfgInterpolator s,boolean safe){if(owner==s){if(safe)owner=null;else quarantined=true;}}
    private static final int INIT=0,IDLE=1,BUSY=3,READY=4,FAILED=-1;
    private static final String V="attribute vec2 aPos;attribute vec2 aUV;varying highp vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    private static final String COPY="precision mediump float;varying highp vec2 vUV;uniform sampler2D image;uniform highp mat4 uMatrix;void main(){gl_FragColor=texture2D(image,(uMatrix*vec4(vUV,0.,1.)).xy);}";
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final LsfgPacing planner;
    private final int width,height,scale;
    private final int[] textures=new int[2+LsfgPacing.MAX_PHASES],inputFbos=new int[2],queries=new int[1],result=new int[1];
    private long handle;
    private int copy,copyPos,copyUv,copyImage,copyMatrix,scene,scenePos,sceneA,sceneB;
    private int probeFbo,probeBuffer;
    private volatile int phase=INIT;
    private int cutResult;
    private android.opengl.EGLContext glContext;
    private volatile boolean retired;
    private volatile String error;
    private volatile long cost,fenceWait,jobFinished;
    private long pairStarted,pairStartStamp=Long.MIN_VALUE,primeUntil;
    private boolean needsPrime=true;
    private double pairPeriod;
    private boolean suspended,rateDirect;
    private long started,checkStarted,jobId=-1,jobStamp=Long.MIN_VALUE,acceptedId=-1,acceptedStamp=Long.MIN_VALUE,pairStartId=-1,lastSeenId=-1,rateId=-1;
    private int submitted,current,mask,remainingMask,warm=3,jobFps,outputTarget;
    private boolean dropped,batchStarted,sourceCopied,copyUniformsSet;
    private boolean nativeBlit=true,sourceBlit=true;
    private int sourceReadFbo,sourceReadTex;
    private final float[] lastCopyMatrix=new float[16];
    private int selectedKind;private long selectedId,selectedStamp=Long.MIN_VALUE;
    private final Consumer<LsfgInterpolator> wake;
    private static final class Slot {
        int tex,fbo; long id=-1,stamp=Long.MIN_VALUE;
    }
    // Only real images require independent GLES storage. Rotate these roles instead
    // of blitting an original again at presentation time.
    private Slot held=new Slot(),pair=new Slot();
    private final LsfgPacing.OriginalQueue<Slot> originals=new LsfgPacing.OriginalQueue<>();
    private boolean pairPending,originalDue;
    LsfgInterpolator(int w,int h,int scale,LsfgPacing planner,Consumer<LsfgInterpolator> wake){
        width=w;height=h;this.scale=scale;this.planner=planner;this.wake=wake;
        quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
    }
    int scale(){return scale;}
    String state(){if(rateDirect)return "native_rate";switch(phase){case INIT:return "init";case IDLE:return "idle";case BUSY:return "busy";case READY:return "ready";default:return "failed";}}
    // Thermal/pause bypass must never publish an in-flight batch on resume.
    void suspend(){
        if(suspended)return;
        suspended=true;
        originals.clear();pairPending=originalDue=false;needsPrime=true;primeUntil=0;
        if(phase==READY){recordCompletion();phase=IDLE;mask=0;}
        else if(phase==BUSY)dropped=true;
        held.id=-1;held.stamp=Long.MIN_VALUE;acceptedId=-1;acceptedStamp=Long.MIN_VALUE;
        lastSeenId=-1;remainingMask=0;warm=3;planner.resetCredit();
    }
    private void recordCompletion(){
        if(!batchStarted){planner.completed(cost,fenceWait,Math.max(0,cost-fenceWait));batchStarted=true;}
    }
    boolean sourceCopied(){return sourceCopied;}
    int kind(){return selectedKind;} // 0 repeated, 1 original, 2 newly synthesized, -1 direct texture
    long selectedId(){return selectedId;}
    long selectedStamp(){return selectedStamp;}
    boolean currentContext(){return !retired&&glContext!=null&&glContext.equals(android.opengl.EGL14.eglGetCurrentContext());}
    boolean ensure(String directory,String digest){
        if(handle!=0)return true;
        if(!claim(this))return false;
        glContext=android.opengl.EGL14.eglGetCurrentContext();
        try{
            if(directory==null||digest.length()!=64)throw new IllegalStateException("Загрузите Lossless.dll");
            copy=GameRenderer.link(V,COPY);copyPos=attr(copy,"aPos");copyUv=attr(copy,"aUV");copyImage=u(copy,"image");copyMatrix=u(copy,"uMatrix");
            scene=GameRenderer.link(V,LsfgScene.FRAGMENT);scenePos=attr(scene,"aPos");sceneA=u(scene,"a");sceneB=u(scene,"b");
            GLES30.glGenQueries(1,queries,0);
            int[] tmp=new int[1];
            // Independent, tiny scene probe (never samples a Vulkan output).
            GLES20.glGenRenderbuffers(1,tmp,0);probeBuffer=tmp[0];
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER,probeBuffer);
            GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER,GLES30.GL_R8,1,1);
            GLES20.glGenFramebuffers(1,tmp,0);probeFbo=tmp[0];
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,probeFbo);
            GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_RENDERBUFFER,probeBuffer);
            if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("LSFG probe FBO");
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER,0);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
            allocateSlot(held);allocateSlot(pair);
            for(int i=0;i<LsfgPacing.ORIGINAL_QUEUE_CAPACITY;i++){
                Slot slot=new Slot();originals.recycle(slot);allocateSlot(slot);
            }
            handle=LsfgNative.create(width,height);
            if(handle==0)throw new IllegalStateException("LSFG AHB allocation");
            for(int i=0;i<textures.length;i++)textures[i]=LsfgNative.texture(handle,i);
            for(int i=0;i<2;i++)inputFbos[i]=LsfgNative.inputFbo(handle,i);
            long h=handle;started=System.nanoTime();phase=INIT;
            GPU.execute(()->{try{if(!retired){LsfgNative.init(h,directory,digest,FrameTiming.flowDivisor(width,height,scale));phase=IDLE;if(!retired)wake.accept(this);}}catch(RuntimeException|LinkageError failure){error=failure.toString();phase=FAILED;}});
            return true;
        }catch(RuntimeException|LinkageError failure){release();throw new IllegalStateException("LSFG: "+failure.getMessage(),failure);}
    }
    private static int attr(int program,String key){return GLES20.glGetAttribLocation(program,key);}
    private static int u(int program,String key){return GLES20.glGetUniformLocation(program,key);}
    private void draw(int pos,int uv){
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,0);
        quad.position(0);GLES20.glEnableVertexAttribArray(pos);GLES20.glVertexAttribPointer(pos,2,GLES20.GL_FLOAT,false,16,quad);
        if(uv>=0){quad.position(2);GLES20.glEnableVertexAttribArray(uv);GLES20.glVertexAttribPointer(uv,2,GLES20.GL_FLOAT,false,16,quad);}
        try{GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);}
        finally{GLES20.glDisableVertexAttribArray(pos);if(uv>=0)GLES20.glDisableVertexAttribArray(uv);}
    }
    private void copy(int fbo,int texture,float[] transform){
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo);GLES20.glViewport(0,0,width,height);
        GLES20.glDisable(GLES20.GL_BLEND);GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glDisable(GLES20.GL_DEPTH_TEST);
        GLES20.glDisable(GLES20.GL_STENCIL_TEST);GLES20.glDisable(GLES20.GL_DITHER);GLES20.glColorMask(true,true,true,true);
        GLES20.glUseProgram(copy);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture);
        if(!copyUniformsSet)GLES20.glUniform1i(copyImage,0);
        if(!copyUniformsSet||!java.util.Arrays.equals(lastCopyMatrix,transform)){
            GLES20.glUniformMatrix4fv(copyMatrix,1,false,transform,0);
            System.arraycopy(transform,0,lastCopyMatrix,0,16);
        }
        copyUniformsSet=true;
        try{draw(copyPos,copyUv);}finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    // Both FBOs are complete, same-size RGBA8 and GLES owns the input AHB
    // here (IDLE). The source slot has already applied the capture transform.
    // An exact nearest blit avoids a second textured draw; retain shader fallback.
    private void copyPairToNative(Slot slot,int fbo){
        if(nativeBlit){
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glDisable(GLES20.GL_DITHER);
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER,slot.fbo);
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER,fbo);
            GLES30.glBlitFramebuffer(0,0,width,height,0,0,width,height,GLES20.GL_COLOR_BUFFER_BIT,GLES20.GL_NEAREST);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
            if(GLES20.glGetError()==GLES20.GL_NO_ERROR){planner.inputCopy(true);return;}
            nativeBlit=false;
        }
        copy(fbo,slot.tex,SuperResolution.IDENTITY);planner.inputCopy(false);
    }
    // Only the synchronous GPU-only capture path supplies renderer-owned,
    // same-size RGBA8 staging textures. Keep transformed/compatibility paths
    // on the existing shader. The staging fence still covers this read.
    private void copySourceToSlot(Slot slot,int texture,float[] transform,boolean exactSource){
        if(sourceBlit&&LsfgPacing.exactSourceCopy(exactSource,transform)){
            if(sourceReadFbo==0){
                int[] id=new int[1];GLES20.glGenFramebuffers(1,id,0);sourceReadFbo=id[0];
            }
            if(sourceReadFbo!=0){
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER,sourceReadFbo);
                boolean complete=true;
                if(sourceReadTex!=texture){
                    GLES30.glFramebufferTexture2D(GLES30.GL_READ_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,texture,0);
                    complete=GLES30.glCheckFramebufferStatus(GLES30.GL_READ_FRAMEBUFFER)==GLES20.GL_FRAMEBUFFER_COMPLETE;
                    if(complete)sourceReadTex=texture;
                }
                if(complete){
                    GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glDisable(GLES20.GL_DITHER);
                    GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER,slot.fbo);
                    GLES30.glBlitFramebuffer(0,0,width,height,0,0,width,height,GLES20.GL_COLOR_BUFFER_BIT,GLES20.GL_NEAREST);
                }
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
                int error=GLES20.glGetError();
                if(complete&&error==GLES20.GL_NO_ERROR){planner.sourceCopy(true);return;}
            }
            // Driver-specific FBO/blit failure: disable this fast path for
            // this context, never change the selected frame or its ownership.
            sourceBlit=false;
            if(sourceReadFbo!=0){GLES20.glDeleteFramebuffers(1,new int[]{sourceReadFbo},0);sourceReadFbo=sourceReadTex=0;}
        }
        copy(slot.fbo,texture,transform);planner.sourceCopy(false);
    }
    private void allocateSlot(Slot slot){
        int[] tmp=new int[1];
        GLES20.glGenTextures(1,tmp,0);slot.tex=tmp[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,slot.tex);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES30.GL_RGBA8,width,height,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
        GLES20.glGenFramebuffers(1,tmp,0);slot.fbo=tmp[0];
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,slot.fbo);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,slot.tex,0);
        if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("LSFG original FBO");
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
    }
    private void deleteSlot(Slot slot){
        if(slot.fbo!=0)GLES20.glDeleteFramebuffers(1,new int[]{slot.fbo},0);
        if(slot.tex!=0)GLES20.glDeleteTextures(1,new int[]{slot.tex},0);
    }
    private void offerInput(int texture,float[] matrix,long id,long stamp,boolean exactSource){
        if(originals.full())planner.discard("original_fifo_overflow");
        Slot slot=originals.acquire();originals.offer(slot);
        sourceCopied=true;copySourceToSlot(slot,texture,matrix,exactSource);slot.id=id;slot.stamp=stamp;
        lastSeenId=id;
    }
    private void startNext(int fps,double period){
        if(phase!=IDLE||pairPending||originals.empty())return;
        pair=originals.take(pair);pairPending=true;
        startPair(pair,fps,period);
    }
    // The pair's real B is never sampled from a Vulkan-owned input AHB.
    private void promotePair(boolean due){
        Slot spare=held;held=pair;pair=spare;pairPending=false;originalDue=due;
    }
    private int selectHeld(long previous){
        selectedId=held.id;selectedStamp=held.stamp;
        selectedKind=held.id>previous?1:0;return held.tex;
    }
    private int direct(int tex,long id,long stamp){
        selectedKind=-1;selectedId=id;selectedStamp=stamp;return tex;
    }
    private void bindProbe(int program,int a,int b){
        GLES20.glUseProgram(program);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,textures[1-current]);GLES20.glUniform1i(a,0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,textures[current]);GLES20.glUniform1i(b,1);
    }
    private void probe(){
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,probeFbo);GLES20.glColorMask(false,false,false,false);
        try{
            // Always generate the credited phases, including identical source images.
            // Only a scene discontinuity is a reason to suppress interpolation.
            GLES20.glViewport(0,0,1,1);bindProbe(scene,sceneA,sceneB);
            GLES30.glBeginQuery(GLES30.GL_ANY_SAMPLES_PASSED,queries[0]);try{draw(scenePos,-1);}finally{GLES30.glEndQuery(GLES30.GL_ANY_SAMPLES_PASSED);}
        }finally{GLES20.glColorMask(true,true,true,true);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);}
        checkStarted=System.nanoTime();cutResult=-1;
    }
    private int query(int i){
        GLES30.glGetQueryObjectuiv(queries[i],GLES30.GL_QUERY_RESULT_AVAILABLE,result,0);
        if(result[0]==0)return -1;
        GLES30.glGetQueryObjectuiv(queries[i],GLES30.GL_QUERY_RESULT,result,0);return result[0];
    }
    private void submit(int selected){
        long h=handle,fence=LsfgNative.fence(h);
        if(fence==0)throw new IllegalStateException("LSFG input fence");
        mask=selected;remainingMask&=selected;batchStarted=false;started=System.nanoTime();phase=BUSY;submitted++;planner.submitted(selected);
        GPU.execute(()->{long start=System.nanoTime();try{
            fenceWait=LsfgNative.generate(h,fence,selected);jobFinished=System.nanoTime();cost=jobFinished-start;phase=READY;
            if(!retired)wake.accept(this);
        }catch(RuntimeException|LinkageError failure){error=failure.toString();phase=FAILED;}});
    }
    private void startPair(Slot input,int fps,double period){
        long id=input.id,stamp=input.stamp;
        if(id<=acceptedId)throw new IllegalStateException("LSFG source order");
        dropped=false;remainingMask=0;mask=0;
        if(LsfgPacing.gap(acceptedStamp,stamp)){warm=LsfgPacing.gapWarmPairs();planner.resetCredit();needsPrime=true;}
        else if(acceptedId>=0&&id!=acceptedId+1){
            // Never interpolate across a real captured frame lost to FIFO overflow.
            warm=Math.max(warm,2);planner.resetCredit();
        }
        pairStartId=acceptedId;pairStartStamp=acceptedStamp;pairStarted=System.nanoTime();primeUntil=0;
        pairPeriod=pairStartStamp!=Long.MIN_VALUE&&stamp>pairStartStamp&&stamp-pairStartStamp<=100_000_000L?stamp-pairStartStamp:period;
        acceptedId=jobId=id;acceptedStamp=jobStamp=stamp;jobFps=fps;
        current=submitted&1;
        copyPairToNative(input,inputFbos[current]);
        if(warm>0){warm--;submit(0);return;}
        // Smooth input rate drives fractional credit; real PTS still locates each phase.
        mask=planner.mask(planner.sourcePeriod(period),fps);remainingMask=mask;
        if(mask==0){submit(0);return;}
        if(needsPrime)primeUntil=pairStarted+LsfgPacing.initialLead(fps,planner.sourcePeriod(period));
        // The same EGL fence covers the input copy and the scene query.
        // Generate speculatively; never expose output before the guard approves it.
        probe();submit(mask);
    }
    private void pollScene(long now){
        if(mask==0||cutResult>=0)return;
        int result=query(0);
        if(result<0){
            // Native completion implies the producer EGL fence has signaled.
            // If the driver still cannot report the query, fail closed, not stalled.
            if(phase!=READY)return;
            planner.discard("scene_probe_unavailable");result=1;
        }else if(!LsfgPacing.sceneApproved(result))planner.cut();
        cutResult=result;planner.probe(Math.max(0,now-checkStarted));
        if(!LsfgPacing.sceneApproved(result)){
            dropped=true;remainingMask=0;warm=Math.max(warm,LsfgPacing.cutWarmPairs());
            // Preserve the fractional remainder, not any missed phase debt.
        }
    }
    // Native completion releases foreign ownership. Keep the output AHBs in READY
    // until their final GLES read has been issued; never recycle on a worker callback.
    void service(int fps,double period){
        if(retired||suspended)return;
        if(phase==FAILED)throw new IllegalStateException(error);
        if(outputTarget!=fps){
            outputTarget=fps;needsPrime=true;primeUntil=0;
            if(pairPending){dropped=true;remainingMask=0;}
            planner.resetCredit();
        }
        // No driver query polling while Vulkan is busy. Its completed input
        // fence covers the scene draw; the guard still runs before publication.
        if(phase==READY){
            pollScene(System.nanoTime());
            if(!batchStarted){
                recordCompletion();
                if(pairPending&&!dropped&&jobFps==fps&&mask!=0&&LsfgPacing.sceneApproved(cutResult)&&pairStartStamp!=Long.MIN_VALUE){
                    planner.feedback(Math.max(cost,jobFinished-pairStarted),fps,mask,pairPeriod,System.nanoTime(),false);
                    for(int i=0;i<Integer.bitCount(mask);i++)planner.readyPhase();
                }
            }
            if(!pairPending){mask=remainingMask=0;phase=IDLE;}
        }
        startNext(fps,period);
    }
    int select(int tex,float[] transform,long id,long stamp,long now,int fps,double period,long previous,boolean exactSource){
        sourceCopied=false;
        if(phase==FAILED)throw new IllegalStateException(error);
        if(phase==INIT){
            if(now-started>12_000_000_000L)throw new IllegalStateException("Тайм-аут запуска LSFG");
            return direct(tex,id,stamp);
        }
        if(phase==BUSY&&now-started>350_000_000L)throw new IllegalStateException("Тайм-аут Vulkan");
        // Source already meeting the selected refresh needs no interpolation.
        // This is a rate decision, not an image-identity/inactivity shortcut.
        boolean freshRate=id!=rateId;rateId=id;
        if(freshRate)planner.observeSource(stamp);
        rateDirect=planner.rateBypass(planner.sourcePeriod(period),fps,freshRate);
        if(rateDirect){
            suspend();return direct(tex,id,stamp);
        }
        suspended=false;
        service(fps,period);
        // After a native-rate/thermal bypass, do not enqueue frames that are
        // being displayed directly while the retired Vulkan job still owns its buffers.
        if(held.id<0&&!pairPending&&phase==BUSY){originals.clear();return direct(tex,id,stamp);}
        if(id>lastSeenId)offerInput(tex,transform,id,stamp,exactSource);
        startNext(fps,period);
        planner.queueDepth(originals.size(),(pairPending?1+Integer.bitCount(remainingMask):0)+(originalDue?1:0),
            pairPending?Math.max(0,now-pairStarted):0);
        // After the last synthetic phase, the next real B has priority, even
        // if the next native pair is already complete.
        if(originalDue){originalDue=false;return selectHeld(previous);}
        if(pairPending){
            boolean ordered=!dropped&&jobFps==fps&&LsfgPacing.followsOriginal(pairStartId,previous)
                &&held.id==pairStartId&&held.stamp==pairStartStamp&&pair.stamp>held.stamp;
            // Fill the look-ahead once, only while the real A is still held.
            // Subsequent jobs start immediately after the previous GLES read.
            if(ordered&&remainingMask!=0&&LsfgPacing.primeWait(needsPrime,now,primeUntil,
                phase==READY&&batchStarted&&LsfgPacing.sceneApproved(cutResult),!originals.empty()))return selectHeld(previous);
            int decision=LsfgPacing.nextPhase(mask,remainingMask,phase==READY&&batchStarted&&LsfgPacing.sceneApproved(cutResult),
                ordered,Math.max(0,now-pairStarted),fps,pairPeriod,!originals.empty());
            if(decision>=0){
                needsPrime=false;primeUntil=0;remainingMask&=~(1<<decision);
                selectedKind=2;selectedId=jobId;selectedStamp=LsfgPacing.phaseStamp(pairStartStamp,jobStamp,mask,decision);
                planner.presented();return textures[2+decision];
            }
            if(decision==LsfgPacing.SKIP){
                // Only the expired phase is lost. Remaining native phases
                // retain their original native uniforms and chronological order.
                remainingMask&=remainingMask-1;planner.discard("phase_slot_missed");
                return selectHeld(previous);
            }
            if(decision==LsfgPacing.ORIGINAL){
                if(!dropped&&mask!=0&&(phase!=READY||remainingMask!=0))planner.discard("phase_deadline_or_order");
                dropped=true;remainingMask=0;promotePair(false);
                service(fps,period);
                return selectHeld(previous);
            }
        }
        // A busy worker retains queued originals in order. Never jump ahead
        // of the Vulkan history merely because its previous job is still retiring.
        // The bounded FIFO and existing worker timeout limit genuine overload.
        return held.id<0?direct(tex,id,stamp):selectHeld(previous);
    }
    // Called strictly AFTER SGSR has issued the selected texture read.
    // The next submission's EGL fence includes that read. Do not retain or
    // repeat a synthetic texture while the reusable AHBs belong to Vulkan.
    void afterPresent(int fps,double period){
        if(retired||suspended)return;
        if(selectedKind==2&&remainingMask==0&&phase==READY&&pairPending){
            promotePair(true);
        }
        service(fps,period);
    }
    void release(){
        if(retired)return;retired=true;
        boolean sameContext=glContext!=null&&glContext.equals(android.opengl.EGL14.eglGetCurrentContext());
        if(handle!=0){
            long h=handle;handle=0;long retirement=0;
            try{if(sameContext)retirement=LsfgNative.fence(h);}catch(RuntimeException|LinkageError ignored){}
            final long f=retirement;
            try{LsfgNative.releaseGl(h,sameContext);}
            finally{GPU.execute(()->{boolean safe=false;try{safe=LsfgNative.retire(h,f);}finally{relinquish(this,safe);}});}
        }else relinquish(this,true);
        if(!sameContext)return;
        if(sourceReadFbo!=0)GLES20.glDeleteFramebuffers(1,new int[]{sourceReadFbo},0);
        deleteSlot(held);deleteSlot(pair);originals.clear();
        Slot slot;while((slot=originals.pollFree())!=null)deleteSlot(slot);
        if(copy!=0)GLES20.glDeleteProgram(copy);if(scene!=0)GLES20.glDeleteProgram(scene);
        if(queries[0]!=0)GLES30.glDeleteQueries(1,queries,0);
        if(probeFbo!=0)GLES20.glDeleteFramebuffers(1,new int[]{probeFbo},0);
        if(probeBuffer!=0)GLES20.glDeleteRenderbuffers(1,new int[]{probeBuffer},0);
    }
}
