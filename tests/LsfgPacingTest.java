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
        require(p.accuracy(100)==100,"requested accuracy");
        for(int i=0;i<4;i++)p.feedback(30_000_000L,60,2,33_333_333.,now,false);
        require(p.accuracy(100)==75&&!p.blocked(now),"slow jobs reduce accuracy without five-second disable");
        for(int i=0;i<2;i++)p.feedback(40_000_000L,60,2,33_333_333.,now,true);
        require(p.accuracy(100)==50&&!p.blocked(now),"missed jobs lower accuracy");
        for(int i=0;i<2;i++)p.feedback(40_000_000L,60,2,33_333_333.,now,true);
        require(p.accuracy(100)==25,"accuracy floor");
        for(int i=0;i<2;i++)p.feedback(40_000_000L,60,2,33_333_333.,now,true);
        require(!p.blocked(now)&&p.accuracy(100)==25,"keep generating at accuracy floor");
        require(p.accuracy(75)==75&&!p.blocked(now),"explicit setting resets workload state");
        require(p.accuracy(75)==75,"unchanged setting preserves scale");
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
        LsfgPacing recurring=new LsfgPacing();recurring.accuracy(100);for(int i=0;i<4;i++){recurring.feedback(35_000_000L,60,2,33_333_333.,now,true);if(i<3)recurring.feedback(10_000_000L,60,2,33_333_333.,now,false);}require(recurring.accuracy(100)<100,"recurring misses must reduce workload");
        require(!LsfgPacing.canPresent(11,10,now,now+100_000_000L,33_333_333.,60,60),"stale phase");
        require(!LsfgPacing.canPresent(11,10,now,now,33_333_333.,60,90),"target changed");
        p.submitted(2);p.completed(20_000_000L,3_000_000L,17_000_000L);p.presented();
        String stats=p.takeStats();
        require(stats.contains("lsfg_phases=1")&&stats.contains("lsfg_fence_max_us=3000")&&stats.contains("lsfg_vk_wall_max_us=17000"),"separate timing");
        require(p.takeStats().contains("lsfg_phases=0"),"window counters reset");
        System.out.println("LSFG fractional target, phase masks, rate hysteresis, stale frames and load guard passed");
    }
}
