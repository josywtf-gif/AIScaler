package com.josywtf.aiscaler;

import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.hardware.DataSpace;
import android.media.Image;
import android.media.ImageReader;
import android.opengl.GLES20;
import android.opengl.GLES30;
import android.opengl.Matrix;
import android.os.Handler;
import android.os.HandlerThread;
import android.view.Surface;
import java.nio.ByteBuffer;

/** Worker acquires the latest RGBA image; GL owns it only during upload. */
final class RgbaCapture implements AutoCloseable {
    final ImageReader reader;
    private final int width,height;
    private final boolean importRequested,gpuOnly;
    private int slowAcquires,resumeDrops,importAttempts,readerCallbacks,emptyAcquires,syncImportBusy;
    private long resumeCutoff=Long.MIN_VALUE;
    private ByteBuffer packed;
    final FrameStrip strips=new FrameStrip();
    volatile boolean traceStrips;
    private final HandlerThread worker=new HandlerThread("AIScaler-rgba");
    private final Handler handler;
    private HandlerThread uploadWorker;private Handler uploadHandler;
    private volatile AsyncRgbaUpload async;private boolean syncFresh;private String importCaps="not_checked";
    // Renderer-thread-only ownership of a GPU-imported producer image.
    private final Image[] syncRetained=new Image[1];
    private long syncImportAt,syncImportFenceMax;private int syncImportRetired;
    private final Object mailbox=new Object();private Image ready;private long readyAt;private boolean closed;
    private int acquired,replaced,acquireErrors;private int geometryDrops;private long workerAcquireMax,mailboxAgeMax;private volatile long uploadedArrival;private long previousPts=Long.MIN_VALUE,previousArrival,workerPtsGapMax,workerArrivalGapMax;private volatile String hardwareBufferInfo="unchecked";
    private static final java.time.Duration FENCE_WAIT=java.time.Duration.ofMillis(4);
    private static final int UNPACK_ROW_LENGTH=0x0CF2;
    private final Object statsLock=new Object();private volatile boolean rowLengthSupported;private int rowStride,directRows,packedRows,uploads;private long acquireMax,packMax,uploadMax;private boolean hardwareDisabled;private int hardwareImports,hardwareFallbacks,hardwareFenceTimeouts;private long hardwareImportMax,hardwareFenceWaitMax;private volatile String hardwarePath="not_attempted";

    RgbaCapture(int w,int h,boolean hardwareImport,ImageReader.OnImageAvailableListener listener){
        importRequested=hardwareImport;
        String version=GLES20.glGetString(GLES20.GL_VERSION);
        gpuOnly=CapturePolicy.gpuOnly(hardwareImport,android.os.Build.VERSION.SDK_INT,version!=null&&version.startsWith("OpenGL ES 3"),GpuNative.AVAILABLE);
        hardwareDisabled=!gpuOnly;if(hardwareDisabled)hardwarePath="rgba_cpu_upload";
        width=w;height=h;
        describeImportCaps();
        // API 33 builder explicitly requests the hardware format, with no CPU mapping usage.
        // CPU compatibility is a separate reader/session, not a fallback on GPU-only buffers.
        if(gpuOnly){
            try{reader=new ImageReader.Builder(w,h).setMaxImages(6)
                    .setDefaultHardwareBufferFormat(HardwareBuffer.RGBA_8888)
                    .setDefaultDataSpace(DataSpace.DATASPACE_UNKNOWN)
                    .setUsage(HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE).build();}
            catch(RuntimeException e){throw new IllegalStateException("GPU import: не удалось создать GPU-only ImageReader. Выберите совместимый захват и перезапустите игру.",e);}
        }else reader=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,6,HardwareBuffer.USAGE_CPU_READ_OFTEN);
        worker.start();handler=new Handler(worker.getLooper());
        reader.setOnImageAvailableListener(rr->{
            long start=System.nanoTime();Image image;
            try{image=rr.acquireLatestImage();}catch(RuntimeException e){synchronized(mailbox){if(!closed)acquireErrors++;}return;}
            long end=System.nanoTime();Image old=null;boolean notify=false;
            synchronized(mailbox){readerCallbacks++;if(image==null)emptyAcquires++;workerAcquireMax=Math.max(workerAcquireMax,end-start);if(end-start>16_666_667L)slowAcquires++;if(image!=null){if(closed)old=image;else{old=ready;if(old!=null)replaced++;ready=image;readyAt=end;acquired++;notify=true;long pts=image.getTimestamp();if(previousPts!=Long.MIN_VALUE&&pts>previousPts)workerPtsGapMax=Math.max(workerPtsGapMax,pts-previousPts);if(previousArrival!=0)workerArrivalGapMax=Math.max(workerArrivalGapMax,end-previousArrival);previousPts=pts;previousArrival=end;}}}
            if(old!=null)old.close();if(notify){AsyncRgbaUpload a=async;if(a!=null&&a.state()!=2)a.kick();else listener.onImageAvailable(rr);}
        },handler);
    }
    Surface surface(){return reader.getSurface();}
    private void describeImportCaps(){
        String e=android.opengl.EGL14.eglQueryString(android.opengl.EGL14.eglGetCurrentDisplay(),android.opengl.EGL14.EGL_EXTENSIONS);
        String gl=GLES20.glGetString(GLES20.GL_EXTENSIONS);
        importCaps="native_client:"+hasExt(e,"EGL_ANDROID_get_native_client_buffer")+",native_image:"+hasExt(e,"EGL_ANDROID_image_native_buffer")+",egl_image:"+hasExt(gl,"GL_OES_EGL_image")+",frame_timestamps:"+hasExt(e,"EGL_ANDROID_get_frame_timestamps");
    }
    void startAsync(ImageReader.OnImageAvailableListener listener){
        if(gpuOnly)throw new IllegalStateException("GPU import requires renderer context");
        // CPU RGBA uploads remain on the existing shared worker.
        uploadWorker=new HandlerThread("AIScaler-upload");uploadWorker.start();uploadHandler=new Handler(uploadWorker.getLooper());
        async=new AsyncRgbaUpload(this,uploadHandler,()->listener.onImageAvailable(reader));
    }
    private static boolean hasExt(String all,String ext){return all!=null&&(" "+all+" ").contains(" "+ext+" ");}
    boolean gpuOnly(){return gpuOnly;}
    void checkAvailable(){if(gpuOnly){retireSyncImport(false);if(needsImportPoll()&&hasReady())syncImportBusy++;}}
    // Poll again after submission; never wait or release before the copy fence.
    void pollImport(){if(gpuOnly)retireSyncImport(false);}
    boolean needsImportPoll(){return syncRetained[0]!=null;}
    void retireSyncImport(boolean wait){
        if(syncRetained[0]==null)return;
        if(!GpuNative.retireImport(wait)){
            if(wait)throw new IllegalStateException("GPU import retirement failed");
            return;
        }
        Image image=syncRetained[0];syncRetained[0]=null;
        syncImportFenceMax=Math.max(syncImportFenceMax,System.nanoTime()-syncImportAt);syncImportRetired++;
        image.close();
    }
    boolean synchronous(){AsyncRgbaUpload a=async;return a==null||a.state()==2;}
    void discardBefore(long cutoff){
        synchronized(mailbox){resumeCutoff=cutoff;}
        AsyncRgbaUpload a=async;if(a!=null)a.discardBefore(cutoff);
    }
    long acquireAsync(float[] matrix){return async.acquire(matrix);}
    void synchronousFrame(){syncFresh=true;}
    long uploadedArrival(){return uploadedArrival;}
    long captureArrival(){AsyncRgbaUpload a=async;return a==null||syncFresh||a.state()!=1?uploadedArrival:a.captureArrival();}
    void sealSource(){AsyncRgbaUpload a=async;if(a!=null&&!syncFresh&&a.state()==1)a.sealSource();}
    int sourceTexture(int fallback){AsyncRgbaUpload a=async;return a==null||syncFresh?fallback:a.texture(fallback);}
    int exchangeTexture(int expected,int replacement){AsyncRgbaUpload a=async;return a==null||syncFresh?0:a.exchangeTexture(expected,replacement);}
    int returnTexture(int texture){AsyncRgbaUpload a=async;return a==null?0:a.returnTexture(texture);}
    boolean captureReady(){AsyncRgbaUpload a=async;return synchronous()?(!needsImportPoll()&&hasReady()):a.state()==1&&a.hasReady();}
    // Pending work and immediate readiness are different: a busy fence must not
    // lose the final callback or strand a producer Image during idle playout.
    boolean hasPendingWork(){AsyncRgbaUpload a=async;return CapturePolicy.pendingWork(synchronous(),hasReady(),needsImportPoll(),a!=null&&a.state()==1&&a.hasReady());}
    static String sampler2D(String source){
        return source.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D");
    }
    void allocateTexture(int tex){
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,tex);
        String version=GLES20.glGetString(GLES20.GL_VERSION);
        boolean es3=version!=null&&version.startsWith("OpenGL ES 3");
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,es3?android.opengl.GLES30.GL_RGBA8:GLES20.GL_RGBA,width,height,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
        check("allocation");
        String ext=GLES20.glGetString(GLES20.GL_EXTENSIONS);rowLengthSupported=(version!=null&&version.startsWith("OpenGL ES 3"))||(ext!=null&&(" "+ext+" ").contains(" GL_EXT_unpack_subimage "));
    }
    void allocateUnpackBuffer(int buffer){
        GLES30.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER,buffer);
        GLES30.glBufferData(GLES30.GL_PIXEL_UNPACK_BUFFER,width*height*4,null,GLES30.GL_STREAM_DRAW);
        GLES30.glBindBuffer(GLES30.GL_PIXEL_UNPACK_BUFFER,0);
        check("unpack buffer allocation");
    }
    long uploadLatest(int tex,float[] transform){
        if(!gpuOnly)return uploadLatest(tex,transform,null,0);
        retireSyncImport(false);if(needsImportPoll())return Long.MIN_VALUE;
        syncImportAt=System.nanoTime();
        return uploadLatest(tex,transform,syncRetained,0);
    }
    long uploadLatest(int tex,float[] transform,Image[] retained,int unpackBuffer){
        long acquireStart=System.nanoTime();Image image;
        boolean stale;
        synchronized(mailbox){
            image=ready;ready=null;stale=image!=null&&readyAt<resumeCutoff;
            if(stale)resumeDrops++;
            else if(image!=null){uploadedArrival=readyAt;mailboxAgeMax=Math.max(mailboxAgeMax,System.nanoTime()-readyAt);}
        }
        if(stale){image.close();return Long.MIN_VALUE;}
        synchronized(statsLock){acquireMax=Math.max(acquireMax,System.nanoTime()-acquireStart);}
        if(image==null)return Long.MIN_VALUE;
        try{
            if("unchecked".equals(hardwareBufferInfo)){
                try(android.hardware.HardwareBuffer buffer=image.getHardwareBuffer()){
                    hardwareBufferInfo=buffer==null?"null":"format:"+buffer.getFormat()+",usage:"+Long.toHexString(buffer.getUsage())+",layers:"+buffer.getLayers();
                }catch(RuntimeException|LinkageError e){hardwareBufferInfo="unavailable_"+e.getClass().getSimpleName();}
            }
            if(!gpuOnly&&image.getFormat()!=PixelFormat.RGBA_8888)throw new IllegalStateException("Unexpected RGBA image format");
            // Surface replacement can briefly deliver a buffer of the previous geometry.
            if(image.getWidth()!=width||image.getHeight()!=height){synchronized(mailbox){geometryDrops++;}return Long.MIN_VALUE;}
            // Never CPU-map an image whose producer fence explicitly timed out.
            // Mapping the same buffer can wait on the GPU and hold up the producer.
            boolean readyForGpu=false;
            if(android.os.Build.VERSION.SDK_INT>=33){
                long fenceStart=System.nanoTime();
                try(android.hardware.SyncFence fence=image.getFence()){
                    readyForGpu=!fence.isValid()||fence.await(FENCE_WAIT);
                    if(!readyForGpu){synchronized(statsLock){hardwareFenceTimeouts++;}return Long.MIN_VALUE;}
                }catch(java.io.IOException|RuntimeException|LinkageError e){hardwareDisabled=true;hardwarePath="fence_unavailable";}
                finally{synchronized(statsLock){hardwareFenceWaitMax=Math.max(hardwareFenceWaitMax,System.nanoTime()-fenceStart);}}
            }
            if(retained!=null&&!hardwareDisabled&&android.os.Build.VERSION.SDK_INT>=33&&GpuNative.AVAILABLE){
                if(readyForGpu){long importStart=System.nanoTime();
                    try(android.hardware.HardwareBuffer buffer=image.getHardwareBuffer()){
                        Rect c=image.getCropRect();boolean flip=c.left==0&&c.top==0&&c.right==width&&c.bottom==height;
                        synchronized(statsLock){importAttempts++;}
                        int imported=buffer==null?0:GpuNative.copyBuffer(buffer,buffer.getId(),tex,width,height,flip);
                        if(imported!=0){
                            // Keep the producer Image acquired until the GPU copy fence signals.
                            retained[0]=image;setTransform(image,transform);if(flip)Matrix.setIdentityM(transform,0);hardwarePath=imported==2?"gpu_import_external":"gpu_import_blit";
                            synchronized(statsLock){hardwareImports++;hardwareImportMax=Math.max(hardwareImportMax,System.nanoTime()-importStart);}
                            return image.getTimestamp();
                        }
                        GpuNative.releaseImports();hardwareDisabled=true;hardwarePath="import_unsupported";
                    }catch(RuntimeException|LinkageError e){hardwareDisabled=true;hardwarePath="import_exception";if(retained[0]==image){GLES20.glFinish();if(!GpuNative.retireImport(true))throw new IllegalStateException("GPU import retirement failed",e);retained[0]=null;}}
                }
                synchronized(statsLock){hardwareFallbacks++;}
            }else if(retained!=null&&importRequested){if("not_attempted".equals(hardwarePath))hardwarePath="native_or_api_unavailable";synchronized(statsLock){hardwareFallbacks++;}}
            if(gpuOnly)throw new IllegalStateException("GPU-only import failed: "+hardwarePath); // Never map a GPU-only producer buffer.
            Image.Plane[] planes=image.getPlanes();
            if(planes.length!=1||planes[0].getPixelStride()!=4)throw new IllegalStateException("Unexpected RGBA pixel stride");
            Image.Plane plane=planes[0];
            ByteBuffer src=plane.getBuffer();
            int base=src.position(),limit=src.limit(),row=width*4,stride=plane.getRowStride();
            if(stride<row||(long)base+(long)(height-1)*stride+row>limit)throw new IllegalStateException("Invalid RGBA row stride");
            // Only inspect already mapped CPU planes. Hardware imports never map for tracing.
            if(traceStrips){
                Rect crop=image.getCropRect();
                boolean full=crop.left==0&&crop.top==0&&crop.right==width&&crop.bottom==height;
                strips.record(image.getTimestamp(),full?FrameStrip.cpu(src,width,height,stride):"cropped");
            }
            if(unpackBuffer!=0){
                long uploadStart=System.nanoTime();
                if(!GpuNative.uploadRgba(src,base,stride,tex,unpackBuffer,width,height))
                    throw new IllegalStateException("Shared RGBA pixel unpack upload failed");
                synchronized(statsLock){
                    rowStride=stride;packedRows++;uploads++;
                    uploadMax=Math.max(uploadMax,System.nanoTime()-uploadStart);
                }
                if(!importRequested)hardwarePath="rgba_pbo_upload";
                setTransform(image,transform);
                return image.getTimestamp();
            }
            synchronized(statsLock){rowStride=stride;}long packStart=System.nanoTime();
            boolean useRowLength=stride!=row&&rowLengthSupported&&stride%4==0;
            ByteBuffer upload;
            if(stride==row||useRowLength){upload=src;synchronized(statsLock){directRows++;}}
            else{synchronized(statsLock){packedRows++;}
                int size=row*height;
                if(packed==null||packed.capacity()<size)packed=ByteBuffer.allocateDirect(size);
                packed.clear();
                for(int y=0;y<height;y++){
                    int start=base+y*stride;
                    src.limit(limit);src.position(start);src.limit(start+row);
                    packed.put(src);
                }
                packed.flip();upload=packed;
            }
            synchronized(statsLock){packMax=Math.max(packMax,System.nanoTime()-packStart);}long uploadStart=System.nanoTime();
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,tex);
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT,1);
            try{if(useRowLength)GLES20.glPixelStorei(UNPACK_ROW_LENGTH,stride/4);
                GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D,0,0,0,width,height,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,upload);
            }finally{if(useRowLength)GLES20.glPixelStorei(UNPACK_ROW_LENGTH,0);GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT,4);}
            check("upload");synchronized(statsLock){uploads++;uploadMax=Math.max(uploadMax,System.nanoTime()-uploadStart);}
            setTransform(image,transform);
            return image.getTimestamp();
        }finally{if(retained==null||retained[0]!=image)image.close();}
    }
    private void setTransform(Image image,float[] transform){
            Rect c=image.getCropRect();
            if(c.isEmpty()||c.left<0||c.top<0||c.right>width||c.bottom>height)throw new IllegalStateException("Invalid RGBA crop");
            // CPU image row zero is the top; GLES texture row zero is v=0.
            Matrix.setIdentityM(transform,0);
            transform[0]=c.width()/(float)width;
            transform[5]=-c.height()/(float)height;
            transform[12]=c.left/(float)width;
            transform[13]=c.bottom/(float)height;
    }
    boolean hasReady(){synchronized(mailbox){return ready!=null;}}
    String takeStats(){String workerStats;synchronized(mailbox){workerStats=" reader_callbacks="+readerCallbacks+" reader_empty_acquires="+emptyAcquires+" worker_acquired="+acquired+" mailbox_replaced="+replaced+" acquire_errors="+acquireErrors+" geometry_drops="+geometryDrops+" worker_acquire_over_16ms="+slowAcquires+" resume_mailbox_drops="+resumeDrops+" worker_acquire_max_us="+workerAcquireMax/1000+" mailbox_age_max_us="+mailboxAgeMax/1000+" worker_pts_gap_max_us="+workerPtsGapMax/1000+" worker_arrival_gap_max_us="+workerArrivalGapMax/1000;acquired=replaced=acquireErrors=geometryDrops=slowAcquires=resumeDrops=readerCallbacks=emptyAcquires=0;workerAcquireMax=mailboxAgeMax=workerPtsGapMax=workerArrivalGapMax=0;}String s;synchronized(statsLock){s=" rgba_uploads="+uploads+" rgba_stride="+rowStride+" rgba_row_length="+rowLengthSupported+" rgba_direct="+directRows+" rgba_packed="+packedRows+" acquire_cpu_max_us="+acquireMax/1000+" pack_cpu_max_us="+packMax/1000+" upload_cpu_max_us="+uploadMax/1000+" reader_gpu_only="+gpuOnly+" reader_usage="+Long.toHexString(android.os.Build.VERSION.SDK_INT>=33?reader.getUsage():HardwareBuffer.USAGE_CPU_READ_OFTEN)+" hardware_import_requested="+importRequested+" hardware_import_attempts="+importAttempts+" hardware_imports="+hardwareImports+" hardware_fallbacks="+hardwareFallbacks+" hardware_acquire_fence_timeouts="+hardwareFenceTimeouts+" hardware_import_cpu_max_us="+hardwareImportMax/1000+" hardware_acquire_fence_wait_max_us="+hardwareFenceWaitMax/1000;hardwareImportMax=hardwareFenceWaitMax=0;importAttempts=hardwareImports=hardwareFallbacks=hardwareFenceTimeouts=0;uploads=directRows=packedRows=0;acquireMax=packMax=uploadMax=0;}String syncStats=gpuOnly?" eglimage_cache=off sync_import_retired="+syncImportRetired+" sync_import_blocked_ticks="+syncImportBusy+" sync_import_pending="+(needsImportPoll()?1:0)+" sync_import_fence_max_us="+syncImportFenceMax/1000:"";syncImportRetired=syncImportBusy=0;syncImportFenceMax=0;return s+workerStats+syncStats+" import_caps="+importCaps+" hardware_buffer="+hardwareBufferInfo+" zero_copy="+hardwarePath+" capture_upload_threads="+(uploadWorker==null?1:2)+(async==null?" async_rgba=disabled":async.takeStats());}
    private static void check(String stage){
        int error=GLES20.glGetError();if(error!=GLES20.GL_NO_ERROR)throw new IllegalStateException("RGBA "+stage+" GL "+error);
    }
    @Override public void close(){retireSyncImport(true);Image old;synchronized(mailbox){if(closed)return;closed=true;old=ready;ready=null;}if(old!=null)old.close();reader.setOnImageAvailableListener(null,null);Runnable finish=()->handler.post(()->{try{reader.close();}finally{worker.quitSafely();}});if(async!=null&&uploadHandler!=null){async.close();uploadHandler.post(finish);uploadWorker.quitSafely();}else finish.run();}
}
