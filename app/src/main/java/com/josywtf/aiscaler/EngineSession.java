package com.josywtf.aiscaler;
import android.content.Context;
import android.os.Binder;

public final class EngineSession extends IEngineSession.Stub {
    private final Context app;private final int owner;
    public EngineSession(Context context){app=context;owner=context.getApplicationInfo().uid;}
    private void check(){if(android.os.Process.myUid()!=2000||Binder.getCallingUid()!=owner)throw new SecurityException("Unauthorized session");}
    @Override public int uid(){check();return android.os.Process.myUid();}
    @Override public String foreground(){
        check();long id=Binder.clearCallingIdentity();
        try{TaskTransfer.Task t=TaskTransfer.current(owner/100000,app.getPackageName());return "OK|"+t.token()+"|"+t.activity+"|"+t.width+"x"+t.height;}
        catch(Exception e){return "ERROR|"+String.valueOf(e.getMessage());}
        finally{Binder.restoreCallingIdentity(id);}
    }
    @Override public void destroy(){System.exit(0);}
}
