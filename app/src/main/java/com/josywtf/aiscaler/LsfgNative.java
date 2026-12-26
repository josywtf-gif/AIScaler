package com.josywtf.aiscaler;
final class LsfgNative {
    static { System.loadLibrary("aiscaler_lsfg"); }
    static native String prepare(String dll,String cacheDirectory,String sha256);
    private static void progress(int value){LosslessFile.nativeProgress(value);}
    static native long create(int width,int height);
    static native void init(long handle,String directory,String digest,int scale);
    static native long fence(long handle);
    static native void releaseGl(long handle,boolean sameContext);
    static native int inputFbo(long handle,int index);
    static native int texture(long handle,int index);
    // Returns the EGL input fence wait in ns; the Java worker measures total wall time.
    static native long generate(long handle,long fence,int mask);
    static native boolean retire(long handle,long fence);
    private LsfgNative(){}
}
