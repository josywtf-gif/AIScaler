package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class FrameGeneration {
    static final String TARGET_KEY="frameTarget", MOTION_SCALE_KEY="frameMotionScale",
        LIMIT_ENABLED_KEY="fpsLimiterEnabled", LIMIT_KEY="fpsLimiter";
    static int mode(SharedPreferences p){return configured(p)?FrameTiming.target(p.getInt(TARGET_KEY,60)):0;}
    static boolean configured(SharedPreferences p){return LosslessFile.ready(p)&&normalize(p.getInt("frameMode",0))!=0;}
    // Preserve the on/off state of the removed legacy modes.
    static int normalize(int v){return v==2||v==3||v==4||v>=45&&v<=120?60:0;}
    static boolean fixed(int mode){return mode>=45&&mode<=120;}
    static int limiter(SharedPreferences p){return p.getBoolean(LIMIT_ENABLED_KEY,false)?FrameTiming.limiter(p.getInt(LIMIT_KEY,60)):0;}
    static int cap(int mode,int displayHz,int limit){return FrameTiming.cap(mode,displayHz,limit);}
    static boolean timingKey(String key){return "frameMode".equals(key)||TARGET_KEY.equals(key)||LIMIT_ENABLED_KEY.equals(key)||LIMIT_KEY.equals(key)||LosslessFile.STATUS_KEY.equals(key);}
}
