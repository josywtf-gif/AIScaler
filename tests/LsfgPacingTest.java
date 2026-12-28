package com.josywtf.aiscaler;
public final class LsfgPacingTest {
    private static void require(boolean b,String msg){if(!b)throw new AssertionError(msg);}
    public static void main(String[] args){
        for(double source:new double[]{24,24.01,25,25.55,27.18,29.99,30,30.01,33.21,36,39,44.99,45,45.55,55,59.9,59.99,60.01,89.9,89.99,119.9,119.99}){
            for(int target:new int[]{45,60,73,90,120}){
                if(source>=target||target>source*(LsfgPacing.MAX_PHASES+1))continue;
                LsfgPacing pacing=new LsfgPacing();int generated=0,n=12000;
                for(int i=0;i<n;i++){int mask=pacing.mask(1_000_000_000./source,target);require(mask==0||mask==2||mask==5||mask==7||mask==15,"phase masks");generated+=Integer.bitCount(mask);}
                double actual=source*(1.+generated/(double)n);
                require(Math.abs(actual-target)<.02,"fractional target: "+source+" -> "+target+" actual "+actual);
            }
        }
        // Impossible multipliers saturate safely rather than turning generation off.
        LsfgPacing limited=new LsfgPacing();
        require(limited.mask(1_000_000_000./20,120)==15,"bounded native capacity");
        require(limited.takeStats().contains("lsfg_capacity_limited=1"),"capacity limit is diagnostic, not hidden");
        // Captured 30 Hz with isolated coalesced callbacks: no extra third/quarter
        // phases from the renderer's temporarily inflated moving average.
        LsfgPacing measured=new LsfgPacing();
        long stamp=1_000_000_000L;measured.observeSource(stamp);
        for(int i=0;i<14;i++){stamp+=i%7==0?50_000_000L:i%7==1?16_666_667L:33_333_333L;measured.observeSource(stamp);}
        for(int i=0;i<70;i++){
            stamp+=i%7==0?50_000_000L:i%7==1?16_666_667L:33_333_333L;
            measured.observeSource(stamp);
            require(measured.mask(measured.sourcePeriod(38_000_000.),60)==2,"isolated callback jitter must preserve midpoint");
        }
        for(int i=0;i<14;i++){stamp+=40_000_000L;measured.observeSource(stamp);}
        int measuredPhases=0;for(int i=0;i<100;i++)measuredPhases+=Integer.bitCount(measured.mask(measured.sourcePeriod(33_333_333.),60));
        require(measuredPhases==140,"measured cadence adapts to 25 FPS");
        stamp+=350_000_000L;measured.observeSource(stamp);
        require(measured.sourcePeriod(33_333_333.)==33_333_333.,"long gap clears cadence history");
        // Quantized capture timestamps, including decimal rates and all UI targets.
        for(double source:new double[]{24,25,25.55,27.18,29.99,30,30.01,33.21,36,39,45,45.55,55,59.9,59.99,60.01,89.9,89.99,119.9,119.99}){
            for(int target:new int[]{45,60,90,120}){
                if(source>=target||target>source*(LsfgPacing.MAX_PHASES+1))continue;
                LsfgPacing quantized=new LsfgPacing();
                long start=1_000_000_000L;quantized.observeSource(start);
                int generated=0,n=12000;
                for(int i=1;i<=n+14;i++){
                    quantized.observeSource(start+(long)Math.floor(i*120./source)*FrameTiming.period(120));
                    if(i>14)generated+=Integer.bitCount(quantized.mask(quantized.sourcePeriod(33_333_333.),target));
                }
                require(Math.abs(source*(1.+generated/(double)n)-target)<.04,"quantized source cadence "+source+" -> "+target);
            }
        }
        require(!LsfgPacing.sceneApproved(-1)&&!LsfgPacing.sceneApproved(1)&&LsfgPacing.sceneApproved(0),"speculative output requires completed clear scene query");
        LsfgPacing p=new LsfgPacing();
        for(int i=0;i<8;i++)p.rateBypass(1_000_000_000./60,60,true);
        require(p.rateBypass(1_000_000_000./60,60,false),"stable native-rate bypass");
        for(int i=0;i<2;i++)require(p.rateBypass(1_000_000_000./45,60,true),"exit hysteresis");
        require(!p.rateBypass(1_000_000_000./45,60,true),"leave native-rate bypass");
        require(!p.rateBypass(1_000_000_000./60,90,false),"target change clears bypass");
        LsfgPacing rate45=new LsfgPacing();
        for(int i=0;i<8;i++)rate45.rateBypass(1_000_000_000./45,45,true);
        require(rate45.rateBypass(1_000_000_000./45,45,false),"45 native bypass");
        for(int i=0;i<3;i++)rate45.rateBypass(1_000_000_000./33.21,45,true);
        require(!rate45.rateBypass(1_000_000_000./33.21,45,false),"fractional source below 45 resumes generation");
        LsfgPacing near=new LsfgPacing();
        for(int i=0;i<8;i++)near.rateBypass(1_000_000_000./60,60,true);
        for(int i=0;i<2;i++)require(near.rateBypass(1_000_000_000./55,60,true),"near-rate exit hysteresis");
        require(!near.rateBypass(1_000_000_000./55,60,true),"55 FPS is not the 60 FPS target");
        LsfgPacing decimalNear=new LsfgPacing();
        for(int i=0;i<8;i++)decimalNear.rateBypass(1_000_000_000./60,60,true);
        for(int i=0;i<3;i++)decimalNear.rateBypass(1_000_000_000./59.9,60,true);
        require(decimalNear.rateBypass(1_000_000_000./59.9,60,false),"physical 59.9 Hz does not churn native history");
        LsfgPacing fractionalNative=new LsfgPacing();
        for(int i=0;i<8;i++)fractionalNative.rateBypass(1_000_000_000./59.94,60,true);
        require(fractionalNative.rateBypass(1_000_000_000./59.94,60,false),"59.94 Hz enters native-rate bypass");
        for(int i=0;i<3;i++)fractionalNative.rateBypass(1_000_000_000./58,60,true);
        require(!fractionalNative.rateBypass(1_000_000_000./58,60,false),"real deficit restores generation");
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
        LsfgPacing stable=new LsfgPacing();int stablePhases=0;
        for(int i=0;i<200;i++)stablePhases+=Integer.bitCount(stable.mask(i%2==0?33_100_000.:33_570_000.,60));
        require(Math.abs(stablePhases-200)<=1,"fractional credit preserves average of jittering 30 FPS");
        LsfgPacing recurring=new LsfgPacing();recurring.accuracy(100);for(int i=0;i<4;i++){recurring.feedback(35_000_000L,60,2,33_333_333.,now,true);if(i<3)recurring.feedback(10_000_000L,60,2,33_333_333.,now,false);}require(recurring.accuracy(100)==100&&!recurring.blocked(now),"recurring misses must not reset scale or suspend");
        require(!LsfgPacing.canPresent(11,10,now,now+100_000_000L,33_333_333.,60,60),"stale phase");
        require(!LsfgPacing.canPresent(11,10,now,now,33_333_333.,60,90),"target changed");
        long a=1_000_000_000L,b=a+36_000_000L;
        require(LsfgPacing.phaseStamp(a,b,2,1)==a+18_000_000L,"midpoint timestamp");
        require(LsfgPacing.phaseStamp(a,b,5,0)==a+12_000_000L&&LsfgPacing.phaseStamp(a,b,5,2)==a+24_000_000L,"thirds timestamps");
        require(LsfgPacing.phaseStamp(a,b,7,0)<LsfgPacing.phaseStamp(a,b,7,1)&&LsfgPacing.phaseStamp(a,b,7,1)<LsfgPacing.phaseStamp(a,b,7,2),"quarter phase ordering");
        for(int pass=0;pass<4;pass++)
            require(LsfgPacing.phaseStamp(a,b,15,pass)==a+(b-a)*(pass+1)/5,"native fifths timestamp "+pass);
        long highTick=FrameTiming.period(120);
        require(LsfgPacing.nextPhase(15,15,false,true,highTick,120,5*highTick,false)==LsfgPacing.WAIT,"first fifth waits for source-pair budget");
        require(LsfgPacing.nextPhase(15,15,false,true,5*highTick,120,5*highTick,true)==LsfgPacing.SKIP,"genuinely late batch retains later phases");
        require(LsfgPacing.nextPhase(15,14,true,true,2*highTick,120,5*highTick,false)==1,"second fifth is presented next");
        require(LsfgPacing.nextPhase(15,8,true,true,4*highTick,120,5*highTick,false)==3,"fourth native phase is available");
        long tick=FrameTiming.period(60);
        require(LsfgPacing.nextPhase(2,2,false,true,0,60,2*tick,false)==LsfgPacing.WAIT,"new pair may run asynchronously");
        require(LsfgPacing.nextPhase(2,2,false,true,tick,60,2*tick,false)==LsfgPacing.WAIT,"one late refresh must not discard the midpoint");
        require(LsfgPacing.nextPhase(2,2,false,true,2*tick,60,2*tick,true)==LsfgPacing.ORIGINAL,"bounded fallback after pair budget");
        require(LsfgPacing.nextPhase(2,2,true,true,tick,60,2*tick,false)==1,"ready midpoint");
        require(LsfgPacing.nextPhase(2,2,true,false,tick,60,2*tick,false)==LsfgPacing.ORIGINAL,"no phase after original B or history mismatch");
        require(LsfgPacing.nextPhase(5,5,false,true,tick,90,3*tick,false)==LsfgPacing.WAIT,"90 Hz waits for pair");
        require(LsfgPacing.nextPhase(5,5,false,true,3*tick,90,3*tick,true)==LsfgPacing.SKIP,"overdue first third retains second");
        require(LsfgPacing.nextPhase(5,4,true,true,2*tick,90,3*tick,false)==2,"surviving third uses native phase 2");
        require(LsfgPacing.nextPhase(7,7,false,true,tick,120,4*tick,false)==LsfgPacing.WAIT,"120 Hz waits for first quarter");
        require(LsfgPacing.nextPhase(7,6,false,true,2*tick,120,4*tick,false)==LsfgPacing.WAIT,"no premature second quarter drop");
        require(LsfgPacing.nextPhase(7,6,false,true,4*tick,120,4*tick,true)==LsfgPacing.SKIP,"overdue second quarter retains third");
        require(LsfgPacing.nextPhase(7,4,true,true,3*tick,120,4*tick,false)==2,"surviving last quarter");
        require(LsfgPacing.nextPhase(7,4,false,true,4*tick,120,4*tick,true)==LsfgPacing.ORIGINAL,"bounded final phase fallback");
        require(LsfgPacing.nextPhase(5,5,true,true,tick,60,2.4*tick,false)==0,"first third");
        require(LsfgPacing.nextPhase(5,4,true,true,2*tick,60,2.4*tick,false)==2,"second third");
        require(LsfgPacing.nextPhase(7,7,true,true,tick,120,4*tick,false)==0,"first quarter");
        require(LsfgPacing.nextPhase(7,6,true,true,2*tick,120,4*tick,false)==1,"second quarter");
        require(LsfgPacing.nextPhase(7,4,true,true,3*tick,120,4*tick,false)==2,"third quarter");
        require(LsfgPacing.nextPhase(2,2,true,true,8*tick,60,2*tick,true)==LsfgPacing.ORIGINAL,"stale phase is dropped after a real stall");
        require(LsfgPacing.nextPhase(0,0,false,true,0,60,2*tick,false)==LsfgPacing.ORIGINAL,"history-only work never delays original");
        // Reproduce the 20-27 ms Vulkan bursts in the 0.9.114 log, on a
        // 30 FPS source. A batch that finishes before the next source period
        // must survive an early output tick, for every requested target.
        for(int target:new int[]{60,90,120}){
            int mask=target==60?2:target==90?5:7;
            long step=FrameTiming.period(target);double sourcePeriod=1_000_000_000./30;
            for(long cost:new long[]{19_600_000L,23_800_000L,27_400_000L}){
                long elapsed=0;int remaining=mask;
                while(elapsed<cost){
                    require(LsfgPacing.nextPhase(mask,remaining,false,true,elapsed,target,sourcePeriod,false)==LsfgPacing.WAIT,"early tick must retain phase "+target+" / "+cost);
                    elapsed+=step;
                }
                while(remaining!=0){
                    int phase=LsfgPacing.nextPhase(mask,remaining,true,true,elapsed,target,sourcePeriod,true);
                    require(phase==Integer.numberOfTrailingZeros(remaining),"late batch retains ordered phase "+target);
                    remaining&=~(1<<phase);elapsed+=step;
                }
            }
        }
        // The three pending originals survive short worker bursts without
        // replacing an earlier original. Only genuine overflow drops the oldest.
        LsfgPacing.OriginalQueue<Integer> fifo=new LsfgPacing.OriginalQueue<>();
        for(int i=1;i<=3;i++)fifo.recycle(i);
        fifo.offer(fifo.acquire());fifo.offer(fifo.acquire());
        require(fifo.size()==2&&!fifo.full(),"two pending originals fit");
        require(fifo.take(4)==1,"oldest original first");
        fifo.offer(fifo.acquire());fifo.offer(fifo.acquire());
        require(fifo.full()&&fifo.size()==3,"bounded FIFO fills");
        require(fifo.acquire()==2,"only full FIFO recycles oldest pending slot");
        fifo.offer(2);
        require(fifo.take(1)==3&&fifo.take(3)==4&&fifo.take(4)==2,"FIFO order after overflow");
        fifo.clear();require(fifo.empty()&&!fifo.full(),"suspend drains queue");
        for(int target:new int[]{60,90,120}){
            long lead=LsfgPacing.initialLead(target,1_000_000_000./30);
            require(lead>=33_333_333L+FrameTiming.period(target)&&lead<=70_000_000L,"bounded low-latency look-ahead retains a display tick");
            require(lead<33_333_333L+2*FrameTiming.period(target),"reduce previous startup lead");
            int m=target==60?2:target==90?5:7;
            require(LsfgPacing.nextPhase(m,m,true,true,lead,target,1_000_000_000./30,true)==Integer.numberOfTrailingZeros(m),"primed phase not stale");
        }
        // Once primed, a regular 30 Hz pair receives a full source interval
        // between successive synthetic reads, covering the observed 33.2 ms burst.
        long interval=2*FrameTiming.period(60);
        for(long cost:new long[]{10_000_000L,24_700_000L,33_216_000L})
            require(cost<interval&&LsfgPacing.nextPhase(2,2,true,true,interval,60,interval,true)==1,"primed 30 -> 60 phase ready");
        require(LsfgPacing.gapWarmPairs()==2&&LsfgPacing.cutWarmPairs()==1,"bounded warm history recovery");
        long recoveryDeadline=now+58_000_000L;
        require(LsfgPacing.primeWait(true,now+33_000_000L,recoveryDeadline,false,true),"never prime out of an unfinished pair");
        require(LsfgPacing.primeWait(true,now+33_000_000L,recoveryDeadline,true,false),"retain lookahead when no next original");
        require(!LsfgPacing.primeWait(true,now+33_000_000L,recoveryDeadline,true,true),"ready pair with queued original can recover without redundant repeats");
        require(!LsfgPacing.primeWait(true,recoveryDeadline,recoveryDeadline,false,false),"prime retains bounded deadline");
        require(!LsfgPacing.primeWait(false,now,recoveryDeadline,false,false),"steady state unchanged");
        for(int target:new int[]{60,90,120}){
            long lead=LsfgPacing.initialLead(target,40_000_000.);
            require(lead>=40_000_000L+FrameTiming.period(target)&&lead<=70_000_000L,"25 FPS recovery reserve");
        }
        float[] identity={1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
        require(LsfgPacing.exactSourceCopy(true,identity),"renderer-owned identity RGBA can blit");
        require(!LsfgPacing.exactSourceCopy(false,identity),"compatibility capture uses shader");
        identity[5]=-1;require(!LsfgPacing.exactSourceCopy(true,identity),"flipped source uses shader");
        identity[5]=1;identity[12]=.01f;require(!LsfgPacing.exactSourceCopy(true,identity),"cropped source uses shader");
        identity[12]=0;identity[0]=Float.NaN;require(!LsfgPacing.exactSourceCopy(true,identity),"invalid transform uses shader");
        require(!LsfgPacing.exactSourceCopy(true,new float[0]),"invalid matrix uses shader");
        p.sourceCopy(true);p.sourceCopy(false);
        require(p.takeStats().contains("lsfg_source_blits=1 lsfg_source_shader_copies=1"),"separate source copy counters");
        require(p.takeStats().contains("lsfg_source_blits=0 lsfg_source_shader_copies=0"),"source counters reset");
        p.submitted(2);p.completed(20_000_000L,3_000_000L,17_000_000L);p.presented();
        String stats=p.takeStats();
        require(stats.contains("lsfg_phases=1")&&stats.contains("lsfg_fence_max_us=3000")&&stats.contains("lsfg_vk_wall_max_us=17000"),"separate timing");
        require(p.takeStats().contains("lsfg_phases=0"),"window counters reset");
        // A disabled log may reset counters without formatting or changing pacing credit.
        LsfgPacing noLog=new LsfgPacing(),withLog=new LsfgPacing();
        for(int i=0;i<120;i++){
            int m=noLog.mask(1_000_000_000./40,60);
            require(m==withLog.mask(1_000_000_000./40,60),"log reset does not change phase credit");
            noLog.submitted(m);withLog.submitted(m);
            if(i%7==0){noLog.resetStats();withLog.takeStats();require(noLog.takeStats().equals(withLog.takeStats()),"same counter reset without formatting");}
        }
        System.out.println("LSFG fractional target, phase masks, rate hysteresis, stale frames and load guard passed");
    }
}
