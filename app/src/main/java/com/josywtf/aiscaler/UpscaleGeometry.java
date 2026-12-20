package com.josywtf.aiscaler;

// The virtual display and frame generation stay at fixed 720p. Presentation
// matches the actual window; the renderer fits or stretches within it.
final class UpscaleGeometry {
    static final int SOURCE_RESOLUTION=720;
    static int[] outputSize(int width,int height){return new int[]{Math.max(1,width),Math.max(1,height)};}
    static int[] size(int width,int height,int density){
        return width>=height?new int[]{1280,720,Math.max(72,Math.min(480,density))}:new int[]{720,1280,Math.max(72,Math.min(480,density))};
    }
}
