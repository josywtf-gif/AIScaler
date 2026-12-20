package com.josywtf.aiscaler;

// Capture and frame generation stay at 720p. Only the presentation surface changes.
final class UpscaleGeometry {
    static final int SOURCE_RESOLUTION=720;
    static int[] targetSize(boolean landscape,boolean upscale){
        if(upscale)return landscape?new int[]{1920,1080}:new int[]{1080,1920};
        return landscape?new int[]{1280,720}:new int[]{720,1280};
    }
    static int[] size(int width,int height,int density){
        int[] source=targetSize(width>=height,false);
        return new int[]{source[0],source[1],Math.max(72,Math.min(480,density))};
    }
}
