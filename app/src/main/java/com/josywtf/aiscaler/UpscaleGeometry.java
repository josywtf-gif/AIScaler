package com.josywtf.aiscaler;

// Fixed 720p capture in both orientations. Presentation
// matches the actual window; the renderer fits or stretches within it.
final class UpscaleGeometry {
    static final int SOURCE_RESOLUTION=720;
    static final String CAPTURE_KEY="captureResolution";
    static int[] outputSize(int width,int height){return new int[]{Math.max(1,width),Math.max(1,height)};}
    static int[] size(int width,int height,int density){
        int h=SOURCE_RESOLUTION,w=1280,dpi=Math.max(72,Math.min(480,density));
        return width>=height?new int[]{w,h,dpi}:new int[]{h,w,dpi};
    }
}
