package com.josywtf.aiscaler;
public final class UpscalePolicyTest {
    public static void main(String[] args){
        int[] modes={70,60,50,40};
        if(!java.util.Arrays.equals(modes,AIUpscaleConfig.MODES)||AIUpscaleConfig.LABELS.length!=4)
            throw new AssertionError("exactly four profiles");
        if(!java.util.Arrays.equals(AIUpscaleConfig.LABELS,new String[]{"Ультра качество","Качество","Баланс","Производительность"}))throw new AssertionError("profile labels");
        for(String label:AIUpscaleConfig.LABELS)if(label.contains("%"))throw new AssertionError("profile percentage visible");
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
        int[][] expected1080={{1477,831},{1280,720},{1129,635},{960,540}};
        for(boolean landscape:new boolean[]{true,false}){
            int[] target=AIUpscaleConfig.targetSize(landscape);
            int[] nativeSize=AIUpscaleConfig.size(target[0],target[1],420,false,50);
            if(nativeSize[0]!=target[0]||nativeSize[1]!=target[1])throw new AssertionError("native output geometry");
            for(int k=0;k<modes.length;k++){
                int[] s=AIUpscaleConfig.size(target[0],target[1],420,true,modes[k]);
                if(s[0]!=expected1080[k][landscape?0:1]||s[1]!=expected1080[k][landscape?1:0])throw new AssertionError("1080p geometry: "+modes[k]);
            }
        }
        if(!java.util.Arrays.equals(AIUpscaleConfig.sourceBaseline(2400,1080,true),new int[]{1920,864}))throw new AssertionError("wide task");
        if(!java.util.Arrays.equals(AIUpscaleConfig.sourceBaseline(2400,1080,false),new int[]{864,1920}))throw new AssertionError("wide rotation");
        if(!java.util.Arrays.equals(AIUpscaleConfig.sourceBaseline(1280,720,true),new int[]{1920,1080}))throw new AssertionError("16:9 task");
        if(!java.util.Arrays.equals(AIUpscaleConfig.fitSize(1280,720,1920,1080),new int[]{1920,1080}))throw new AssertionError("game after launcher");
        if(!java.util.Arrays.equals(AIUpscaleConfig.fitSize(1200,540,1920,1080),new int[]{1920,864}))throw new AssertionError("wide game");
        for(int legacy:new int[]{83,75,67})if(AIUpscaleConfig.normalize(legacy)!=70)throw new AssertionError("legacy profile migration");
        for(int mode:modes)if(AIUpscaleConfig.normalize(mode)!=mode)throw new AssertionError("valid profile changed");
        // Screenshot regressions: about 6% and 12% side bars, with the
        // equally scaled picture aligned to the top of the output.
        if(!ContentCropPolicy.centeredInset(new int[]{30,30,30,0},512,256))throw new AssertionError("narrow inset");
        if(!ContentCropPolicy.centeredInset(new int[]{60,60,60,0},512,256))throw new AssertionError("wide inset");
        if(ContentCropPolicy.centeredInset(new int[]{30,30,3,0},512,256))throw new AssertionError("unrelated asymmetric bars");
        if(ContentCropPolicy.centeredInset(new int[]{30,30,-1,0},512,256))throw new AssertionError("ambiguous dark scene");
        if(ContentCropPolicy.centeredInset(new int[]{0,30,30,0},512,256))throw new AssertionError("one-sided margin");
        System.out.println("FSR four-profile geometry and centered inset passed");
    }
}
