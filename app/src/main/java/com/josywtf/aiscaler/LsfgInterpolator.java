package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES30;
import java.nio.*;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.function.Consumer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** GLES owns import/copy/queries; one worker owns all Vulkan operations.
 * AHB input/output ownership crosses APIs only behind completion fences.
 * Bounded GLES-owned source and ready queues keep capture and presentation independent
 * of the reusable Vulkan AHB pair. All copies/queue mutations are on the GL context.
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
    private final int[] textures=new int[5],inputFbos=new int[2],queries=new int[1],result=new int[1];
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
    private long pairStarted,pairStartStamp=Long.MIN_VALUE;
    private double pairPeriod;
    private boolean suspended;
    private long started,checkStarted,jobId=-1,jobStamp=Long.MIN_VALUE,acceptedId=-1,acceptedStamp=Long.MIN_VALUE,holdId=-1,holdStamp=Long.MIN_VALUE,lastQueuedId=-1;
    private int submitted,current,mask,warm=3,jobFps,outputTarget;
    private boolean dropped,batchStarted;
    private int selectedKind;private long selectedId,selectedStamp=Long.MIN_VALUE;
    private final Consumer<LsfgInterpolator> wake;
    private static final int INPUT_SLOTS=3,OUTPUT_SLOTS=16;
    private static final class Slot {
        int tex,fbo,kind; long id,stamp;
    }
    private final Slot[] inputs=new Slot[INPUT_SLOTS],outputs=new Slot[OUTPUT_SLOTS];
    private final ArrayDeque<Slot> inputFree=new ArrayDeque<>(),inputQueue=new ArrayDeque<>(),outputFree=new ArrayDeque<>();
    // Originals may arrive before the intermediate result of the same pair.
    private final PriorityQueue<Slot> outputQueue=new PriorityQueue<>(Comparator.comparingLong(slot->slot.stamp));
    LsfgInterpolator(int w,int h,int scale,LsfgPacing planner,Consumer<LsfgInterpolator> wake){
        width=w;height=h;this.scale=scale;this.planner=planner;this.wake=wake;
        quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
    }
    int scale(){return scale;}
    String state(){switch(phase){case INIT:return "init";case IDLE:return "idle";case CHECK:return "probe";case BUSY:return "busy";case READY:return "ready";default:return "failed";}}
    // Thermal/pause bypass must never publish an in-flight batch on resume.
    void suspend(){
        if(suspended)return;
        suspended=true;
        clearQueue(inputQueue,inputFree);clearQueue(outputQueue,outputFree);
        if(phase==READY){recordCompletion();phase=IDLE;mask=0;}
        else if(phase==CHECK){phase=IDLE;mask=0;}
        else if(phase==BUSY)dropped=true;
        holdId=-1;holdStamp=Long.MIN_VALUE;acceptedId=-1;acceptedStamp=Long.MIN_VALUE;
        lastQueuedId=-1;warm=3;planner.resetCredit();
    }
    private void recordCompletion(){
        if(!batchStarted){planner.completed(cost,fenceWait,Math.max(0,cost-fenceWait));batchStarted=true;}
    }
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
            for(int i=0;i<inputs.length;i++){Slot slot=new Slot();inputs[i]=slot;allocateSlot(slot);inputFree.add(slot);}
            for(int i=0;i<outputs.length;i++){Slot slot=new Slot();outputs[i]=slot;allocateSlot(slot);outputFree.add(slot);}
            handle=LsfgNative.create(width,height);
            if(handle==0)throw new IllegalStateException("LSFG AHB allocation");
            for(int i=0;i<5;i++)textures[i]=LsfgNative.texture(handle,i);
            for(int i=0;i<2;i++)inputFbos[i]=LsfgNative.inputFbo(handle,i);
            long h=handle;started=System.nanoTime();phase=INIT;
            GPU.execute(()->{try{if(!retired){LsfgNative.init(h,directory,digest,scale);phase=IDLE;if(!retired)wake.accept(this);}}catch(RuntimeException|LinkageError failure){error=failure.toString();phase=FAILED;}});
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
        if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("LSFG queue FBO");
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
    }
    private void deleteSlots(Slot[] slots){
        for(Slot slot:slots)if(slot!=null){
            if(slot.fbo!=0)GLES20.glDeleteFramebuffers(1,new int[]{slot.fbo},0);
            if(slot.tex!=0)GLES20.glDeleteTextures(1,new int[]{slot.tex},0);
        }
    }
    private static void clearQueue(Queue<Slot> queue,ArrayDeque<Slot> free){
        while(!queue.isEmpty())free.addLast(queue.remove());
    }
    private void hold(int texture,float[] matrix,long id,long stamp){
        copy(holdFbo,texture,matrix);holdId=id;holdStamp=stamp;
    }
    private void offerInput(int texture,float[] matrix,long id,long stamp){
        Slot slot=inputFree.pollFirst();
        if(slot==null){slot=inputQueue.removeFirst();planner.discard("input_queue_full");}
        copy(slot.fbo,texture,matrix);slot.id=id;slot.stamp=stamp;inputQueue.addLast(slot);
    }
    private void offerOutput(int texture,float[] transform,long id,long stamp,int kind){
        if(stamp<=holdStamp){if(kind==2)planner.discard("late_phase_pts");return;}
        Slot slot=outputFree.pollFirst();
        if(slot==null){
            // Preserve real source frames over optional late synthesis.
            if(kind==2){planner.discard("output_queue_full_phase");return;}
            slot=outputQueue.remove();planner.discard("output_queue_full_original");
        }
        copy(slot.fbo,texture,transform);slot.id=id;slot.stamp=stamp;slot.kind=kind;
        outputQueue.add(slot);
        if(kind==2)planner.readyPhase();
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
        mask=selected;dropped=false;batchStarted=false;started=System.nanoTime();phase=BUSY;submitted++;planner.submitted(selected);
        GPU.execute(()->{long start=System.nanoTime();try{
            fenceWait=LsfgNative.generate(h,fence,selected);jobFinished=System.nanoTime();cost=jobFinished-start;phase=READY;
            if(!retired)wake.accept(this);
        }catch(RuntimeException|LinkageError failure){error=failure.toString();phase=FAILED;}});
    }
    private void startPair(int tex,float[] transform,long id,long stamp,int fps,double period){
        if(id<=acceptedId)return;
        if(LsfgPacing.gap(acceptedStamp,stamp)){warm=3;planner.resetCredit();}
        else if(acceptedId>=0&&id!=acceptedId+1){
            // Never interpolate across a real captured frame dropped by the input queue.
            warm=Math.max(warm,1);planner.resetCredit();
        }
        pairStartStamp=acceptedStamp;pairStarted=System.nanoTime();
        pairPeriod=pairStartStamp!=Long.MIN_VALUE&&stamp>pairStartStamp&&stamp-pairStartStamp<=100_000_000L?stamp-pairStartStamp:period;
        acceptedId=jobId=id;acceptedStamp=jobStamp=stamp;jobFps=fps;
        current=submitted&1;
        copy(inputFbos[current],tex,transform);
        if(warm>0){warm--;submit(0);return;}
        mask=planner.mask(pairPeriod,fps);
        // Even a history-only pair must preserve scene discontinuity handling.
        probe();
    }
    boolean canPollProbe(){return !retired&&phase==CHECK;}
    // A worker waits for the probe, while GLES remains free to present.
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
        if(cutResult<0)cutResult=query(0);
        if(cutResult>=0){
            planner.probe(Math.max(0,now-checkStarted));
            if(cutResult!=0||fps!=jobFps){
                if(cutResult!=0){planner.cut();warm=2;}
                planner.resetCredit();submit(0);
            }else submit(mask);
        }else if(now-checkStarted>250_000_000L)throw new IllegalStateException("Тайм-аут проверки пары LSFG");
    }
    // Called on the GL event queue after Vulkan completes, or at a display tick.
    // Copy results out of the shared AHBs before the next Vulkan submission.
    // Its EGL input fence orders ALL preceding GLES copies, including those reads.
    void service(int fps,double period){
        if(retired||suspended)return;
        if(phase==FAILED)throw new IllegalStateException(error);
        if(outputTarget!=fps){
            outputTarget=fps;
            // A target change invalidates old phase credit, not captured originals.
            for(java.util.Iterator<Slot> it=outputQueue.iterator();it.hasNext();){
                Slot slot=it.next();if(slot.kind==2){it.remove();outputFree.addLast(slot);}
            }
            planner.resetCredit();
        }
        if(phase==CHECK)processProbe(System.nanoTime(),fps);
        if(phase==READY){
            recordCompletion();
            if(!dropped){
                if(mask!=0&&fps==jobFps&&pairStartStamp!=Long.MIN_VALUE){
                    long pairCost=Math.max(cost,jobFinished-pairStarted);
                    planner.feedback(pairCost,jobFps,mask,pairPeriod,System.nanoTime(),false);
                    for(int pass=0;pass<3;pass++)if((mask&(1<<pass))!=0)
                        offerOutput(textures[2+pass],SuperResolution.IDENTITY,jobId,LsfgPacing.phaseStamp(pairStartStamp,jobStamp,mask,pass),2);
                }
            }
            mask=0;phase=IDLE;
        }
        if(phase==IDLE&&!inputQueue.isEmpty()){
            Slot slot=inputQueue.removeFirst();
            try{startPair(slot.tex,SuperResolution.IDENTITY,slot.id,slot.stamp,fps,period);}
            finally{inputFree.addLast(slot);}
        }
    }
    int select(int tex,float[] transform,long id,long stamp,long now,int fps,double period,long previous){
        suspended=false;
        if(phase==FAILED)throw new IllegalStateException(error);
        if(phase==INIT){
            if(now-started>12_000_000_000L)throw new IllegalStateException("Тайм-аут запуска LSFG");
            selectedKind=-1;selectedId=id;selectedStamp=stamp;return tex;
        }
        if(phase==BUSY&&now-started>350_000_000L)throw new IllegalStateException("Тайм-аут Vulkan");
        // Establish the monotonically advancing playout clock at the first
        // real frame. Do not rewind from originals displayed during init.
        if(holdId<0){hold(tex,transform,id,stamp);selectedKind=id>previous?1:0;}
        else selectedKind=0;
        service(fps,period);
        if(id>lastQueuedId){
            lastQueuedId=id;
            // Originals must be playable even if Vulkan or its scene probe stalls.
            offerOutput(tex,transform,id,stamp,1);
            if(phase==IDLE&&inputQueue.isEmpty())startPair(tex,transform,id,stamp,fps,period);
            else offerInput(tex,transform,id,stamp);
        }
        final long delay=LsfgPacing.playoutDelay(period,fps);
        final long deadline=LsfgPacing.playoutDeadline(now,delay,fps);
        while(!outputQueue.isEmpty()&&outputQueue.peek().stamp<=holdStamp)outputFree.addLast(outputQueue.remove());
        // Consume one chronological frame per refresh. Only catch up if the
        // backlog exceeds the hard latency budget, never merely because B is ready.
        Slot next=LsfgPacing.pollReady(outputQueue,deadline,LsfgPacing.catchupDeadline(now,delay,fps),slot->slot.stamp,slot->{
            planner.discard("playout_catchup");outputFree.addLast(slot);
        });
        planner.queueDepth(inputQueue.size(),outputQueue.size(),delay);
        if(next!=null){
            hold(next.tex,SuperResolution.IDENTITY,next.id,next.stamp);
            selectedKind=next.kind;if(selectedKind==2)planner.presented();outputFree.addLast(next);
        }else if(outputQueue.isEmpty()&&stamp>holdStamp&&now-holdStamp>delay+2*Math.max((long)period,FrameTiming.period(fps))){
            // Do not grow latency without bound during a real source/GPU stall.
            // Any late output behind this original is rejected by its PTS.
            hold(tex,transform,id,stamp);selectedKind=id>previous?1:0;planner.discard("playout_underflow");
        }
        selectedId=holdId;selectedStamp=holdStamp;return holdTex;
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
        deleteSlots(inputs);deleteSlots(outputs);
        if(copy!=0)GLES20.glDeleteProgram(copy);if(scene!=0)GLES20.glDeleteProgram(scene);
        if(queries[0]!=0)GLES30.glDeleteQueries(1,queries,0);
        if(probeFbo!=0)GLES20.glDeleteFramebuffers(1,new int[]{probeFbo},0);
        if(probeBuffer!=0)GLES20.glDeleteRenderbuffers(1,new int[]{probeBuffer},0);
        if(holdFbo!=0)GLES20.glDeleteFramebuffers(1,new int[]{holdFbo},0);
        if(holdTex!=0)GLES20.glDeleteTextures(1,new int[]{holdTex},0);
    }
}
