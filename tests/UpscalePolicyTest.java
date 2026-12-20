package com.josywtf.aiscaler;
public final class UpscalePolicyTest {
    public static void main(String[] args){
        if(UpscaleGeometry.SOURCE_RESOLUTION!=720)throw new AssertionError("fixed 720p capture");
        for(int[] output:new int[][]{{1280,720},{1920,1080},{2400,1080},{1080,2400},{720,1280}}){
            if(!java.util.Arrays.equals(UpscaleGeometry.outputSize(output[0],output[1]),output))throw new AssertionError("native output geometry");
            int[] expected=output[0]>=output[1]?new int[]{1280,720,240}:new int[]{720,1280,240};
            if(!java.util.Arrays.equals(UpscaleGeometry.size(output[0],output[1],240),expected))throw new AssertionError("fixed capture independent of output");
            if(UpscaleGeometry.size(output[0],output[1],60)[2]!=72)throw new AssertionError("minimum DPI");
            if(UpscaleGeometry.size(output[0],output[1],500)[2]!=480)throw new AssertionError("maximum DPI");
        }
        for(int[] mode:new int[][]{{540,960},{600,1068},{720,1280}}){
            if(!java.util.Arrays.equals(UpscaleGeometry.size(2510,1156,240,mode[0]),new int[]{mode[1],mode[0],240}))throw new AssertionError("landscape capture");
            if(!java.util.Arrays.equals(UpscaleGeometry.size(1156,2510,240,mode[0]),new int[]{mode[0],mode[1],240}))throw new AssertionError("portrait capture");
        }
        if(UpscaleGeometry.resolution(999)!=720)throw new AssertionError("invalid preference");
        // Screenshot regressions: about 6% and 12% side bars, with the
        // equally scaled picture aligned to the top of the output.
        if(!ContentCropPolicy.centeredInset(new int[]{30,30,30,0},512,256))throw new AssertionError("narrow inset");
        if(!ContentCropPolicy.centeredInset(new int[]{60,60,60,0},512,256))throw new AssertionError("wide inset");
        if(ContentCropPolicy.centeredInset(new int[]{30,30,3,0},512,256))throw new AssertionError("unrelated asymmetric bars");
        if(ContentCropPolicy.centeredInset(new int[]{30,30,-1,0},512,256))throw new AssertionError("ambiguous dark scene");
        if(ContentCropPolicy.centeredInset(new int[]{0,30,30,0},512,256))throw new AssertionError("one-sided margin");
        // Regression: top-aligned full-width image, 36% black bottom padding.
        int w=512,h=256,bottom=92;
        java.nio.ByteBuffer probe=java.nio.ByteBuffer.allocate(w*h);
        for(int y=bottom;y<h;y++)for(int x=0;x<w;x++)probe.put(y*w+x,(byte)80);
        int[] bars={ContentCropPolicy.edge(probe,w,h,true,false),ContentCropPolicy.edge(probe,w,h,true,true),
            ContentCropPolicy.edge(probe,w,h,false,false),ContentCropPolicy.edge(probe,w,h,false,true)};
        if(bars[2]<bottom||!ContentCropPolicy.singleBottomInset(bars,h))throw new AssertionError("large bottom inset");
        if(ContentCropPolicy.singleBottomInset(new int[]{0,0,10,0},h))throw new AssertionError("small scene edge");
        if(ContentCropPolicy.singleBottomInset(new int[]{-1,0,92,0},h))throw new AssertionError("ambiguous side");
        if(ContentCropPolicy.singleBottomInset(new int[]{0,0,92,20},h))throw new AssertionError("ambiguous top");
        if(ContentCropPolicy.edge(java.nio.ByteBuffer.allocate(w*h),w,h,false,false)!=-1)throw new AssertionError("black frame");
        System.out.println("720p / native geometry and inset regressions passed");
    }
}
