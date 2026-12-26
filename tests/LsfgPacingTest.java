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
        LsfgPacing near=new LsfgPacing();
        for(int i=0;i<8;i++)near.rateBypass(1_000_000_000./60,60,true);
        for(int i=0;i<2;i++)require(near.rateBypass(1_000_000_000./55,60,true),"near-rate exit hysteresis");
        require(!near.rateBypass(1_000_000_000./55,60,true),"55 FPS is not the 60 FPS target");
        long now=1_000_000_000L;
        require(p.accuracy(100)==100,"requested accuracy");
        for(int i=0;i<4;i++)p.feedback(30_000_000L,60,2,33_333_333.,now,false);
        require(p.accuracy(100)==100&&!p.blocked(now),"overload must not reinitialize native scale");
        for(int i=0;i<12;i++)p.feedback(40_000_000L,60,2,33_333_333.,now,true);
        require(p.accuracy(100)==100&&!p.blocked(now),"no automatic downscale or backoff");
        require(p.accuracy(75)==75&&!p.blocked(now),"explicit next-session scale");
        LsfgPacing min=new LsfgPacing();min.accuracy(25);
        for(int i=0;i<4;i++)min.feedback(70_000_000L,60,5,40_000_000.,now,true);
        int phases=0;for(int i=0;i<100;i++)phases+=Integer.bitCount(min.mask(40_000_000.,60));
        require(phases==140,"minimum accuracy must not permanently cap 25 -> 60 at 50 FPS");
        require(!LsfgPacing.gap(1_000,20_000_000)&&LsfgPacing.gap(100_000_000,99_000_000),"timestamp ordering");
        require(LsfgPacing.gap(1_000,150_000_000)&&LsfgPacing.stale(1_000,120_000_000,33_333_333.),"scene history gap/stale batch");
        require(LsfgPacing.workBudget(60,33_333_333.)>18_000_000L,"pair budget not refresh budget");
        require(!LsfgPacing.tooLate(20_000_000L,60,33_333_333.),"one missed refresh does not discard batch");
        for(int source:new int[]{25,30,45}){
            double period=1_000_000_000./source;
            require(!LsfgPacing.probeMissed((long)period-1,10,11,60,period),"do not abandon a pending pair before the source deadline");
            require(!LsfgPacing.probeMissed((long)Math.ceil(period)+1,10,10,60,period),"no newer original");
            require(LsfgPacing.probeMissed((long)Math.ceil(period)+1,10,11,60,period),"advance real original after probe deadline");
        }
        require(LsfgPacing.canPresent(11,10,now,now+33_000_000L,33_333_333.,60,60),"late but ordered phase");
        require(!LsfgPacing.canPresent(11,11,now,now,33_333_333.,60,60),"never interpolate after original B");
        require(LsfgPacing.followsOriginal(10,10)&&!LsfgPacing.followsOriginal(10,11)&&!LsfgPacing.followsOriginal(10,9),"phase must follow its actual A");
        LsfgPacing stable=new LsfgPacing();for(int i=0;i<200;i++)require(stable.mask(i%2==0?33_100_000.:33_570_000.,60)==2,"one midpoint for jittering 30 FPS");
        LsfgPacing recurring=new LsfgPacing();recurring.accuracy(100);for(int i=0;i<4;i++){recurring.feedback(35_000_000L,60,2,33_333_333.,now,true);if(i<3)recurring.feedback(10_000_000L,60,2,33_333_333.,now,false);}require(recurring.accuracy(100)==100&&!recurring.blocked(now),"recurring misses must not reset scale or suspend");
        require(!LsfgPacing.canPresent(11,10,now,now+100_000_000L,33_333_333.,60,60),"stale phase");
        require(!LsfgPacing.canPresent(11,10,now,now,33_333_333.,60,90),"target changed");
        long a=1_000_000_000L,b=a+36_000_000L;
        require(LsfgPacing.phaseStamp(a,b,2,1)==a+18_000_000L,"midpoint timestamp");
        require(LsfgPacing.phaseStamp(a,b,5,0)==a+12_000_000L&&LsfgPacing.phaseStamp(a,b,5,2)==a+24_000_000L,"thirds timestamps");
        require(LsfgPacing.phaseStamp(a,b,7,0)<LsfgPacing.phaseStamp(a,b,7,1)&&LsfgPacing.phaseStamp(a,b,7,1)<LsfgPacing.phaseStamp(a,b,7,2),"quarter phase ordering");
        long tick=FrameTiming.period(60);
        require(LsfgPacing.nextPhase(2,2,false,true,0,60,2*tick,false)==LsfgPacing.WAIT,"new pair may run asynchronously");
        require(LsfgPacing.nextPhase(2,2,false,true,tick,60,2*tick,false)==LsfgPacing.ORIGINAL,"missed slot shows B without waiting");
        require(LsfgPacing.nextPhase(2,2,true,true,tick,60,2*tick,false)==1,"ready midpoint");
        require(LsfgPacing.nextPhase(2,2,true,false,tick,60,2*tick,false)==LsfgPacing.ORIGINAL,"no phase after original B or history mismatch");
        require(LsfgPacing.nextPhase(5,5,false,true,tick,90,3*tick,false)==LsfgPacing.SKIP,"missed first third does not discard the second");
        require(LsfgPacing.nextPhase(5,4,true,true,2*tick,90,3*tick,false)==2,"surviving third uses native phase 2");
        require(LsfgPacing.nextPhase(7,7,false,true,tick,120,4*tick,false)==LsfgPacing.SKIP,"missed first quarter retains later phases");
        require(LsfgPacing.nextPhase(7,6,false,true,2*tick,120,4*tick,false)==LsfgPacing.SKIP,"missed second quarter retains third");
        require(LsfgPacing.nextPhase(7,4,true,true,3*tick,120,4*tick,false)==2,"surviving last quarter");
        require(LsfgPacing.nextPhase(7,4,false,true,3*tick,120,4*tick,false)==LsfgPacing.ORIGINAL,"no more phases, show B");
        require(LsfgPacing.nextPhase(5,5,true,true,tick,60,2.4*tick,false)==0,"first third");
        require(LsfgPacing.nextPhase(5,4,true,true,2*tick,60,2.4*tick,false)==2,"second third");
        require(LsfgPacing.nextPhase(7,7,true,true,tick,120,4*tick,false)==0,"first quarter");
        require(LsfgPacing.nextPhase(7,6,true,true,2*tick,120,4*tick,false)==1,"second quarter");
        require(LsfgPacing.nextPhase(7,4,true,true,3*tick,120,4*tick,false)==2,"third quarter");
        require(LsfgPacing.nextPhase(2,2,true,true,8*tick,60,2*tick,true)==LsfgPacing.ORIGINAL,"stale phase is dropped after a real stall");
        require(LsfgPacing.nextPhase(0,0,false,true,0,60,2*tick,false)==LsfgPacing.ORIGINAL,"history-only work never delays original");
        p.submitted(2);p.completed(20_000_000L,3_000_000L,17_000_000L);p.presented();
        String stats=p.takeStats();
        require(stats.contains("lsfg_phases=1")&&stats.contains("lsfg_fence_max_us=3000")&&stats.contains("lsfg_vk_wall_max_us=17000"),"separate timing");
        require(p.takeStats().contains("lsfg_phases=0"),"window counters reset");
        System.out.println("LSFG fractional target, phase masks, rate hysteresis, stale frames and load guard passed");
    }
}
