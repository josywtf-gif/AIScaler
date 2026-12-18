package com.josywtf.aiscaler;
import android.content.SharedPreferences;

// Size the virtual display before Android draws the game. Never downsample a captured frame.
final class AIRenderScale {
    static final String ENABLED="fsrEnabled", MODE="fsrScale";
    static final int[] MODES={83,75,67,50};
    static final String[] LABELS={"Качество · 83%","Баланс · 75%","Производительность · 67%","Максимальная экономия · 50%"};
    static boolean enabled(SharedPreferences p){return p.getBoolean(ENABLED,false);}
    static int mode(SharedPreferences p){int v=p.getInt(MODE,67);for(int m:MODES)if(m==v)return v;return 67;}
    static double ratio(int mode){return mode==83?5.0/6:mode==75?.75:mode==50?.5:2.0/3;}
    static int[] size(int width,int height,int density,SharedPreferences p,boolean direct){
        width=Math.max(1,width);height=Math.max(1,height);
        double cap=Math.min(1.0,Math.min(1440.0/Math.min(width,height),2560.0/Math.max(width,height)));
        double scale=enabled(p)&&!direct?Math.min(cap,ratio(mode(p))):Math.min(cap,p.getBoolean("nativeCapture",false)?1.0:720.0/Math.min(width,height));
        int w=Math.max(240,2*(int)Math.round(width*scale/2)),h=Math.max(240,2*(int)Math.round(height*scale/2));
        if(Math.max(w,h)<320){if(w>=h)w=320;else h=320;}
        return new int[]{w,h,Math.max(72,Math.min(480,(int)Math.round(density*scale)))};
    }
}
