package com.josywtf.aiscaler;
public final class LsfgPacingTest {
    private static void require(boolean b,String msg){if(!b)throw new AssertionError(msg);}
    public static void main(String[] args){
        for(int source:new int[]{25,27,30,31,36,39,45}){
            for(int target:new int[]{45,60,73,90,120}){
                if(source>=target||target>source*4)continue;
                LsfgPacing pacing=new LsfgPacing();int generated=0,n=1200;
                for(int i=0;i<n;i++){int mask=pacing.mask(1_000_000_000./source,target);require(mask==0||mask==2||mask==5||mask==7,"phase masks");generated+=Integer.bitCount(mask);}
                double actual=source*(1.+generated/(double)n);
                require(Math.abs(actual-target)<.2,"fractional target: "+source+" -> "+target+" actual "+actual);
            }
        }
        LsfgPacing p=new LsfgPacing();
        for(int i=0;i<8;i++)p.rateBypass(1_000_000_000./60,60,true);
        require(p.rateBypass(1_000_000_000./60,60,false),"stable native-rate bypass");
        for(int i=0;i<2;i++)require(p.rateBypass(1_000_000_000./45,60,true),"exit hysteresis");
        require(!p.rateBypass(1_000_000_000./45,60,true),"leave native-rate bypass");
        require(!p.rateBypass(1_000_000_000./60,90,false),"target change clears bypass");
        long now=1_000_000_000L;
        for(int i=0;i<6;i++)p.feedback(30_000_000L,60,2,33_333_333.,now);
        require(p.blocked(now)&&!p.blocked(now+5_000_000_000L),"workload cooldown");
        require(!LsfgPacing.gap(1_000,20_000_000)&&LsfgPacing.gap(100_000_000,99_000_000),"timestamp ordering");
        require(LsfgPacing.gap(1_000,150_000_000)&&LsfgPacing.stale(1_000,120_000_000,33_333_333.),"scene history gap/stale batch");
        require(!LsfgPacing.overBudget(8_000_000L,60)&&LsfgPacing.overBudget(18_000_000L,60),"budget");
        System.out.println("LSFG fractional target, phase masks, rate hysteresis, stale frames and load guard passed");
    }
}
