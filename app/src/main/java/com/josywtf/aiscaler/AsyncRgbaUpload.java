package com.josywtf.aiscaler;
import android.opengl.*;
import android.os.Handler;

/** Shared ES3 upload context: worker writes, renderer reads completed textures only. */
final class AsyncRgbaUpload {
    private static final int FREE=0,WRITING=1,READY=2,ACTIVE=3,RETIRING=4;
    private static final class Slot {int tex,unpackBuffer,state;long fence,at,stamp,arrival,readyAt;final float[] matrix=new float[16];final android.media.Image[] retained=new android.media.Image[1];}
    private final Slot[] slots={new Slot(),new Slot(),new Slot()};
    private final RgbaCapture source;
    private final Handler handler;
    private final Runnable notify;
    private final EGLDisplay display;
    private final EGLContext share;
    private EGLContext context=EGL14.EGL_NO_CONTEXT;
    private EGLSurface surface=EGL14.EGL_NO_SURFACE;
    private volatile int state; // starting, active, fallback
    private volatile boolean closed;
    private volatile String reason="starting";
    private final Runnable task=this::pump;
    private Slot active;private int activeView;private int idlePolls,textureExchanges;
    private int drops,starved,completed,earlyRelease,readyDepthMax,releaseImmediate,staleDrops,orderedDrops;
    private long fenceMax,releaseMax,readyAgeMax,releaseAgeMax;private final long[] uploadAges=new long[256];private int uploadAgeCount;
    private long uploadPercentile(double p){int n=Math.min(uploadAgeCount,uploadAges.length);if(n==0)return 0;long[] a=java.util.Arrays.copyOf(uploadAges,n);java.util.Arrays.sort(a);return a[(int)Math.ceil(p*n)-1]/1000;}private boolean sourceUsed;
    AsyncRgbaUpload(RgbaCapture src,Handler h,Runnable callback){
        source=src;handler=h;notify=callback;
        display=EGL14.eglGetCurrentDisplay();share=EGL14.eglGetCurrentContext();
        handler.post(this::init);
    }
    private void init(){
        if(closed)return;
        try{
            int[] attrs={EGL14.EGL_SURFACE_TYPE,EGL14.EGL_PBUFFER_BIT,EGL14.EGL_RENDERABLE_TYPE,0x40,EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,EGL14.EGL_NONE};
            EGLConfig[] configs=new EGLConfig[1];int[] count=new int[1];
            if(!EGL14.eglChooseConfig(display,attrs,0,configs,0,1,count,0)||count[0]==0)throw new IllegalStateException("no ES3 pbuffer");
            context=EGL14.eglCreateContext(display,configs[0],share,new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,3,EGL14.EGL_NONE},0);
            if(context==null||EGL14.EGL_NO_CONTEXT.equals(context))throw new IllegalStateException("EGL share failed");
            surface=EGL14.eglCreatePbufferSurface(display,configs[0],new int[]{EGL14.EGL_WIDTH,1,EGL14.EGL_HEIGHT,1,EGL14.EGL_NONE},0);
            if(surface==null||EGL14.EGL_NO_SURFACE.equals(surface)||!EGL14.eglMakeCurrent(display,surface,surface,context))throw new IllegalStateException("EGL worker makeCurrent failed");
            int[] ids=new int[slots.length];GLES20.glGenTextures(ids.length,ids,0);
            for(int i=0;i<slots.length;i++){
                Slot s=slots[i];s.tex=ids[i];GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,s.tex);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
                source.allocateTexture(s.tex);
                if(GpuNative.AVAILABLE&&!source.gpuOnly()){
                    int[] buffer=new int[1];
                    GLES30.glGenBuffers(1,buffer,0);
                    s.unpackBuffer=buffer[0];
                    source.allocateUnpackBuffer(s.unpackBuffer);
                }
            }
            reason="shared_es3";state=1;pump();
        }catch(RuntimeException|LinkageError e){fail(e);}
    }
    int state(){return state;}
    String failureReason(){return reason;}
    void kick(){if(!closed){handler.removeCallbacks(task);handler.post(task);}}
    private void retry(boolean firstPoll,boolean idleRetirement){if(!closed&&!handler.hasCallbacks(task)){int delay=firstPoll?1:idleRetirement?4+2*Math.min(4,idlePolls):2;idlePolls=idleRetirement?Math.min(4,idlePolls+1):0;handler.postDelayed(task,delay);}}
    private void pump(){
        if(closed||state!=1)return;
        try{
            boolean poll=false,announce=false,submitted=false,writingPending=false;
            for(Slot s:slots){
                int st;synchronized(this){st=s.state;}
                if(st!=WRITING&&st!=RETIRING)continue;
                int status=GLES30.glClientWaitSync(s.fence,0,0);
                if(status==GLES30.GL_WAIT_FAILED)throw new IllegalStateException("shared fence wait failed");
                if(status!=GLES30.GL_ALREADY_SIGNALED&&status!=GLES30.GL_CONDITION_SATISFIED){poll=true;if(st==WRITING)writingPending=true;continue;}
                GLES30.glDeleteSync(s.fence);s.fence=0;if(st==WRITING)releaseImage(s);long elapsed=System.nanoTime()-s.at;
                synchronized(this){
                    if(st==WRITING){
                        fenceMax=Math.max(fenceMax,elapsed);uploadAges[uploadAgeCount++%uploadAges.length]=elapsed;completed++;
                        if(active!=null&&active.stamp>=s.stamp){s.state=FREE;drops++;orderedDrops++;}
                        else{s.readyAt=System.nanoTime();s.state=READY;announce=true;int depth=0;for(Slot other:slots)if(other.state==READY)depth++;readyDepthMax=Math.max(readyDepthMax,depth);}
                    }else{releaseMax=Math.max(releaseMax,elapsed);s.state=FREE;}
                }
            }
            if(announce)notify.run();
            if(source.hasReady()){
                Slot free=null;
                synchronized(this){for(Slot s:slots)if(s.state==FREE){free=s;s.state=WRITING;break;}if(free==null)starved++;}
                if(free!=null){
                    long stamp=source.uploadLatest(free.tex,free.matrix,free.retained,free.unpackBuffer);
                    if(stamp==Long.MIN_VALUE){synchronized(this){free.state=FREE;}}
                    else{
                        free.stamp=stamp;free.arrival=source.uploadedArrival();free.at=System.nanoTime();free.fence=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
                        if(free.fence==0)throw new IllegalStateException("upload fence failed");
                        GLES20.glFlush();poll=submitted=true;
                    }
                } // READY/ACTIVE slots are freed by acquire(), which wakes the worker.
            }
            if(poll)retry(submitted,!writingPending&&!source.hasReady());else idlePolls=0;
        }catch(RuntimeException|LinkageError e){fail(e);}
    }
    synchronized boolean hasReady(){for(Slot s:slots)if(s.state==READY)return true;return false;}
    private long resumeCutoff=Long.MIN_VALUE;
    void discardBefore(long cutoff){resumeCutoff=cutoff;} // renderer thread only
    long acquire(float[] matrix){
        Slot old,next=null;
        synchronized(this){
            Slot newest=null;
            for(Slot s:slots)if(s.state==READY){
                if(s.arrival<resumeCutoff){s.state=FREE;drops++;staleDrops++;continue;}
                if(active!=null&&s.stamp<=active.stamp){s.state=FREE;drops++;orderedDrops++;continue;}
                if(next==null||s.stamp<next.stamp)next=s;
                if(newest==null||s.stamp>newest.stamp)newest=s;
            }
            if(next==null){
                if(source.hasReady())kick();
                return Long.MIN_VALUE;
            }
            if(newest!=next&&System.nanoTime()-next.arrival>50_000_000L){
                // READY slots have completed their upload fences. Discard superseded work together.
                for(Slot s:slots)if(s.state==READY&&s!=newest&&s.stamp<=newest.stamp){s.state=FREE;drops++;staleDrops++;}
                next=newest;
            }
            readyAgeMax=Math.max(readyAgeMax,System.nanoTime()-next.readyAt);
            old=active;active=next;activeView=0;next.state=ACTIVE;sourceUsed=false;System.arraycopy(next.matrix,0,matrix,0,16);
        }
        boolean retiring=false;
        if(old!=null){
            long at=old.at,f=old.fence;
            if(f==0){at=System.nanoTime();f=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
                if(f==0)throw new IllegalStateException("release fence failed");GLES20.glFlush();
            }else synchronized(this){earlyRelease++;}
            // A sealed source may have been idle for seconds. Check its fence
            // now; report that age separately from time actually awaiting reuse.
            int status=GLES30.glClientWaitSync(f,0,0);
            if(status==GLES30.GL_WAIT_FAILED)throw new IllegalStateException("source retirement wait failed");
            boolean done=status==GLES30.GL_ALREADY_SIGNALED||status==GLES30.GL_CONDITION_SATISFIED;
            if(done)GLES30.glDeleteSync(f);else retiring=true;
            synchronized(this){releaseAgeMax=Math.max(releaseAgeMax,System.nanoTime()-at);old.at=System.nanoTime();old.fence=done?0:f;old.state=done?FREE:RETIRING;if(done)releaseImmediate++;}
        }
        // A completed retirement without queued input needs no worker wakeup.
        if(retiring||source.hasReady())kick();
        return next.stamp;
    }
    synchronized int texture(int fallback){if(active==null)return fallback;sourceUsed=true;return activeView!=0?activeView:active.tex;}
    // GL-thread only: completed upload becomes a ring texture. The former ring
    // allocation is retired behind the renderer fence before worker reuse.
    synchronized int exchangeTexture(int expected,int replacement){
        if(state!=1||closed||active==null||activeView!=0||active.tex!=expected||replacement==0||replacement==expected)return 0;
        activeView=expected;active.tex=replacement;sourceUsed=true;textureExchanges++;return expected;
    }
    synchronized int returnTexture(int texture){
        if(active==null||activeView==0||activeView!=texture)return 0;
        int replacement=active.tex;active.tex=activeView;activeView=0;sourceUsed=true;return replacement;
    }
    synchronized long captureArrival(){return active==null?0:active.arrival;}
    // Renderer owns the ACTIVE fence; worker polls it only after RETIRING.
    void sealSource(){
        Slot s;synchronized(this){if(!sourceUsed||active==null||state!=1)return;s=active;sourceUsed=false;}
        long f=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
        if(f==0)throw new IllegalStateException("source release fence failed");
        if(s.fence!=0)GLES30.glDeleteSync(s.fence);
        s.fence=f;s.at=System.nanoTime();GLES20.glFlush();
    }
    synchronized String takeStats(){String s=" async_rgba="+state+" async_reason="+reason+" async_texture_exchanges="+textureExchanges+" async_completed="+completed+" async_ready_drops="+drops+" async_stale_drops="+staleDrops+" async_ordered_drops="+orderedDrops+" async_starved="+starved+" async_upload_fence_max_us="+fenceMax/1000+" async_upload_fence_p50_us="+uploadPercentile(.50)+" async_upload_fence_p95_us="+uploadPercentile(.95)+" async_upload_fence_p99_us="+uploadPercentile(.99)+" async_release_fence_max_us="+releaseMax/1000+" async_release_age_at_retire_max_us="+releaseAgeMax/1000+" async_release_immediate="+releaseImmediate+" async_ready_age_max_us="+readyAgeMax/1000+" async_ready_depth_max="+readyDepthMax+" async_presealed_reuse="+earlyRelease;textureExchanges=completed=drops=starved=earlyRelease=readyDepthMax=releaseImmediate=uploadAgeCount=staleDrops=orderedDrops=0;fenceMax=releaseMax=readyAgeMax=releaseAgeMax=0;return s;}
    private static void releaseImage(Slot s){android.media.Image i=s.retained[0];s.retained[0]=null;if(i!=null)i.close();}
    private void fail(Throwable e){if(EGL14.eglGetCurrentContext().equals(context)&&!EGL14.EGL_NO_CONTEXT.equals(context)){GLES20.glFinish();if(GpuNative.AVAILABLE)GpuNative.releaseImports();for(Slot s:slots)releaseImage(s);}
        reason=e.getClass().getSimpleName()+"_"+String.valueOf(e.getMessage()).replaceAll("[^a-zA-Z0-9_]+","_");state=2;handler.removeCallbacks(task);notify.run();}
    void close(){
        closed=true;handler.removeCallbacks(task);
        handler.post(()->{
            if(context!=null&&!EGL14.EGL_NO_CONTEXT.equals(context)){
                if(surface!=null&&!EGL14.EGL_NO_SURFACE.equals(surface)&&EGL14.eglMakeCurrent(display,surface,surface,context)){
                    GLES20.glFinish();for(Slot s:slots){
                        releaseImage(s);
                        if(s.fence!=0)GLES30.glDeleteSync(s.fence);
                        if(s.tex!=0)GLES20.glDeleteTextures(1,new int[]{s.tex},0);
                        if(s.unpackBuffer!=0)GLES30.glDeleteBuffers(1,new int[]{s.unpackBuffer},0);
                    }
                }
                if(GpuNative.AVAILABLE)GpuNative.releaseImports();
                EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT);
                if(surface!=null&&!EGL14.EGL_NO_SURFACE.equals(surface))EGL14.eglDestroySurface(display,surface);
                EGL14.eglDestroyContext(display,context);
            }
            EGL14.eglReleaseThread();
        });
    }
}
