package com.josywtf.aiscaler;
final class LsfgNative {
    static { System.loadLibrary("aiscaler_lsfg"); }
    static native String validate(String dllPath);
    static native long create(String dllPath,int width,int height,int extra);
    static native int inputFbo(long handle,int index);
    static native int texture(long handle,int index);
    static native void generate(long handle);
    static native void destroy(long handle);
    private LsfgNative(){}
}
