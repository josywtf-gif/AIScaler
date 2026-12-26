package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class ImageQuality {
    static final int MIN=AIQuality.MIN,MAX=AIQuality.MAX;
    static int clamp(int value,int min,int max){return Math.max(min,Math.min(max,value));}
    static final String SATURATION_ENABLED="saturationEnabled", QUALITY_ENABLED="qualityEnabled";
    static boolean saturationEnabled(SharedPreferences p){return PostProcess.normalize(p.getInt(PostProcess.KEY,0))==0&&p.getBoolean(SATURATION_ENABLED,p.getInt("sat",100)>100);}
    static int qualityLevel(SharedPreferences p){return clamp(p.getInt("qualityLevel",MIN),MIN,MAX);}
    static int saturationLevel(SharedPreferences p){return AIQuality.saturationLevel(p.getInt("sat",105));}
    static int effectiveQuality(SharedPreferences p){return p.getBoolean(QUALITY_ENABLED,true)?qualityLevel(p):0;}
    /** Immutable settings transaction, published to the GL thread by the activity. */
    static final class Settings {
        final int mode,quality,grade,saturation,motionScale,limiter;final boolean stretch,simpleSynthesis;
        Settings(SharedPreferences p){
            java.util.Map<String,?> values=p.getAll();
            mode=FrameGeneration.normalize(integer(values,"frameMode",0))==0?0:FrameTiming.target(integer(values,FrameGeneration.TARGET_KEY,60));
            motionScale=FrameTiming.scale(integer(values,FrameGeneration.MOTION_SCALE_KEY,100));
            limiter=Boolean.TRUE.equals(values.get(FrameGeneration.LIMIT_ENABLED_KEY))?FrameTiming.limiter(integer(values,FrameGeneration.LIMIT_KEY,60)):0;
            // Use the current synthesis policy even on upgrades with a legacy preference.
            simpleSynthesis=CapturePolicy.simple(CapturePolicy.SYNTH_DEFAULT);
            quality=Boolean.FALSE.equals(values.get(QUALITY_ENABLED))?0:clamp(integer(values,"qualityLevel",MIN),MIN,MAX);
            grade=PostProcess.normalize(integer(values,PostProcess.KEY,0));
            int sat=integer(values,"sat",105);
            Object enabled=values.get(SATURATION_ENABLED);
            saturation=grade==0&&(enabled instanceof Boolean?(Boolean)enabled:integer(values,"sat",100)>100)?AIQuality.saturationPercent(AIQuality.saturationLevel(sat)):100;
            Object fit=values.get("stretch");stretch=!(fit instanceof Boolean)||((Boolean)fit);
        }
        private static int integer(java.util.Map<String,?> values,String key,int fallback){Object v=values.get(key);return v instanceof Integer?(Integer)v:fallback;}
    }
    static int effectiveSaturation(SharedPreferences p){return saturationEnabled(p)?AIQuality.saturationPercent(saturationLevel(p)):100;}
    static String levelLabel(int level){return level==0?"Выкл.":Integer.toString(level);}
    static float saturation(SharedPreferences p){return effectiveSaturation(p)/100f;}
}
