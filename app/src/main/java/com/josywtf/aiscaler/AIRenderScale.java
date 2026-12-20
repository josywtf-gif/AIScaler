package com.josywtf.aiscaler;
import android.content.SharedPreferences;

// Size the virtual display before Android draws the game, not after capture.
final class AIRenderScale {
    static final String ENABLED="upscaleEnabled";
    static boolean enabled(SharedPreferences p){return p.getBoolean(ENABLED,false);}
    static int[] size(int width,int height,int density,SharedPreferences p,boolean direct){
        return UpscaleGeometry.size(width,height,density,enabled(p)&&!direct);
    }
}
