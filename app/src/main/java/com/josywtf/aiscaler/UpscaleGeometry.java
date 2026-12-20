package com.josywtf.aiscaler;

// Fixed 720p capture and presentation in both orientations.
final class UpscaleGeometry {
    static final int SOURCE_RESOLUTION=720;
    static final String CAPTURE_KEY="captureResolution";
    static int[] outputSize(int width,int height){return width>=height?new int[]{1280,720}:new int[]{720,1280};}
    static int[] size(int width,int height,int density){
        int h=SOURCE_RESOLUTION,w=1280,dpi=Math.max(72,Math.min(480,density));
        return width>=height?new int[]{w,h,dpi}:new int[]{h,w,dpi};
    }
}
