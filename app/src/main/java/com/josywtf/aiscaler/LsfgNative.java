package com.josywtf.aiscaler;
final class LsfgNative {
    static { System.loadLibrary("aiscaler_lsfg"); }
    static native String validate(String dllPath);
    static native long create(int width,int height,int extra);
    static native void init(long handle,String dllPath);
    static native long fence(long handle);
    static native void releaseGl(long handle);
    static native int inputFbo(long handle,int index);
    static native int texture(long handle,int index);
    static native void generate(long handle,long fence);
    static native void destroy(long handle);
    private LsfgNative(){}
}
