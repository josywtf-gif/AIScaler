package com.josywtf.aiscaler;

// Selectable 16:9 capture; 720p remains the default. Presentation
// matches the actual window; the renderer fits or stretches within it.
final class UpscaleGeometry {
    static final int SOURCE_RESOLUTION=720;
    static final String CAPTURE_KEY="captureResolution";
    static int resolution(int value){return value==540||value==600||value==720?value:SOURCE_RESOLUTION;}
    static int[] outputSize(int width,int height){return new int[]{Math.max(1,width),Math.max(1,height)};}
    static int[] size(int width,int height,int density){
        return size(width,height,density,SOURCE_RESOLUTION);
    }
    static int[] size(int width,int height,int density,int selected){
        int h=resolution(selected),w=((Math.round(h*16f/9f)+1)&~1),dpi=Math.max(72,Math.min(480,density));
        return width>=height?new int[]{w,h,dpi}:new int[]{h,w,dpi};
    }
}
