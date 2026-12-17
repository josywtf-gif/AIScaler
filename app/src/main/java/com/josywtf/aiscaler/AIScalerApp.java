package com.josywtf.aiscaler;
import android.app.Application;
public final class AIScalerApp extends Application {
    @Override public void onCreate(){
        super.onCreate();
        Thread.UncaughtExceptionHandler previous=Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread,error)->{
            try{SessionErrors.record(this,thread.getName()+": "+android.util.Log.getStackTraceString(error));}catch(Throwable ignored){}
            if(previous!=null)previous.uncaughtException(thread,error);
            else {android.os.Process.killProcess(android.os.Process.myPid());System.exit(10);}
        });
    }
}
