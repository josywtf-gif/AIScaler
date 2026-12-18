package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class ImageQuality {
    static final int MIN=AIQuality.MIN,MAX=AIQuality.MAX;
    static final String SHADER=AIQuality.SHADER;
    static int clamp(int value,int min,int max){return Math.max(min,Math.min(max,value));}
    static float amount(SharedPreferences p){float q=(clamp(p.getInt("qualityLevel",MIN),MIN,MAX)-MIN)/(float)(MAX-MIN);return (float)Math.pow(q,AIQuality.SLIDER_CURVE);}
    static String levelLabel(int level){return level==0?"Выкл.":Integer.toString(level);}
    static float saturation(SharedPreferences p){return clamp(p.getInt("sat",100),0,200)/100f;}
}
