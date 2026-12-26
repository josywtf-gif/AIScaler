package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES30;
import java.nio.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** GLES owns import/copy/queries; one worker owns all Vulkan operations.
 * AHB input/output ownership crosses APIs only behind completion fences.
 * One independent GPU hold texture keeps monotonic presentation while Vulkan owns both inputs.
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
    private static final int INIT=0,IDLE=1,CHECK=2,BUSY=3,READY=4,FAILED=-1;
    private static final String V="attribute vec2 aPos;attribute vec2 aUV;varying highp vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    private static final String COPY="precision mediump float;varying highp vec2 vUV;uniform sampler2D image;uniform highp mat4 uMatrix;void main(){gl_FragColor=texture2D(image,(uMatrix*vec4(vUV,0.,1.)).xy);}";
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final LsfgPacing planner;
    private final int width,height,scale;
    private final int[] textures=new int[5],inputFbos=new int[2],queries=new int[2],result=new int[1];
    private long handle;
    private int copy,copyPos,copyUv,copyImage,copyMatrix,scene,scenePos,sceneA,sceneB;
    private int holdTex,holdFbo,probeFbo,probeBuffer;
    private volatile int phase=INIT;
    private int cutResult;
    private boolean probeWakeRequested;
    private android.opengl.EGLContext glContext;
    private volatile boolean retired;
    private volatile String error;
    private volatile long cost,fenceWait,jobFinished;
    private long pairStarted,pairStartId=-1;
    private double pairPeriod;
    private boolean missedSlot;
    private boolean suspended,preserveOriginal;
    private long started,checkStarted,jobId=-1,jobStamp=Long.MIN_VALUE,acceptedId=-1,acceptedStamp=Long.MIN_VALUE,holdId=-1;
    private int submitted,current,mask,remaining,warm=3,jobFps;
    private boolean dropped, batchStarted;
    private int selectedKind;private long selectedId;
    LsfgInterpolator(int w,int h,int scale,LsfgPacing planner){
        width=w;height=h;this.scale=scale;this.planner=planner;
        quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
    }
    int scale(){return scale;}
    String state(){switch(phase){case INIT:return "init";case IDLE:return "idle";case CHECK:return "probe";case BUSY:return "busy";case READY:return "ready";default:return "failed";}}
    // Bypass stops submissions, not ownership. The worker may finish its
    // in-flight batch; its result must never be shown after direct originals.
    void suspend(){
        int state=phase;
        if(state==READY){
            if(mask!=0&&(!batchStarted||remaining!=0))planner.discard("bypass");
            recordCompletion();phase=IDLE;mask=remaining=0;
        }else if(state==CHECK){phase=IDLE;mask=0;}
        else if(state==BUSY){dropped=true;}
        if(suspended)return;
        suspended=true;preserveOriginal=false;
        holdId=-1;acceptedId=-1;acceptedStamp=Long.MIN_VALUE;warm=3;planner.resetCredit();
    }
    private void recordCompletion(){
        if(!batchStarted){planner.completed(cost,fenceWait,Math.max(0,cost-fenceWait));batchStarted=true;}
    }
    int kind(){return selectedKind;} // 0 repeated, 1 original, 2 newly synthesized, -1 direct texture
    long selectedId(){return selectedId;}
    boolean ensure(String directory,String digest){
        if(handle!=0)return true;
        if(!claim(this))return false;
        glContext=android.opengl.EGL14.eglGetCurrentContext();
        try{
            if(directory==null||digest.length()!=64)throw new IllegalStateException("Загрузите Lossless.dll");
            copy=GameRenderer.link(V,COPY);copyPos=attr(copy,"aPos");copyUv=attr(copy,"aUV");copyImage=u(copy,"image");copyMatrix=u(copy,"uMatrix");
            scene=GameRenderer.link(V,LsfgScene.FRAGMENT);scenePos=attr(scene,"aPos");sceneA=u(scene,"a");sceneB=u(scene,"b");
            GLES30.glGenQueries(2,queries,0);
            int[] tmp=new int[1];GLES20.glGenTextures(1,tmp,0);holdTex=tmp[0];
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,holdTex);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES30.GL_RGBA8,width,height,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
            GLES20.glGenFramebuffers(1,tmp,0);holdFbo=tmp[0];
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,holdFbo);
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,holdTex,0);
            if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("LSFG hold FBO");
            // The probe never reads or writes the held presentation image.
            GLES20.glGenRenderbuffers(1,tmp,0);probeBuffer=tmp[0];
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER,probeBuffer);
            GLES20.glRenderbufferStorage(GLES20.GL_RENDERBUFFER,GLES30.GL_R8,1,1);
            GLES20.glGenFramebuffers(1,tmp,0);probeFbo=tmp[0];
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,probeFbo);
            GLES20.glFramebufferRenderbuffer(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_RENDERBUFFER,probeBuffer);
            if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("LSFG probe FBO");
            GLES20.glBindRenderbuffer(GLES20.GL_RENDERBUFFER,0);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
            handle=LsfgNative.create(width,height);
            if(handle==0)throw new IllegalStateException("LSFG AHB allocation");
            for(int i=0;i<5;i++)textures[i]=LsfgNative.texture(handle,i);
            for(int i=0;i<2;i++)inputFbos[i]=LsfgNative.inputFbo(handle,i);
            long h=handle;started=System.nanoTime();phase=INIT;
            GPU.execute(()->{try{if(!retired){LsfgNative.init(h,directory,digest,scale);phase=IDLE;}}catch(RuntimeException|LinkageError failure){error=failure.toString();phase=FAILED;}});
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
        GLES20.glUniform1i(copyImage,0);GLES20.glUniformMatrix4fv(copyMatrix,1,false,transform,0);
        try{draw(copyPos,copyUv);}finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    private void hold(int texture,float[] matrix,long id){copy(holdFbo,texture,matrix);holdId=id;}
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
            GLES30.glBeginQuery(GLES30.GL_ANY_SAMPLES_PASSED,queries[1]);try{draw(scenePos,-1);}finally{GLES30.glEndQuery(GLES30.GL_ANY_SAMPLES_PASSED);}
        }finally{GLES20.glColorMask(true,true,true,true);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);}
        checkStarted=System.nanoTime();cutResult=-1;probeWakeRequested=false;phase=CHECK;
    }
    private int query(int i){
        GLES30.glGetQueryObjectuiv(queries[i],GLES30.GL_QUERY_RESULT_AVAILABLE,result,0);
        if(result[0]==0)return -1;
        GLES30.glGetQueryObjectuiv(queries[i],GLES30.GL_QUERY_RESULT,result,0);return result[0];
    }
    private void submit(int selected){
        long h=handle,fence=LsfgNative.fence(h);
        if(fence==0)throw new IllegalStateException("LSFG input fence");
        mask=selected;remaining=0;dropped=false;batchStarted=false;started=System.nanoTime();phase=BUSY;submitted++;planner.submitted(selected);
        GPU.execute(()->{long start=System.nanoTime();try{
            fenceWait=LsfgNative.generate(h,fence,selected);jobFinished=System.nanoTime();cost=jobFinished-start;phase=READY;
        }catch(RuntimeException|LinkageError failure){error=failure.toString();phase=FAILED;}});
    }
    private void startPair(int tex,float[] transform,long id,long stamp,int fps,double period){
        if(id<=acceptedId)return;
        if(LsfgPacing.gap(acceptedStamp,stamp)){warm=3;planner.resetCredit();}
        pairStartId=acceptedId;pairStarted=System.nanoTime();pairPeriod=period;missedSlot=false;
        acceptedId=jobId=id;acceptedStamp=jobStamp=stamp;jobFps=fps;
        current=submitted&1;
        copy(inputFbos[current],tex,transform);
        if(warm>0||holdId<0){hold(tex,transform,id);warm=Math.max(0,warm-1);submit(0);return;}
        // This original was already selected during a late/direct fallback.
        // Advance native history, but never compute phases ending behind playout.
        if(id<=holdId){submit(0);return;}
        mask=planner.mask(period,fps);
        probe();
    }
    private int holdChoice(long previous){
        selectedId=holdId;selectedKind=holdId>previous?1:0;return holdTex;
    }
    private int direct(int tex,long id){selectedKind=-1;selectedId=id;return tex;}
    boolean canPollProbe(){return !retired&&phase==CHECK;}
    // Wait for the GLES probe on the existing worker. Notify the GL event queue
    // directly, without a UI timer or repeated speculative query polling.
    void requestProbeWake(Runnable wake){
        if(!canPollProbe()||probeWakeRequested)return;
        long h=handle,fence=LsfgNative.fence(h);
        if(fence==0)throw new IllegalStateException("LSFG probe fence");
        probeWakeRequested=true;
        GPU.execute(()->{
            boolean signaled=LsfgNative.awaitProbe(h,fence);
            if(signaled&&!retired)wake.run();
        });
    }
    void pollProbe(int fps){if(canPollProbe())processProbe(System.nanoTime(),fps);}
    private void processProbe(long now,int fps){
        if(retired||phase!=CHECK)return;
        if(cutResult<0)cutResult=query(1);
        int cut=cutResult;
        if(cut>=0){
            // After a synthetic phase, the paired original B is still owed.
            // A cut/no-credit result must not replace B before it is shown.
            if(preserveOriginal&&(cut!=0||mask==0||fps!=jobFps))return;
            planner.probe(Math.max(0,now-checkStarted));
            if(cut!=0||mask==0||fps!=jobFps||jobId<=holdId){
                if(mask!=0&&cut==0&&fps==jobFps&&jobId<=holdId)planner.feedback(Math.max(0,now-pairStarted),jobFps,mask,pairPeriod,now,true);
                if(jobId>holdId)hold(textures[current],SuperResolution.IDENTITY,jobId);
                if(cut!=0||fps!=jobFps){if(cut!=0)planner.cut();warm=2;planner.resetCredit();}
                submit(0);
            }else submit(mask);
        }else if(now-checkStarted>250_000_000L){
            throw new IllegalStateException("Тайм-аут проверки пары LSFG");
        }
    }
    int select(int tex,float[] transform,long id,long stamp,long now,int fps,double period,long previous){
        suspended=false;
        if(phase==FAILED)throw new IllegalStateException(error);
        if(preserveOriginal){
            // A ready pair may launch before showing B. Cut/no-credit
            // still defer until B has been drawn (processProbe protects it).
            if(phase==CHECK)processProbe(now,fps);
            preserveOriginal=false;
            if(holdId>previous)return holdChoice(previous);
        }
        int state=phase;
        if(state==INIT){if(now-started>12_000_000_000L)throw new IllegalStateException("Тайм-аут запуска LSFG");return direct(tex,id);}
        if(state==CHECK){
            processProbe(now,fps);state=phase;
            if(state==CHECK&&mask!=0&&holdId<=previous&&now-pairStarted>=FrameTiming.period(fps))missedSlot=true;
            if(state==CHECK&&LsfgPacing.probeMissed(now-checkStarted,jobId,id,fps,period)){
                // Keep the newest real original moving if the probe misses a
                // source deadline; the obsolete pair will only advance history.
                if(mask!=0&&holdId<jobId)planner.discard("probe_late");
                if(id>holdId)hold(tex,transform,id);
                return holdChoice(previous);
            }
        }
        if(state==BUSY){
            long elapsed=now-started;
            if(mask!=0&&holdId<=previous&&now-pairStarted>=FrameTiming.period(fps))missedSlot=true;
            if(elapsed>350_000_000L)throw new IllegalStateException("Тайм-аут Vulkan");
            if(dropped||(mask!=0&&(LsfgPacing.tooLate(elapsed,jobFps,period)||!LsfgPacing.canPresent(jobId,previous,jobStamp,stamp,period,jobFps,fps)))){
                // Keep completed Vulkan history after a late pair. The next
                // source can recover without three expensive warm-up jobs.
                dropped=true;
                if(id>holdId)hold(tex,transform,id);
            }
            return holdId>=0?holdChoice(previous):direct(tex,id);
        }
        if(state==READY){
            if(mask!=0&&batchStarted&&(!LsfgPacing.followsOriginal(pairStartId,previous)||!LsfgPacing.canPresent(jobId,previous,jobStamp,stamp,period,jobFps,fps))){
                if(remaining!=0)planner.discard("stale_remaining");
                if(id>holdId)hold(tex,transform,id);
                mask=remaining=0;
            }
            if(!batchStarted){
                recordCompletion();
                if(mask!=0){
                    boolean invalid=dropped||!LsfgPacing.followsOriginal(pairStartId,previous)||!LsfgPacing.canPresent(jobId,previous,jobStamp,stamp,period,jobFps,fps);
                    planner.feedback(Math.max(cost,jobFinished-pairStarted),jobFps,mask,pairPeriod,now,invalid||missedSlot);
                    if(invalid){
                        planner.discard(dropped?"late_or_bypass":fps!=jobFps?"target_change":jobId<=previous?"already_presented":!LsfgPacing.followsOriginal(pairStartId,previous)?"pair_order":"stale");
                        if(id>holdId)hold(tex,transform,id);
                        mask=0;
                    }else remaining=mask;
                }
            }
            if(mask==0){phase=IDLE;}
            else if(remaining!=0){
                int pass=Integer.numberOfTrailingZeros(remaining);remaining&=~(1<<pass);
                planner.presented();selectedKind=2;selectedId=jobId;return textures[2+pass];
            }else{
                // All selected phases have been displayed. Original B follows them, never precedes them.
                hold(textures[current],SuperResolution.IDENTITY,jobId);
                mask=0;phase=IDLE;
                // Queue the next pair immediately while the held original is presented.
                if(id>acceptedId)startPair(tex,transform,id,stamp,fps,period);
                return holdChoice(previous);
            }
        }
        if(phase==IDLE&&id>acceptedId)startPair(tex,transform,id,stamp,fps,period);
        return holdId>=0?holdChoice(previous):direct(tex,id);
    }
    // Call only AFTER the final synthetic phase has been drawn by GLES.
    // Copy B to the independent hold texture and prepare C immediately.
    // The following native input fence also orders the GLES read of the
    // old output AHB. B must be presented before any synthetic phase of C.
    void afterPresent(int tex,float[] transform,long id,long stamp,int fps,double period){
        if(retired||phase!=READY||mask==0||remaining!=0||selectedKind!=2)return;
        hold(textures[current],SuperResolution.IDENTITY,jobId);
        mask=0;phase=IDLE;
        if(warm==0&&id>acceptedId&&!LsfgPacing.gap(acceptedStamp,stamp)){
            preserveOriginal=true;
            startPair(tex,transform,id,stamp,fps,period);
        }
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
        if(copy!=0)GLES20.glDeleteProgram(copy);if(scene!=0)GLES20.glDeleteProgram(scene);
        if(queries[0]!=0)GLES30.glDeleteQueries(2,queries,0);
        if(probeFbo!=0)GLES20.glDeleteFramebuffers(1,new int[]{probeFbo},0);
        if(probeBuffer!=0)GLES20.glDeleteRenderbuffers(1,new int[]{probeBuffer},0);
        if(holdFbo!=0)GLES20.glDeleteFramebuffers(1,new int[]{holdFbo},0);
        if(holdTex!=0)GLES20.glDeleteTextures(1,new int[]{holdTex},0);
    }
}
