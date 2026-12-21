package com.josywtf.aiscaler;
final class CapturePolicy {
    static final String KEY="captureBackend", SYNTH_KEY="fgSynthesis";
    static final int SINGLE=0,SHARED_RGBA=1,SHARED_IMPORT=2,DEFAULT=SINGLE,SYNTH_DEFAULT=0;
    static int normalize(int v){return v>=SINGLE&&v<=SHARED_IMPORT?v:DEFAULT;}
    static boolean shared(int v){return normalize(v)!=SINGLE;}
    static boolean hardwareImport(int v){return normalize(v)==SHARED_IMPORT;}
    static boolean simple(int v){return v==1;}
    static String label(int v){return normalize(v)==SINGLE?"single_rgba":normalize(v)==SHARED_RGBA?"shared_rgba":"shared_import";}
}
