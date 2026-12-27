package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class ImageQuality {
    static final int MIN=AIQuality.MIN,MAX=AIQuality.MAX;
    static int clamp(int value,int min,int max){return Math.max(min,Math.min(max,value));}
    static final String SATURATION_ENABLED="saturationEnabled", QUALITY_ENABLED="qualityEnabled", QUALITY_MODE="qualityMode";
    static boolean saturationEnabled(SharedPreferences p){return PostProcess.normalize(p.getInt(PostProcess.KEY,0))==0&&p.getBoolean(SATURATION_ENABLED,p.getInt("sat",100)>100);}
    static int qualityLevel(SharedPreferences p){return qualityLevel(p.getAll());}
    private static int qualityLevel(java.util.Map<String,?> values){
        Object stored=values.get("qualityLevel"),legacy=values.get(QUALITY_ENABLED);
        Boolean enabled=legacy instanceof Boolean?(Boolean)legacy:null;
        return AIQuality.selectedLevel(stored instanceof Integer?(Integer)stored:(Boolean.TRUE.equals(enabled)?MIN:AIQuality.OFF),enabled);
    }
    static int saturationLevel(SharedPreferences p){return AIQuality.saturationLevel(p.getInt("sat",105));}
    static int effectiveQuality(SharedPreferences p){return qualityLevel(p);}
    /** Immutable settings transaction, published to the GL thread by the activity. */
    static final class Settings {
        final int mode,quality,qualityMode,grade,saturation,motionScale;final boolean stretch;
        Settings(SharedPreferences p){
            java.util.Map<String,?> values=p.getAll();
            mode=FrameGeneration.mode(p);
            motionScale=FrameTiming.scale(integer(values,FrameGeneration.MOTION_SCALE_KEY,FrameGeneration.DEFAULT_MOTION_SCALE));
            quality=qualityLevel(values);
            qualityMode=AIQuality.mode(integer(values,QUALITY_MODE,AIQuality.ADRENO));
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
