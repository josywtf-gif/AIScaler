package com.josywtf.aiscaler;

import android.content.Context;
import java.io.File;
import java.nio.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** IFRNet-S compiled QNN HTP context, fixed midpoint. No CPU execution provider. */
final class NpuFrameGen implements AutoCloseable {
    static final int W=832,H=480,PIXELS=W*H;
    static final class Result {
        final long a,b,us;final ByteBuffer pixels;
        Result(long a,long b,long us,ByteBuffer pixels){this.a=a;this.b=b;this.us=us;this.pixels=pixels;}
    }
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"AIScaler-HTP");t.setDaemon(true);return t;});
    private final Consumer<String> event;
    private volatile boolean ready,closed,busy,failed;
    private volatile Result result;
    private long handle;
    private ByteBuffer output0,output1;
    private static native long open(String nativeDir,String model);
    private static native void execute(long handle,ByteBuffer a,ByteBuffer b,ByteBuffer out);
    private static native void destroy(long handle);
    static boolean supported(){return ModelStore.arch()!=null;}
    NpuFrameGen(Context context,Consumer<String> event){
        this.event=event;Context app=context.getApplicationContext();worker.execute(()->initialize(app));
    }
    private void initialize(Context app){
        try{
            File model=ModelStore.verified(app);
            String dir=app.getApplicationInfo().nativeLibraryDir;
            String old=System.getenv("ADSP_LIBRARY_PATH");
            android.system.Os.setenv("ADSP_LIBRARY_PATH",dir+(old==null||old.isEmpty()?"":";"+old),true);
            System.loadLibrary("aiscaler_htp");
            handle=open(dir,model.getAbsolutePath());
            if(handle==0)throw new IllegalStateException("QNN context failed");
            ByteBuffer zero=ByteBuffer.allocateDirect(PIXELS*4);output0=ByteBuffer.allocateDirect(PIXELS*4);output1=ByteBuffer.allocateDirect(PIXELS*4);
            execute(handle,zero,zero,output0);
            if(!closed&&!failed){ready=true;event.accept("NPU HTP ready model=IFRNet-S arch="+ModelStore.arch()+" resolution="+W+"x"+H+" precision=fp16-g16 cpu_fallback=disabled");}
        }catch(Exception|LinkageError e){fail("init",e);}
    }
    boolean ready(){return ready&&!closed&&!failed;}
    boolean available(){return ready()&&!busy;}
    synchronized boolean submit(long a,long b,ByteBuffer x,ByteBuffer y){
        if(!available())return false;busy=true;
        // Both submit and take are called on the GL thread. The published result is never written by the next inference.
        final ByteBuffer pixels=result!=null&&result.pixels==output0?output1:output0;
        try{worker.execute(()->{
            long start=System.nanoTime();
            try{
                pixels.clear();execute(handle,x,y,pixels);
                if(!closed&&!failed)result=new Result(a,b,(System.nanoTime()-start)/1000,pixels);
            }catch(Exception|LinkageError e){fail("inference",e);}finally{busy=false;}
        });return true;}catch(RejectedExecutionException e){busy=false;return false;}
    }
    synchronized Result take(long a,long b){Result r=result;if(r!=null&&r.a==a&&r.b==b){result=null;return r;}return null;}
    boolean failed(){return failed;}
    void disable(String why){if(!failed){failed=true;ready=false;result=null;event.accept("NPU disabled for session: "+why);android.util.Log.w("AIScalerHTP",why);}}
    private void fail(String stage,Throwable e){disable(stage+" "+e.getClass().getSimpleName()+": "+e.getMessage());}
    @Override public void close(){
        closed=true;ready=false;result=null;
        try{worker.execute(()->{if(handle!=0){destroy(handle);handle=0;}});}finally{worker.shutdown();}
    }
}
