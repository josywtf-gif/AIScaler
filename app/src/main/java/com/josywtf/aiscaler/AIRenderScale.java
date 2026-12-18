package com.josywtf.aiscaler;
import android.content.SharedPreferences;

// Size the virtual display before Android draws the game. Never downsample a captured frame.
final class AIRenderScale {
    static final String ENABLED="fsrEnabled", MODE="fsrScale";
    static final int[] MODES=AIUpscaleConfig.MODES;
    static final String[] LABELS=AIUpscaleConfig.LABELS;
    static boolean enabled(SharedPreferences p){return p.getBoolean(ENABLED,false);}
    static int mode(SharedPreferences p){int v=p.getInt(MODE,AIUpscaleConfig.DEFAULT_MODE);for(int m:MODES)if(m==v)return v;return AIUpscaleConfig.DEFAULT_MODE;}
    static double ratio(int mode){return AIUpscaleConfig.ratio(mode);}
    static int[] size(int width,int height,int density,SharedPreferences p,boolean direct){
        width=Math.max(1,width);height=Math.max(1,height);
        return AIUpscaleConfig.size(width,height,density,enabled(p)&&!direct,mode(p));
    }
}
