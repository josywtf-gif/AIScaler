package com.josywtf.aiscaler;
final class CapturePolicy {
    static final String KEY="captureBackend", SYNTH_KEY="fgSynthesis";
    static final int SINGLE=0,SHARED_RGBA=1,SHARED_IMPORT=2,DEFAULT=SINGLE,SYNTH_DEFAULT=0;
    static int normalize(int v){return v>=SINGLE&&v<=SHARED_IMPORT?v:DEFAULT;}
    static final String IMPORT_MIGRATION_KEY="captureImportMigration0985";
    // One-time upgrade to GPU capture on eligible devices; explicit choices remain available.
    static int migrate(int v,boolean migrated,boolean eligible){return !migrated&&eligible?SHARED_IMPORT:normalize(v);}
    // The persisted GPU-import value is unchanged; only CPU RGBA uses a shared context.
    static boolean shared(int v){return normalize(v)==SHARED_RGBA;}
    static boolean hardwareImport(int v){return normalize(v)==SHARED_IMPORT;}
    static boolean gpuOnly(boolean requested,int sdk,boolean es3,boolean nativeAvailable){return requested&&sdk>=33&&es3&&nativeAvailable;}
    static boolean pendingWork(boolean synchronous,boolean mailbox,boolean retirement,boolean asyncReady){return synchronous?(mailbox||retirement):asyncReady;}
    static boolean simple(int v){return v==1;}
    static String label(int v){return normalize(v)==SINGLE?"single_rgba":normalize(v)==SHARED_RGBA?"shared_rgba":"single_import";}
}
