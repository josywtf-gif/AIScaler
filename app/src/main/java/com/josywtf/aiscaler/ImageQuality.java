package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class ImageQuality {
    static final int MIN=AIQuality.MIN,MAX=AIQuality.MAX;
    static final String SHADER=AIQuality.SHADER;
    static int clamp(int value,int min,int max){return Math.max(min,Math.min(max,value));}
    static final String QUALITY_ENABLED="qualityEnabled",SATURATION_ENABLED="saturationEnabled";
    static boolean qualityEnabled(SharedPreferences p){return !AIRenderScale.enabled(p)&&p.getBoolean(QUALITY_ENABLED,p.getInt("qualityLevel",MIN)>MIN);}
    static boolean saturationEnabled(SharedPreferences p){return PostProcess.normalize(p.getInt(PostProcess.KEY,0))==0&&p.getBoolean(SATURATION_ENABLED,p.getInt("sat",100)>100);}
    static int qualityLevel(SharedPreferences p){return clamp(p.getInt("qualityLevel",1),1,MAX);}
    static int saturationLevel(SharedPreferences p){return AIQuality.saturationLevel(p.getInt("sat",105));}
    static int effectiveQuality(SharedPreferences p){return qualityEnabled(p)?qualityLevel(p):0;}
    static int effectiveSaturation(SharedPreferences p){return saturationEnabled(p)?AIQuality.saturationPercent(saturationLevel(p)):100;}
    static float amount(SharedPreferences p){float q=effectiveQuality(p)/(float)MAX;return (float)Math.pow(q,AIQuality.SLIDER_CURVE);}
    static String levelLabel(int level){return level==0?"Выкл.":Integer.toString(level);}
    static float saturation(SharedPreferences p){return effectiveSaturation(p)/100f;}
}
