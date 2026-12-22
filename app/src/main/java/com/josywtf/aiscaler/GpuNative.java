package com.josywtf.aiscaler;
import android.hardware.HardwareBuffer;
import java.nio.ByteBuffer;
final class GpuNative {
    static final boolean AVAILABLE;
    static { boolean ok=false;try{System.loadLibrary("aiscaler_gpu");ok=true;}catch(LinkageError|SecurityException ignored){}AVAILABLE=ok; }
    private GpuNative(){}
    // 0 = failed, 1 = GPU blit, 2 = external EGLImage sampling.
    static native int copyBuffer(HardwareBuffer buffer,long id,int target,int w,int h,boolean flip);
    static native boolean uploadRgba(ByteBuffer pixels,int offset,int stride,int target,int unpackBuffer,int width,int height);
    // Nonblocking poll during rendering; wait only on session teardown/resize.
    static native boolean retireImport(boolean wait);
    static native void releaseImports();
    static native boolean timerSupported();
    static native int beginTimer();
    static native void endTimer();
    // -1 pending, -2 disjoint/invalid, >=0 nanoseconds (query consumed).
    static native long pollTimer(int query);
    static native void deleteTimer(int query);
    static native boolean presentSupported();
    static native void stopPresent();
    static native long nextFrameId();
    // -1 pending, -2 unsupported/invalid, positive monotonic timestamp.
    static native long pollPresent(long frameId);
}
