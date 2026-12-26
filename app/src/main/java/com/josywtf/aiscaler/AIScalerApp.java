package com.josywtf.aiscaler;
import android.app.Application;
public final class AIScalerApp extends Application {
    @Override public void onCreate(){
        super.onCreate();
        android.content.SharedPreferences prefs=Ui.prefs(this);
        if(prefs.contains("rgbaCapture")||prefs.contains("hardwareImport")||prefs.contains("directOutput")||prefs.contains("nativeCapture"))
            prefs.edit().remove("rgbaCapture").remove("hardwareImport").remove("directOutput").remove("nativeCapture").apply();
        // Preserve the previous quality choice; the obsolete standalone upscale
        // is not a quality setting and is intentionally not migrated.
        if(prefs.contains("qualityEnabled")||prefs.contains("upscaleEnabled")||prefs.contains("fsrEnabled")||prefs.contains("fsrScale")){
            android.content.SharedPreferences.Editor edit=prefs.edit();
            if(prefs.contains("qualityEnabled"))edit.putInt("qualityLevel",prefs.getBoolean("qualityEnabled",false)?ImageQuality.clamp(prefs.getInt("qualityLevel",1),1,5):0);
            edit.remove("qualityEnabled").remove("upscaleEnabled").remove("fsrEnabled").remove("fsrScale").apply();
        }
        // An active color grade owns saturation; Quality remains independent.
        if(PostProcess.normalize(prefs.getInt(PostProcess.KEY,0))!=0)prefs.edit().putBoolean(ImageQuality.SATURATION_ENABLED,false).apply();
        int oldMode=prefs.getInt("frameMode",0),mode=FrameGeneration.normalize(oldMode);
        if(oldMode!=mode)prefs.edit().putInt("frameMode",mode).apply();
        int target=prefs.getInt(FrameGeneration.TARGET_KEY,60);
        if(target!=FrameTiming.adaptiveTarget(target)||prefs.contains(FrameGeneration.LIMIT_KEY)||prefs.contains(FrameGeneration.LIMIT_ENABLED_KEY))
            prefs.edit().putInt(FrameGeneration.TARGET_KEY,FrameTiming.adaptiveTarget(target))
                .remove(FrameGeneration.LIMIT_KEY).remove(FrameGeneration.LIMIT_ENABLED_KEY).apply();
        // Full-screen is the new default; user may switch it off after this one-time migration.
        if(!prefs.getBoolean("fullscreenDefaultV75",false))prefs.edit().putBoolean("stretch",true).putBoolean("fullscreenDefaultV75",true).apply();
        LosslessFile.initialize(this);
        Thread.UncaughtExceptionHandler previous=Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread,error)->{
            try{SessionErrors.record(this,thread.getName()+": "+android.util.Log.getStackTraceString(error));}catch(Throwable ignored){}
            if(previous!=null)previous.uncaughtException(thread,error);
            else {android.os.Process.killProcess(android.os.Process.myPid());System.exit(10);}
        });
    }
}
