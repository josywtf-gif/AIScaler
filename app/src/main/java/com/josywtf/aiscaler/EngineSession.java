package com.josywtf.aiscaler;
import android.content.Context;
import android.os.Binder;

public final class EngineSession extends IEngineSession.Stub {
    private final Context app;private final int owner;
    private final DirectLayerCapture direct=new DirectLayerCapture();
    public EngineSession(Context context){app=context;owner=context.getApplicationInfo().uid;}
    private void check(){if(android.os.Process.myUid()!=2000||Binder.getCallingUid()!=owner)throw new SecurityException("Unauthorized session");}
    @Override public int uid(){check();return android.os.Process.myUid();}
    @Override public String foreground(){
        check();long id=Binder.clearCallingIdentity();
        try{TaskTransfer.Task t=TaskTransfer.current(owner/100000,app.getPackageName());return "OK|"+t.token()+"|"+t.activity;}
        catch(Exception e){return "ERROR|"+String.valueOf(e.getMessage());}
        finally{Binder.restoreCallingIdentity(id);}
    }
    @Override public synchronized android.os.Bundle directProbe(String task){
        check();long id=Binder.clearCallingIdentity();
        try{return direct.probe(app,owner,task);}
        catch(Exception|LinkageError e){direct.release();android.os.Bundle error=new android.os.Bundle();error.putString("report","Ошибка нового захвата: "+DirectLayerCapture.error(e));return error;}
        finally{Binder.restoreCallingIdentity(id);}
    }
    @Override public synchronized void releaseDirectProbe(){check();direct.release();}
    @Override public synchronized void destroy(){direct.release();System.exit(0);}
}
