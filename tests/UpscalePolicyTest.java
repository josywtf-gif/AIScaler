package com.josywtf.aiscaler;
public final class UpscalePolicyTest {
    public static void main(String[] args){
        if(UpscaleGeometry.SOURCE_RESOLUTION!=720)throw new AssertionError("fixed 720p capture");
        for(boolean landscape:new boolean[]{true,false}){
            int[] nativeSize=UpscaleGeometry.targetSize(landscape,false);
            int[] scaled=UpscaleGeometry.targetSize(landscape,true);
            if(!java.util.Arrays.equals(nativeSize,landscape?new int[]{1280,720}:new int[]{720,1280}))throw new AssertionError("720p output");
            if(!java.util.Arrays.equals(scaled,landscape?new int[]{1920,1080}:new int[]{1080,1920}))throw new AssertionError("1080p output");
            for(int[] output:new int[][]{nativeSize,scaled}){
                if(!java.util.Arrays.equals(UpscaleGeometry.size(output[0],output[1],240),landscape?new int[]{1280,720,240}:new int[]{720,1280,240}))throw new AssertionError("capture must not change with upscale");
            }
            if(UpscaleGeometry.size(scaled[0],scaled[1],60)[2]!=72)throw new AssertionError("minimum DPI");
            if(UpscaleGeometry.size(scaled[0],scaled[1],500)[2]!=480)throw new AssertionError("maximum DPI");
        }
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
        System.out.println("720p / 1080p geometry and inset regressions passed");
    }
}
