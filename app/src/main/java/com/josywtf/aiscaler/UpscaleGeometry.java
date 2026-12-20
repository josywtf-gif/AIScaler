package com.josywtf.aiscaler;

// The presentation buffer is always 720p. Reduce the producer to 540p only when enabled.
final class UpscaleGeometry {
    static final int OUTPUT_RESOLUTION=720;
    static int[] targetSize(boolean landscape){
        return landscape?new int[]{1280,720}:new int[]{720,1280};
    }
    static int[] size(int width,int height,int density,boolean enabled){
        double scale=enabled?.75:1.;
        return new int[]{(int)Math.round(width*scale),(int)Math.round(height*scale),
            Math.max(72,Math.min(480,(int)Math.round(density*scale)))};
    }
}
