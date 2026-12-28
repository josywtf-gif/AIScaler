package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class ImageQuality {
    static final int MIN=AIQuality.MIN,MAX=AIQuality.MAX;
    static int clamp(int value,int min,int max){return Math.max(min,Math.min(max,value));}
    static final String SATURATION_ENABLED="saturationEnabled", QUALITY_ENABLED="qualityEnabled", QUALITY_MODE=AIQuality.MODE_KEY;
    static int qualityMode(SharedPreferences p){return AIQuality.selectedMode(p.getAll());}
    static boolean qualityKey(String key){return QUALITY_MODE.equals(key)||AIQuality.NORMAL_KEY.equals(key)||AIQuality.FSR1_KEY.equals(key)||"qualityLevel".equals(key)||QUALITY_ENABLED.equals(key);}
    static void setQuality(SharedPreferences p,int mode,int percent){p.edit().putInt(AIQuality.percentKey(mode),AIQuality.percent(percent)).apply();}
    static boolean fsrActive(SharedPreferences p){java.util.Map<String,?> values=p.getAll();return AIQuality.fsrActive(AIQuality.selectedMode(values),AIQuality.selectedPercent(values,AIQuality.FSR1));}
    static boolean saturationEnabled(SharedPreferences p){return PostProcess.normalize(p.getInt(PostProcess.KEY,0))==0&&p.getBoolean(SATURATION_ENABLED,p.getInt("sat",100)>100);}
    static int qualityLevel(SharedPreferences p){java.util.Map<String,?> values=p.getAll();return AIQuality.selectedPercent(values,AIQuality.selectedMode(values));}
    static int saturationLevel(SharedPreferences p){return AIQuality.saturationLevel(p.getInt("sat",105));}
    static int effectiveQuality(SharedPreferences p){return qualityLevel(p);}
    /** Immutable settings transaction, published to the GL thread by the activity. */
    static final class Settings {
        final int mode,quality,qualityMode,grade,saturation,motionScale;final boolean stretch,fpsHud;
        Settings(SharedPreferences p){
            java.util.Map<String,?> values=p.getAll();
            mode=FrameGeneration.mode(p);
            motionScale=FrameTiming.scale(integer(values,FrameGeneration.MOTION_SCALE_KEY,FrameGeneration.DEFAULT_MOTION_SCALE));
            qualityMode=AIQuality.selectedMode(values);
            quality=AIQuality.selectedPercent(values,qualityMode);
            grade=PostProcess.normalize(integer(values,PostProcess.KEY,0));
            int sat=integer(values,"sat",105);
            Object enabled=values.get(SATURATION_ENABLED);
            saturation=grade==0&&(enabled instanceof Boolean?(Boolean)enabled:integer(values,"sat",100)>100)?AIQuality.saturationPercent(AIQuality.saturationLevel(sat)):100;
            fpsHud=Boolean.TRUE.equals(values.get("fpsHud"));
            Object fit=values.get("stretch");stretch=!(fit instanceof Boolean)||((Boolean)fit);
        }
        private static int integer(java.util.Map<String,?> values,String key,int fallback){Object v=values.get(key);return v instanceof Integer?(Integer)v:fallback;}
    }
    static int effectiveSaturation(SharedPreferences p){return saturationEnabled(p)?AIQuality.saturationPercent(saturationLevel(p)):100;}
    static String levelLabel(int level){return level==0?"Выкл.":Integer.toString(level);}
    static float saturation(SharedPreferences p){return effectiveSaturation(p)/100f;}
}
