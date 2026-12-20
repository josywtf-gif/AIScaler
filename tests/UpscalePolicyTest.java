package com.josywtf.aiscaler;
public final class UpscalePolicyTest {
    public static void main(String[] args){
        int[] modes={70,60,50,40};
        if(!java.util.Arrays.equals(modes,AIUpscaleConfig.MODES)||AIUpscaleConfig.LABELS.length!=4)
            throw new AssertionError("exactly four profiles");
        if(!java.util.Arrays.equals(AIUpscaleConfig.LABELS,new String[]{"Ультра качество","Качество","Баланс","Производительность"}))throw new AssertionError("profile labels");
        for(String label:AIUpscaleConfig.LABELS)if(label.contains("%"))throw new AssertionError("profile percentage visible");
        if(!AIUpscaleConfig.RCAS.contains("if(uSharp>0.)")||!AIUpscaleConfig.RCAS.contains("if(uSat==1.)"))throw new AssertionError("disabled RCAS and neutral saturation bypass");
        for(int[] screen:new int[][]{{1920,1080},{3200,1440},{1440,3200},{2560,1440},{1080,1920}}){
            int[] nativeSize=AIUpscaleConfig.size(screen[0],screen[1],420,false,50);
            long prior=(long)nativeSize[0]*nativeSize[1];
            for(int mode:modes){
                int[] s=AIUpscaleConfig.size(screen[0],screen[1],420,true,mode);
                long pixels=(long)s[0]*s[1];
                if(pixels>=prior||s[0]>=nativeSize[0]||s[1]>=nativeSize[1])throw new AssertionError("scale must reduce both dimensions: "+mode);
                if(Math.abs(s[0]-nativeSize[0]*AIUpscaleConfig.ratio(mode))>2||Math.abs(s[1]-nativeSize[1]*AIUpscaleConfig.ratio(mode))>2)throw new AssertionError("ratio mismatch: "+mode);
                prior=pixels;
            }
        }
        if(AIUpscaleConfig.OUTPUT_RESOLUTION!=720)throw new AssertionError("fixed 720p output");
        int[][] expected720={{985,554},{853,480},{753,424},{640,360}};
        int[][] expected1080={{1477,831},{1280,720},{1129,635},{960,540}};
        for(int output:new int[]{720,1080}){
            int[][] expected=output==720?expected720:expected1080;
            for(boolean landscape:new boolean[]{true,false}){
                int[] target=AIUpscaleConfig.targetSize(output,landscape);
                int[] nativeSize=AIUpscaleConfig.size(target[0],target[1],420,false,50);
                if(nativeSize[0]!=target[0]||nativeSize[1]!=target[1])throw new AssertionError("native output geometry");
                for(int i=0;i<modes.length;i++){
                    int[] s=AIUpscaleConfig.size(target[0],target[1],420,true,modes[i]);
                    if(s[0]!=expected[i][landscape?0:1]||s[1]!=expected[i][landscape?1:0])throw new AssertionError(output+"p geometry: "+modes[i]+" "+landscape);
                }
            }
        }
        for(int legacy:new int[]{83,75,67})if(AIUpscaleConfig.normalize(legacy)!=70)throw new AssertionError("legacy profile migration");
        for(int mode:modes)if(AIUpscaleConfig.normalize(mode)!=mode)throw new AssertionError("valid profile changed");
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
        System.out.println("FSR four-profile geometry and inset regressions passed");
    }
}
