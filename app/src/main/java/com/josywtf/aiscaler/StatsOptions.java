package com.josywtf.aiscaler;

import android.content.SharedPreferences;
import java.util.Locale;

final class StatsOptions {
    private StatsOptions(){}
    static final String[] KEYS={"stat_fps","stat_source","stat_generated","stat_ms","stat_resolution","stat_quality","stat_gpu_load","stat_gpu_temp","stat_gpu_clock","stat_cpu","stat_ram","stat_battery_temp","stat_charge"};
    static final String[] LABELS={"Выходной FPS","Входной FPS","Сгенерированные кадры/с","Средний интервал кадра (≈)","Разрешение захвата","Качество","Загрузка GPU","Температура GPU","Частота GPU","Температура CPU","Оперативная память","Температура аккумулятора","Заряд аккумулятора"};
    static boolean isMetric(String key){for(String k:KEYS)if(k.equals(key))return true;return false;}
    static boolean defaultEnabled(String key){return "stat_fps".equals(key)||"stat_source".equals(key)||"stat_ms".equals(key)||"stat_resolution".equals(key)||"stat_quality".equals(key)||"stat_cpu".equals(key)||"stat_battery_temp".equals(key)||"stat_charge".equals(key);}
    static boolean anyEnabled(SharedPreferences p){for(String k:KEYS)if(p.getBoolean(k,defaultEnabled(k)))return true;return false;}
    static boolean gpuEnabled(SharedPreferences p){return p.getBoolean("stat_gpu_load",false)||p.getBoolean("stat_gpu_temp",false)||p.getBoolean("stat_gpu_clock",false);}
    static String gpuValue(String sample,String key,String suffix,int divisor){
        for(String item:sample.split(" ")){if(!item.startsWith(key+"="))continue;try{double value=Double.parseDouble(item.substring(key.length()+1));if(!Double.isFinite(value)||("gpu_busy_pct".equals(key)&&(value<0||value>100))||("gpu_freq_hz".equals(key)&&value<0))return "—";return String.format(Locale.US,divisor!=1||"gpu_busy_pct".equals(key)?"%.0f%s":"%.1f%s",value/divisor,suffix);}catch(NumberFormatException ignored){return "—";}}
        return "—";
    }
}
