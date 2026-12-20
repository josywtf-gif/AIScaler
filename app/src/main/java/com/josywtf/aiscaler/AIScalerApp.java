package com.josywtf.aiscaler;
import android.app.Application;
public final class AIScalerApp extends Application {
    @Override public void onCreate(){
        super.onCreate();
        android.content.SharedPreferences prefs=Ui.prefs(this);
        if(prefs.contains("rgbaCapture")||prefs.contains("hardwareImport")||prefs.contains("directOutput")||prefs.contains("nativeCapture"))
            prefs.edit().remove("rgbaCapture").remove("hardwareImport").remove("directOutput").remove("nativeCapture").apply();
        if(prefs.contains(AIRenderScale.MODE)){
            int oldScale=prefs.getInt(AIRenderScale.MODE,AIUpscaleConfig.DEFAULT_MODE);
            int scale=AIUpscaleConfig.normalize(oldScale);
            if(oldScale!=scale)prefs.edit().putInt(AIRenderScale.MODE,scale).apply();
        }
        // Migrate conflicting settings from older builds; FSR and the active grade win.
        if(AIRenderScale.enabled(prefs))prefs.edit().putBoolean(ImageQuality.QUALITY_ENABLED,false).apply();
        if(PostProcess.normalize(prefs.getInt(PostProcess.KEY,0))!=0)prefs.edit().putBoolean(ImageQuality.SATURATION_ENABLED,false).apply();
        int oldMode=prefs.getInt("frameMode",0),mode=FrameGeneration.normalize(oldMode);
        if(oldMode!=mode)prefs.edit().putInt("frameMode",mode).apply();
        // Full-screen is the new default; user may switch it off after this one-time migration.
        if(!prefs.getBoolean("fullscreenDefaultV75",false))prefs.edit().putBoolean("stretch",true).putBoolean("fullscreenDefaultV75",true).apply();
        Thread.UncaughtExceptionHandler previous=Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread,error)->{
            try{SessionErrors.record(this,thread.getName()+": "+android.util.Log.getStackTraceString(error));}catch(Throwable ignored){}
            if(previous!=null)previous.uncaughtException(thread,error);
            else {android.os.Process.killProcess(android.os.Process.myPid());System.exit(10);}
        });
    }
}
