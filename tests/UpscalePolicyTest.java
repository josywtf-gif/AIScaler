package com.josywtf.aiscaler;
public final class UpscalePolicyTest {
    public static void main(String[] args){
        if(UpscaleGeometry.OUTPUT_RESOLUTION!=720)throw new AssertionError("fixed 720p output");
        for(boolean landscape:new boolean[]{true,false}){
            int[] target=UpscaleGeometry.targetSize(landscape);
            int[] nativeSize=UpscaleGeometry.size(target[0],target[1],240,false);
            int[] scaled=UpscaleGeometry.size(target[0],target[1],240,true);
            if(!java.util.Arrays.equals(nativeSize,landscape?new int[]{1280,720,240}:new int[]{720,1280,240}))throw new AssertionError("native output geometry");
            if(!java.util.Arrays.equals(scaled,landscape?new int[]{960,540,180}:new int[]{540,960,180}))throw new AssertionError("540p geometry");
            if((long)scaled[0]*scaled[1]*16!=(long)nativeSize[0]*nativeSize[1]*9)throw new AssertionError("pixel ratio");
            if(UpscaleGeometry.size(target[0],target[1],72,true)[2]!=72)throw new AssertionError("minimum DPI");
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
        System.out.println("540p / 720p geometry and inset regressions passed");
    }
}
