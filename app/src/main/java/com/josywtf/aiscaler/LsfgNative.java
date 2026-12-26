package com.josywtf.aiscaler;
final class LsfgNative {
    static { System.loadLibrary("aiscaler_lsfg"); }
    static native String prepare(String dll,String cacheDirectory,String sha256);
    private static void progress(int value){LosslessFile.nativeProgress(value);}
    private LsfgNative(){}
}
