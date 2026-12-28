package com.josywtf.aiscaler;

// One session-sized 360p, 480p, 540p, 600p, 720p or 1080p capture and presentation, preserving display aspect ratio.
final class UpscaleGeometry {
    static final int SOURCE_RESOLUTION=720;
    static final String CAPTURE_KEY="captureResolution";
    static int normalize(int resolution){return resolution==360||resolution==480||resolution==540||resolution==600||resolution==1080?resolution:SOURCE_RESOLUTION;}
    static int[] outputSize(int width,int height){return outputSize(width,height,SOURCE_RESOLUTION);}
    static int[] outputSize(int width,int height,int resolution){
        int shortEdge=normalize(resolution);
        if(width<=0||height<=0){width=16;height=9;}
        // Respect the virtual-display service's existing 2560 long-edge limit.
        double scale=Math.min(shortEdge/(double)Math.min(width,height),2560.0/Math.max(width,height));
        int w=Math.max(1,(int)Math.round(width*scale)),h=Math.max(1,(int)Math.round(height*scale));
        // Align the long edge to 16 pixels; preserve the selected 360/480/540/600/720/1080 short edge, subject to the long-edge limit.
        if(w>h)w=alignLong(w,h);else if(h>w)h=alignLong(h,w);
        return new int[]{w,h};
    }
    private static int alignLong(int longer,int shorter){return Math.max(shorter,Math.min(2560,((longer+8)/16)*16));}
    // Center 16:9 on wider landscape sources; never crop portrait or narrower sources.
    static float stretchInset(int width,int height){
        if(width<=0||height<=0||(long)width*9<=(long)height*16)return 0f;
        return (float)((1.0-(16.0*height)/(9.0*width))*0.5);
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
