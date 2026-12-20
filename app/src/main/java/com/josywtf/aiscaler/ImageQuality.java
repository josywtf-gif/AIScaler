package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class ImageQuality {
    static final int MIN=AIQuality.MIN,MAX=AIQuality.MAX;
    static int clamp(int value,int min,int max){return Math.max(min,Math.min(max,value));}
    static final String SATURATION_ENABLED="saturationEnabled";
    static boolean saturationEnabled(SharedPreferences p){return PostProcess.normalize(p.getInt(PostProcess.KEY,0))==0&&p.getBoolean(SATURATION_ENABLED,p.getInt("sat",100)>100);}
    static int qualityLevel(SharedPreferences p){return clamp(p.getInt("qualityLevel",MIN),MIN,MAX);}
    static int saturationLevel(SharedPreferences p){return AIQuality.saturationLevel(p.getInt("sat",105));}
    static int effectiveQuality(SharedPreferences p){return qualityLevel(p);}
    static int effectiveSaturation(SharedPreferences p){return saturationEnabled(p)?AIQuality.saturationPercent(saturationLevel(p)):100;}
    static String levelLabel(int level){return level==0?"Выкл.":Integer.toString(level);}
    static float saturation(SharedPreferences p){return effectiveSaturation(p)/100f;}
}
