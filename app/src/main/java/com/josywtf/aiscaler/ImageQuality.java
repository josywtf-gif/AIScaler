package com.josywtf.aiscaler;
import android.content.SharedPreferences;

final class ImageQuality {
    static final int MIN=0,MAX=5;
    static int clamp(int value,int min,int max){return Math.max(min,Math.min(max,value));}
    static float amount(SharedPreferences p){return (clamp(p.getInt("qualityLevel",MIN),MIN,MAX)-MIN)/(float)(MAX-MIN);}
    static String levelLabel(int level){return level==0?"Выкл.":Integer.toString(level);}
    static float saturation(SharedPreferences p){return clamp(p.getInt("sat",100),0,200)/100f;}
    static int mode(SharedPreferences p){return clamp(p.getInt("scaleMode",1),0,2);}
    static String description(int mode){
        switch(mode){
            case 0:return "Билинейное масштабирование, 3 выборки. Минимальная нагрузка.";
            case 2:return "Бикубическое масштабирование, 21 выборка. Больше деталей, выше нагрузка.";
            default:return "5 выборок, адаптивное усиление контуров. Баланс чёткости и нагрузки.";
        }
    }
}
