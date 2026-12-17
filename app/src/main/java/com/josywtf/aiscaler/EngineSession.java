package com.josywtf.aiscaler;
public final class EngineSession extends IEngineSession.Stub {
    public EngineSession() {}
    @Override public int uid(){return android.os.Process.myUid();}
    @Override public void destroy(){System.exit(0);}
}
