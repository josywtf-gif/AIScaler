package com.josywtf.aiscaler;

import android.content.Context;
import android.os.Build;
import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** Experimental RIFE backend. HTP only: unsupported graphs must fail, not run on CPU. */
final class NpuFrameGen implements AutoCloseable {
    static final int W=768,H=352,PIXELS=W*H;
    private static final String ASSET="models/rife49_768x352.onnx";
    static final class Result {
        final long a,b,us; final ByteBuffer pixels;
        Result(long a,long b,long us,ByteBuffer pixels){this.a=a;this.b=b;this.us=us;this.pixels=pixels;}
    }
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"AIScaler-HTP");t.setDaemon(true);return t;});
    private final Consumer<String> event;
    private volatile boolean ready,closed,busy,failed;
    private volatile Result result;
    private OrtSession session;
    private OrtEnvironment env;
    static boolean supported(){
        if(Build.VERSION.SDK_INT<31)return false;
        String m=(Build.SOC_MANUFACTURER+" "+Build.SOC_MODEL+" "+Build.HARDWARE).toLowerCase(Locale.ROOT);
        return (m.contains("qualcomm")||m.contains("qcom")||m.contains("sm8"))&&Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a");
    }
    NpuFrameGen(Context context,Consumer<String> event){
        this.event=event;
        Context app=context.getApplicationContext();
        worker.execute(()->initialize(app));
    }
    private void initialize(Context app){
        try {
            String nativeDir=app.getApplicationInfo().nativeLibraryDir;
            File backend=new File(nativeDir,"libQnnHtp.so");
            if(!backend.isFile())throw new IOException("HTP library not extracted");
            String old=System.getenv("ADSP_LIBRARY_PATH");
            android.system.Os.setenv("ADSP_LIBRARY_PATH",nativeDir+(old==null||old.isEmpty()?"":";"+old),true);
            File model=new File(app.getCodeCacheDir(),"rife49_768x352.onnx");
            try(InputStream in=app.getAssets().open(ASSET);OutputStream out=new FileOutputStream(model)){
                byte[] buf=new byte[65536];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);
            }
            env=OrtEnvironment.getEnvironment();
            try(OrtSession.SessionOptions options=new OrtSession.SessionOptions()){
                options.addConfigEntry("session.disable_cpu_ep_fallback","1");
                options.setIntraOpNumThreads(1);
                Map<String,String> qnn=new HashMap<>();
                qnn.put("backend_path",backend.getAbsolutePath());
                qnn.put("enable_htp_fp16_precision","1");
                qnn.put("htp_performance_mode","balanced");
                options.addQnn(qnn);
                session=env.createSession(model.getAbsolutePath(),options);
            }
            if(!session.getInputNames().equals(new HashSet<>(Arrays.asList("img0","img1","timestep")))||!session.getOutputNames().contains("output"))
                throw new IOException("Unexpected model interface");
            // Warm up and prove the strict HTP session can actually run.
            FloatBuffer zero=FloatBuffer.allocate(PIXELS*3);
            infer(zero,zero);
            if(!closed){ready=true;event.accept("NPU HTP ready model=RIFE49 resolution="+W+"x"+H+" cpu_fallback=disabled");}
        }catch(Exception|LinkageError e){fail("init",e);}
    }
    private float[] infer(FloatBuffer a,FloatBuffer b)throws OrtException{
        long[] shape={1,3,H,W};
        try(OnnxTensor ta=OnnxTensor.createTensor(env,a.duplicate(),shape);
            OnnxTensor tb=OnnxTensor.createTensor(env,b.duplicate(),shape);
            OnnxTensor t=OnnxTensor.createTensor(env,FloatBuffer.wrap(new float[]{.5f}),new long[]{1});
            OrtSession.Result r=session.run(Map.of("img0",ta,"img1",tb,"timestep",t))){
            OnnxTensor output=(OnnxTensor)r.get(0);
            FloatBuffer f=output.getFloatBuffer();
            if(f.remaining()!=PIXELS*3)throw new IllegalStateException("RIFE output shape");
            float[] rgb=new float[f.remaining()];f.get(rgb);return rgb;
        }
    }
    private static FloatBuffer planar(ByteBuffer rgba){
        FloatBuffer f=FloatBuffer.allocate(PIXELS*3);
        for(int i=0;i<PIXELS;i++)for(int c=0;c<3;c++)f.put(c*PIXELS+i,(rgba.get(i*4+c)&255)/255f);
        return f;
    }
    private static ByteBuffer rgba(float[] f){
        ByteBuffer b=ByteBuffer.allocateDirect(PIXELS*4);
        for(int i=0;i<PIXELS;i++){
            for(int c=0;c<3;c++){float v=f[c*PIXELS+i];if(!Float.isFinite(v))throw new IllegalStateException("nonfinite NPU output");b.put((byte)Math.round(Math.max(0,Math.min(1,v))*255));}
            b.put((byte)255);
        }
        b.flip();return b;
    }
    boolean ready(){return ready&&!closed&&!failed;}
    boolean available(){return ready()&&!busy;}
    boolean submit(long a,long b,ByteBuffer x,ByteBuffer y){
        if(!available())return false;
        busy=true;
        try{worker.execute(()->{
            long start=System.nanoTime();
            try{
                ByteBuffer pixels=rgba(infer(planar(x),planar(y)));
                if(!closed&&!failed)result=new Result(a,b,(System.nanoTime()-start)/1000,pixels);
            }catch(Exception|LinkageError e){fail("inference",e);}finally{busy=false;}
        });return true;}catch(RejectedExecutionException e){busy=false;return false;}
    }
    Result take(long a,long b){
        Result r=result;
        if(r!=null&&r.a==a&&r.b==b){result=null;return r;}return null;
    }
    void disable(String why){if(!failed){failed=true;ready=false;result=null;event.accept("NPU disabled for session: "+why);}}
    private void fail(String stage,Throwable e){disable(stage+" "+e.getClass().getSimpleName()+": "+e.getMessage());}
    @Override public void close(){
        closed=true;ready=false;result=null;
        try{worker.execute(()->{if(session!=null)try{session.close();}catch(OrtException ignored){}session=null;});}finally{worker.shutdown();}
    }
}
