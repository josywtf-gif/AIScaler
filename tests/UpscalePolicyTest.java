package com.josywtf.aiscaler;
public final class UpscalePolicyTest {
    public static void main(String[] args){
        for(int[] screen:new int[][]{{1920,1080},{3200,1440},{1440,3200}}){
            int[] nativeSize=AIUpscaleConfig.size(screen[0],screen[1],420,false,67);
            long prior=(long)nativeSize[0]*nativeSize[1];
            for(int mode:AIUpscaleConfig.MODES){
                int[] s=AIUpscaleConfig.size(screen[0],screen[1],420,true,mode);
                long pixels=(long)s[0]*s[1];
                if(pixels>=prior)throw new AssertionError("scale must reduce pixels: "+mode);
                prior=pixels;
            }
        }
        int[] s=AIUpscaleConfig.size(1920,1080,420,true,67);
        if(s[0]!=1280||s[1]!=720)throw new AssertionError("67% must be 720p");
        s=AIUpscaleConfig.size(1920,1080,420,true,60);
        if(s[0]!=1152||s[1]!=648)throw new AssertionError("60% must be 648p");
        System.out.println("FSR profile geometry passed");
    }
}
