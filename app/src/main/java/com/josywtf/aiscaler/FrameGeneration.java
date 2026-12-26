package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class FrameGeneration {
    static final String TARGET_KEY="frameTarget", MOTION_SCALE_KEY="frameMotionScale",
        LIMIT_ENABLED_KEY="fpsLimiterEnabled", LIMIT_KEY="fpsLimiter";
    static final int DEFAULT_MOTION_SCALE=75;
    static int mode(SharedPreferences p){return configured(p)?FrameTiming.adaptiveTarget(p.getInt(TARGET_KEY,60)):0;}
    static boolean configured(SharedPreferences p){return LosslessFile.ready(p)&&normalize(p.getInt("frameMode",0))!=0;}
    // Preserve the on/off state of the removed legacy modes.
    static int normalize(int v){return v==2||v==3||v==4||v>=45&&v<=120?60:0;}
    static boolean fixed(int mode){return mode>=45&&mode<=120;}
    static int cap(int mode,int displayHz){return FrameTiming.cap(mode,displayHz,0);}
    static boolean timingKey(String key){return "frameMode".equals(key)||TARGET_KEY.equals(key)||LosslessFile.STATUS_KEY.equals(key);}
}
