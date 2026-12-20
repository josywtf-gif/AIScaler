package com.josywtf.aiscaler;
import android.content.SharedPreferences;

// Select the presentation resolution without resizing the virtual display.
final class AIRenderScale {
    static final String ENABLED="upscaleEnabled";
    static boolean enabled(SharedPreferences p){return p.getBoolean(ENABLED,false);}
    static int[] targetSize(boolean landscape,SharedPreferences p,boolean direct){
        return UpscaleGeometry.targetSize(landscape,enabled(p)&&!direct);
    }
}
