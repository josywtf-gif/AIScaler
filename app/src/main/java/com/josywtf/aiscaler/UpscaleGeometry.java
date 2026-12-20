package com.josywtf.aiscaler;

// One session-sized 600p or 720p capture and presentation, preserving display aspect ratio.
final class UpscaleGeometry {
    static final int SOURCE_RESOLUTION=720;
    static final String CAPTURE_KEY="captureResolution";
    static int normalize(int resolution){return resolution==600?600:SOURCE_RESOLUTION;}
    static int[] outputSize(int width,int height){return outputSize(width,height,SOURCE_RESOLUTION);}
    static int[] outputSize(int width,int height,int resolution){
        int shortEdge=normalize(resolution);
        if(width<=0||height<=0){width=16;height=9;}
        // Respect the virtual-display service's existing 2560 long-edge limit.
        double scale=Math.min(shortEdge/(double)Math.min(width,height),2560.0/Math.max(width,height));
        return new int[]{Math.max(1,(int)Math.round(width*scale)),Math.max(1,(int)Math.round(height*scale))};
    }
    static int[] orient(int width,int height,boolean landscape){
        int longer=Math.max(width,height),shorter=Math.min(width,height);
        return landscape?new int[]{longer,shorter}:new int[]{shorter,longer};
    }
    static int[] size(int width,int height,int density){
        int[] output=outputSize(width,height);
        return new int[]{output[0],output[1],Math.max(72,Math.min(480,density))};
    }
}
