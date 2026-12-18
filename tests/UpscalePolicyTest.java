package com.josywtf.aiscaler;
public final class UpscalePolicyTest {
    public static void main(String[] args){
        int[] modes={70,60,50,40};
        if(!java.util.Arrays.equals(modes,AIUpscaleConfig.MODES)||AIUpscaleConfig.LABELS.length!=4)
            throw new AssertionError("exactly four profiles");
        for(String label:AIUpscaleConfig.LABELS)if(label.contains("%"))throw new AssertionError("profile percentage visible");
        for(int[] screen:new int[][]{{1920,1080},{3200,1440},{1440,3200},{2560,1440},{1080,1920}}){
            int[] nativeSize=AIUpscaleConfig.size(screen[0],screen[1],420,false,50);
            long prior=(long)nativeSize[0]*nativeSize[1];
            for(int mode:modes){
                int[] s=AIUpscaleConfig.size(screen[0],screen[1],420,true,mode);
                long pixels=(long)s[0]*s[1];
                if(pixels>=prior||s[0]>=nativeSize[0]||s[1]>=nativeSize[1])throw new AssertionError("scale must reduce both dimensions: "+mode);
                if(Math.abs(s[0]-nativeSize[0]*mode/100.0)>2||Math.abs(s[1]-nativeSize[1]*mode/100.0)>2)throw new AssertionError("ratio mismatch: "+mode);
                prior=pixels;
            }
        }
        int[][] expected={{1344,756},{1152,648},{960,540},{768,432}};
        for(int i=0;i<modes.length;i++){
            int[] s=AIUpscaleConfig.size(1920,1080,420,true,modes[i]);
            if(s[0]!=expected[i][0]||s[1]!=expected[i][1])throw new AssertionError("1080p geometry: "+modes[i]);
        }
        for(int legacy:new int[]{83,75,67})if(AIUpscaleConfig.normalize(legacy)!=70)throw new AssertionError("legacy profile migration");
        for(int mode:modes)if(AIUpscaleConfig.normalize(mode)!=mode)throw new AssertionError("valid profile changed");
        System.out.println("FSR four-profile geometry passed");
    }
}
