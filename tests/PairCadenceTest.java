package com.josywtf.aiscaler;
public final class PairCadenceTest {
    static void require(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    static final long SLOT=16_666_667L,MS=1_000_000L;
    static void phase(OriginalCadence.Choice c,float expected,String msg){require(Math.abs(c.phase-expected)<.001f,msg+" actual="+c.phase);}
    static void runRate(double rate,boolean jitter){
        long[] ring=new long[AIFrameGen.RING];
        OriginalCadence.Choice c=new OriginalCadence.Choice();
        int cur=-1,n=0,src=0,real=0,synth=0,repeat=0;long last=Long.MIN_VALUE;
        for(int k=0;k<600;k++){
            long target=k*SLOT;
            long captureUntil=target+OriginalCadence.liveDelay(1e9/rate,SLOT);
            while(true){
                long stamp=Math.round(src*1e9/rate)+(jitter&&src>0?(src%3-1)*300_000L:0);
                if(stamp>captureUntil)break;
                cur=(cur+1)%ring.length;ring[cur]=stamp;n=Math.min(n+1,ring.length);src++;
            }
            OriginalCadence.selectUniform(ring,ring,cur,n,target,SLOT,last,OriginalCadence.pairLimit(1e9/rate,SLOT,false),false,OriginalCadence.originalsOnly(1e9/rate,SLOT,12,false),c);
            if(c.time<=last){repeat++;continue;}
            if(c.phase>0){
                synth++;long a=ring[c.a],b=ring[c.b];
                require(a<target&&target<b,"bracket "+rate);
                require(c.phase>=AIFrameGen.MIN_PHASE&&c.phase<=AIFrameGen.MAX_PHASE,"unsafe phase "+rate);
                require(Math.abs(a+(b-a)*(double)c.phase-target)<100,"exact runtime phase "+rate);
            }else{real++;require(Math.abs(c.time-target)<=SLOT*3/5,"original near grid "+rate);}
            last=c.time;
        }
        require(repeat==0,"no repeats at "+rate);
        if(rate==30)require(real==300&&synth==300,"30->60 exact alternation");
        if(rate==45)require(real==150&&synth==450,"uniform 45 to 60");
        if(rate==25){
            // With jitter 34 more targets fall within 8% of a real frame.
            int expected=jitter?84:50;
            require(real==expected&&synth==600-expected,"uniform 25 to 60");
        }
        if(rate<60)require(synth>0&&real+synth==600,"adaptive 60 FPS "+rate);
        if(rate==60)require(real==600&&synth==0,"native 60");
        if(rate==Math.rint(rate)&&!jitter)System.out.println(rate+" reference sampler on 60 Hz real="+real+" synth="+synth+" repeats="+repeat+" jitter="+jitter);
    }
    static void variableInput(boolean quantized,boolean ramp){
        long[] raw=new long[AIFrameGen.RING],logical=raw.clone(),window=new long[AIFrameGen.RATE_WINDOW+1];
        OriginalCadence.SourceTimeline timeline=new OriginalCadence.SourceTimeline();
        OriginalCadence.Choice choice=new OriginalCadence.Choice();
        int cur=-1,frames=0,src=0,intervals=0,holds=0,generated=0;
        long last=Long.MIN_VALUE,delay=OriginalCadence.liveDelay(2.*SLOT,SLOT);
        double period=2.*SLOT,clock=0;
        int[] rates={30,25,35,40,45,50,55,60,45,25,30};
        for(int k=0;k<rates.length*120;k++){
            long tick=k*SLOT;
            for(;;){
                long pts=quantized?Math.round(clock/SLOT)*SLOT:Math.round(clock);
                if(pts>tick)break;
                intervals=Math.min(src,window.length-1);
                if(intervals>0)period=(pts-window[(src-intervals)%window.length])/(double)intervals;
                window[src++%window.length]=pts;
                if(intervals>=12)delay=OriginalCadence.slewDelay(delay,OriginalCadence.liveDelay(period,SLOT),SLOT);
                cur=(cur+1)%raw.length;frames=Math.min(frames+1,raw.length);
                raw[cur]=pts;logical[cur]=timeline.accept(pts,period,SLOT,intervals>=8);
                double rate=ramp?45.-20.*Math.abs(clock/11e9-1.):rates[Math.min(rates.length-1,(int)(clock/2e9))];
                clock+=1e9/rate;
            }
            if(k<30)continue;
            long target=tick-delay;
            boolean bypass=OriginalCadence.originalsOnly(period,SLOT,intervals,false);
            OriginalCadence.selectPlayout(raw,cur,frames,target,SLOT,last,OriginalCadence.pairLimit(period,SLOT,false),false,bypass,choice);
            if(choice.time<=last){holds++;continue;}
            if(choice.phase>0){
                generated++;
                require(!bypass&&choice.phase<1&&raw[choice.a]<choice.time&&choice.time<raw[choice.b],"bracketed transition");
            }
            last=choice.time;
        }
        require(holds==0&&generated>0,"variable rate must keep advancing, quantized="+quantized+" ramp="+ramp+" holds="+holds);
        System.out.println("transition holds="+holds+" generated="+generated+" quantized="+quantized+" ramp="+ramp);
    }
    static void runLongClock(long sourceStep){
        long[] ring=new long[AIFrameGen.RING];OriginalCadence.Choice c=new OriginalCadence.Choice();
        long delay=OriginalCadence.liveDelay(sourceStep,SLOT),last=Long.MIN_VALUE,src=0;
        int cur=-1,n=0,holds=0,synth=0;
        for(int k=0;k<36_000;k++){
            long target=k*SLOT;
            while(src*sourceStep<=target+delay){cur=(cur+1)%ring.length;ring[cur]=src++*sourceStep;n=Math.min(n+1,ring.length);}
            target=OriginalCadence.uniformTarget(target,ring[(cur-n+1+ring.length)%ring.length],ring[cur],delay,SLOT);
            OriginalCadence.selectUniform(ring,ring,cur,n,target,SLOT,last,OriginalCadence.pairLimit(sourceStep,SLOT,false),false,false,c);
            require(c.reason!=OriginalCadence.RING_OVERRUN,"no long-run ring overrun");
            // LiteInterpolator holds the last displayed texture on an underrun.
            if(c.time<=last){
                require(c.reason==OriginalCadence.UNDERRUN&&c.phase==0f,"no repeated synthesis or backwards selection");
                holds++;continue;
            }
            if(c.phase>0)synth++;
            last=c.time;
        }
        require(holds==0&&synth>17500,"long-run cadence must fill 60 slots per second");
        System.out.println("10min source period="+sourceStep+" synth="+synth+" holds="+holds);
    }
    static void clockRegression(){
        OriginalCadence.Clock clock=new OriginalCadence.Clock();clock.reset(5*MS);
        for(int i=0;i<18_000;i++){
            long pts=i*33_250_000L,offset=5*MS+i*2_000L,jitter=i%5==0?20*MS:0;
            clock.observe(pts+offset+jitter,pts,SLOT);
            require(Math.abs(clock.correction)<=SLOT/32,"PLL bounded");
            if(i>100)require(Math.abs(clock.anchor-offset)<2*MS,"PLL tracks offset despite jitter");
        }
        OriginalCadence.CadenceLock lock=new OriginalCadence.CadenceLock();
        for(int i=0;i<6;i++)lock.update(33_333_333.,SLOT,24);
        require(lock.update(33_333_333.,SLOT,24),"steady 30 locks");
        for(int i=0;i<7;i++)require(lock.update(40*MS,SLOT,24),"transient gap does not unlock");
        require(!lock.update(40*MS,SLOT,24),"sustained change unlocks");
        require(OriginalCadence.liveDelay(50*MS,SLOT)<=42*MS,"stall cannot inflate delay");
        require(OriginalCadence.liveDelay(50*MS,SLOT,true)==OriginalCadence.liveDelay(50*MS,SLOT),"stalled source must not gain lookahead");
        require(OriginalCadence.liveDelay(SLOT,SLOT,true)==OriginalCadence.liveDelay(SLOT,SLOT),"native rate unchanged");
        require(AIFrameGen.RATE_WINDOW==12,"cadence uses twelve recent intervals");
        for(long slot:new long[]{SLOT,1_000_000_000L/60}){
            long base=OriginalCadence.liveDelay(2.*slot,slot);
            require(OriginalCadence.liveDelay(2.*slot,slot,true)==base&&base==48*MS,"same queue target for every phase");
            require(OriginalCadence.liveDelay(2.*slot,slot,false)==base,"unlocked delay unchanged");
            require(OriginalCadence.liveDelay(22_222_222.,slot,true)==OriginalCadence.liveDelay(22_222_222.,slot),"45 fps unchanged");
        }
        require(OriginalCadence.liveDelay(40*MS,20*MS,true)==OriginalCadence.liveDelay(40*MS,20*MS),"50 Hz unchanged");
        long[] regular={0,2*SLOT},raw={0,2*SLOT};
        OriginalCadence.Choice next=new OriginalCadence.Choice();
        for(long gap:new long[]{SLOT,2*SLOT,3*SLOT,50*MS}){
            raw[1]=gap;
            OriginalCadence.selectUniform(regular,raw,1,2,SLOT,SLOT,0,AIFrameGen.MAX_PAIR,true,false,next);
            phase(next,.5f,"normalized pair "+gap);
        }
        for(long gap:new long[]{-1,0,8*MS,55*MS,67*MS,149*MS,249*MS}){
            raw[1]=gap;
            OriginalCadence.selectUniform(regular,raw,1,2,SLOT,SLOT,0,AIFrameGen.MAX_PAIR,true,false,next);
            require(next.a==next.b&&next.reason==OriginalCadence.PAIR_GAP,"unsafe raw gap "+gap);
        }
        raw[1]=3*SLOT;
        OriginalCadence.selectUniform(raw,raw,1,2,SLOT,SLOT,0,AIFrameGen.MAX_PAIR,true,false,next);
        require(next.a==next.b,"reject unnormalized long pair");
        for(boolean locked:new boolean[]{false,true}){
            OriginalCadence.selectUniform(regular,regular,1,2,SLOT,SLOT,0,AIFrameGen.MAX_PAIR,locked,true,next);
            require(next.a==next.b&&next.reason==OriginalCadence.NATIVE_RATE,"warmup or thermal bypass");
        }
        lock.reset();
        for(int n=1;n<6;n++)require(!lock.update(2.*SLOT,SLOT,n),"no premature lock");
        require(lock.update(2.*SLOT,SLOT,6),"stable recovery at six intervals");
        lock.reset();
        for(int n=1;n<=12;n++)require(!lock.update(n%3==0?1.5*SLOT:2.*SLOT,SLOT,n),"unstable recovery");
        require(OriginalCadence.liveDelay(2.*SLOT,SLOT,true)<=AIFrameGen.MAX_DELAY,"lookahead bounded");
        long[] stamps={0,33_250_000L,66_500_000L};
        OriginalCadence.Choice choice=new OriginalCadence.Choice();
        for(long target=34*MS;target<66*MS;target+=MS){
            OriginalCadence.selectUniform(stamps,stamps,2,3,target,SLOT,33_250_000L,AIFrameGen.MAX_PAIR,true,false,choice);
            require(choice.phase==0f||choice.phase==.5f,"single midpoint for regular locked pair");
        }
        System.out.println("Clock regression passed");
    }
    static void uniformRuntime(){
        OriginalCadence.Choice c=new OriginalCadence.Choice();
        long[] regular={0,2*SLOT,4*SLOT,6*SLOT};
        for(int i=0;i<=6;i++){
            OriginalCadence.selectUniform(regular,regular,3,4,i*SLOT,SLOT,Long.MIN_VALUE,AIFrameGen.MAX_PAIR,true,false,c);
            phase(c,i%2==0?0f:.5f,"uniform 30 cadence "+i);
        }
        OriginalCadence.selectUniform(regular,regular,3,4,3*SLOT+7*SLOT/10,SLOT,2*SLOT,AIFrameGen.MAX_PAIR,true,false,c);
        phase(c,.5f,"late grid retains unshown midpoint");
        OriginalCadence.selectUniform(regular,regular,3,4,4*SLOT+7*SLOT/10,SLOT,3*SLOT,AIFrameGen.MAX_PAIR,true,false,c);
        require(c.time==4*SLOT&&c.phase==0f,"late grid preserves next original");
        require(OriginalCadence.pairLimit(2.*SLOT,SLOT,true)==AIFrameGen.MAX_PAIR,"locked jitter bounded by raw gap safety limit");
        OriginalCadence.SourceTimeline clock=new OriginalCadence.SourceTimeline();
        long[] stamps=new long[4];
        for(int i=0;i<4;i++)stamps[i]=clock.accept(Math.round(i*4./3.)*SLOT,4.*SLOT/3.,SLOT,true);
        require(Math.abs(stamps[1]-4*SLOT/3)<SLOT/80,"45 capture quantization normalized");
        for(int i=1;i<4;i++){
            OriginalCadence.selectUniform(stamps,stamps,3,4,i*SLOT,SLOT,Long.MIN_VALUE,AIFrameGen.MAX_PAIR,false,false,c);
            require(Math.abs(c.phase-(1f-i*.25f))<.03f,"45 uniform phase "+i);
        }
        require(OriginalCadence.uniformTarget(50*MS,0,100*MS,41*MS,SLOT)==50*MS,"do not chase producer jitter");
        require(clock.accept(200*MS,4.*SLOT/3.,SLOT,true)==200*MS,"real capture stall not concealed");
        long[] gap={0,80*MS,113*MS};
        OriginalCadence.selectUniform(gap,gap,2,3,40*MS,SLOT,Long.MIN_VALUE,AIFrameGen.MAX_PAIR,true,false,c);
        require(c.reason==OriginalCadence.PAIR_GAP&&c.a==c.b,"no interpolation across real stall");
        long[] nativeStamps={0,SLOT,2*SLOT,3*SLOT};
        OriginalCadence.selectUniform(nativeStamps,nativeStamps,3,4,3*SLOT+SLOT/3,SLOT,2*SLOT,AIFrameGen.MAX_PAIR,true,true,c);
        require(c.a==3&&c.b==3&&c.reason==OriginalCadence.NATIVE_RATE,"native fresh latest bypasses stale 30 lock");
        OriginalCadence.SourceTimeline transition=new OriginalCadence.SourceTimeline();
        transition.accept(0,2.*SLOT,SLOT,true);transition.accept(SLOT,2.*SLOT,SLOT,true);
        long oldOffset=transition.adjustment;transition.accept(2*SLOT,SLOT,SLOT,true);
        require(Math.abs(transition.adjustment-oldOffset)<=SLOT/8+1,"rate transition normalization slews");
        System.out.println("Uniform runtime cadence passed");
    }
    static void lockedRuntimeDrift(){
        long[] ring=new long[AIFrameGen.RING];OriginalCadence.Choice c=new OriginalCadence.Choice();
        long last=Long.MIN_VALUE;int cur=-1,n=0,src=0,original=0,synth=0;
        for(int k=0;k<600;k++){
            long target=k*SLOT+5*MS;
            while(src*2*SLOT<=target+41*MS){cur=(cur+1)%ring.length;ring[cur]=src++*2*SLOT;n=Math.min(n+1,ring.length);}
            OriginalCadence.selectUniform(ring,ring,cur,n,target,SLOT,last,AIFrameGen.MAX_PAIR,true,false,c);
            require(c.time>last,"locked drift no repeat "+k);
            require(c.phase==0f||c.phase==.5f,"locked drift no fractional phase");
            if(c.phase==0f)original++;else synth++;last=c.time;
        }
        require(original==300&&synth==300,"locked drift 30+30");
    }
    // Reproduce a 30fps source with a 5ms offset from the independent 60Hz grid.
    // Continuous lattice correction must recover originals without a fixed 2:1 mode.
    static void adaptiveSourceGrid(){
        for(long period:new long[]{2*SLOT,33_250_000L}){
            OriginalCadence.GridPhase grid=new OriginalCadence.GridPhase();
            OriginalCadence.Choice choice=new OriginalCadence.Choice();
            long[] ring=new long[5];long offset=0,previous=0,last=Long.MIN_VALUE,source=0;
            int current=-1,frames=0,originals=0,generated=0;
            for(int k=0;k<150;k++){
                long base=k*SLOT;
                while(source*period+5*MS<=base+41*MS){
                    long stamp=source++*period+5*MS;current=(current+1)%ring.length;ring[current]=stamp;
                    frames=Math.min(ring.length,frames+1);grid.observe(stamp,SLOT);
                }
                offset=grid.offset(base,offset,SLOT);
                long target=k==0?base+offset:OriginalCadence.boundedAdvance(previous,base+offset,SLOT);
                previous=target;
                OriginalCadence.selectUniform(ring,ring,current,frames,target,SLOT,last,AIFrameGen.MAX_PAIR,false,false,choice);
                if(k>=50){
                    require(choice.time>last,"aligned adaptive grid must not repeat a slot");
                    if(choice.phase==0f)originals++;else generated++;
                }
                last=Math.max(last,choice.time);
            }
            require(originals>=40&&generated>=40,"adaptive alignment retains real and generated frames: "+originals+"/"+generated);
        }
    }
    static void adaptiveOriginalPreference(){
        for(long offset:new long[]{-7*MS,-5*MS,5*MS,7*MS}){
            long[] ring=new long[AIFrameGen.RING],raw=ring.clone();
            OriginalCadence.Choice choice=new OriginalCadence.Choice();
            long last=Long.MIN_VALUE,source=0;
            int current=-1,frames=0,originals=0,generated=0;
            for(int k=0;k<240;k++){
                long target=k*SLOT+offset;
                while(source*2*SLOT<=target+41*MS){
                    current=(current+1)%ring.length;ring[current]=source*2*SLOT;
                    raw[current]=ring[current]+(source%2==0?0:15*MS);
                    source++;frames=Math.min(frames+1,ring.length);
                }
                OriginalCadence.selectUniform(ring,raw,current,frames,target,SLOT,last,AIFrameGen.MAX_PAIR,false,false,choice);
                if(k>=40){
                    require(choice.time>last,"phase offset must not repeat output");
                    if(choice.phase==0f)originals++;else{
                        generated++;
                        require(Math.abs(ring[choice.a]+(ring[choice.b]-ring[choice.a])*(double)choice.phase-target)<100,"adaptive phase retained");
                    }
                }
                last=Math.max(last,choice.time);
            }
            require(originals==100&&generated==100,"phase drift 30+30: "+originals+"/"+generated+" offset="+offset);
        }
    }
    static void adaptiveNearThirty(){
        long slot=1_000_000_000L/60,base=OriginalCadence.liveDelay(2.*slot,slot);
        OriginalCadence.Choice choice=new OriginalCadence.Choice();
        for(double ratio:new double[]{1.993,1.995,2.,2.001,1.994,2.002}){
            double period=ratio*slot;
            require(Math.abs(OriginalCadence.liveDelay(period,slot)-base)<40_000,"delay jump near 30");
            long[] pair={0,Math.round(period)};
            for(float t:new float[]{.055f,.24f,.49f,.51f,.76f,.945f}){
                long target=Math.round(pair[1]*(double)t);
                OriginalCadence.selectUniform(pair,pair,1,2,target,slot,-slot,OriginalCadence.pairLimit(period,slot,false),false,false,choice);
                if(t<.08f||t>.92f)require(choice.a==choice.b&&choice.time==pair[t<.5f?0:1],"fresh endpoint");
                else phase(choice,t,"adaptive phase even at 30");
            }
        }
        runRate(29.97,true);runRate(30.07,true);
    }
    static void adaptivePlayout(){
        for(double rate:new double[]{25,27.5,29.97,30,35,40,44.9,45}){
            long[] ring=new long[AIFrameGen.RING];
            OriginalCadence.Choice c=new OriginalCadence.Choice();
            int src=0,n=0,current=-1,originals=0,multiple=0;
            long last=Long.MIN_VALUE,priorA=-1;
            for(int i=0;i<36000;i++){
                long target=Math.round(i*1e9/60),until=target+OriginalCadence.liveDelay(1e9/rate,SLOT);
                while(Math.round(src*1e9/rate)<=until){
                    current=(current+1)%ring.length;ring[current]=Math.round(src++*1e9/rate);
                    n=Math.min(n+1,ring.length);
                }
                OriginalCadence.selectPlayout(ring,current,n,target,SLOT,last,AIFrameGen.MAX_PAIR,false,false,c);
                require(c.time>last&&c.reason==0,"monotone raw PTS "+rate);
                if(c.a==c.b){
                    long error=Math.abs(target-c.time);
                    require(error<=(Math.abs(rate-30)<.1?SLOT/2:3_300_000L),"bounded original phase error "+rate+" "+error);
                    originals++;
                }else{
                    if(ring[c.a]==priorA)multiple++;
                    priorA=ring[c.a];
                    require(Math.abs(ring[c.a]+c.phase*(double)(ring[c.b]-ring[c.a])-target)<10,"exact producer phase");
                }
                last=c.time;
            }
            require(originals>0&&originals<36000,"original and synthesized slots "+rate);
            if(rate==30)require(originals==18000,"stable 30 retains original/midpoint alternation");
            if(rate==45)require(originals==9000,"45 fps samples the exact 60 Hz grid");
            if(rate==25)require(originals==3000,"25 fps samples the exact 60 Hz grid");
            if(rate==25)require(multiple>0,"two phases of the same pair");
            System.out.println("Playout "+rate+" originals="+originals+" synthesized="+(36000-originals));
        }
    }
    static void stalledSource(){
        long[] gaps=new long[12];
        java.util.Arrays.fill(gaps,40*MS);
        gaps[3]=80*MS;
        double rate=OriginalCadence.sourcePeriod(gaps,12,520*MS);
        require(rate==40*MS&&!OriginalCadence.originalsOnly(rate,SLOT,12,false),"one miss must not disable 25 FPS");
        gaps[5]=80*MS;
        require(OriginalCadence.originalsOnly(OriginalCadence.sourcePeriod(gaps,12,560*MS),SLOT,12,false),"sustained slowdown");
        require(!OriginalCadence.canIdle(true,40,80,false),"unplayed pair");
        require(!OriginalCadence.canIdle(false,80,80,false),"fresh output");
        require(!OriginalCadence.canIdle(true,80,80,true),"upload must wake playout");
        require(OriginalCadence.canIdle(true,80,80,false),"exhausted ring");
    }
    public static void main(String[] args){
        require(AIFrameGen.historyRatio(0,40*MS,40*MS,70*MS)==.75f,"history time scaling");
        require(AIFrameGen.historyRatio(0,40*MS,41*MS,70*MS)==0,"unrelated pair");
        require(AIFrameGen.historyRatio(0,40*MS,40*MS,110*MS)==0,"capture discontinuity");
        require(AIFrameGen.historyRatio(Long.MIN_VALUE,Long.MIN_VALUE,0,40*MS)==0,"reset history");
        float detail=1;
        for(int i=0;i<1000;i++){
            float next=AIFrameGen.detailBudget(detail,i%120<30,1080);
            require(next==AIFrameGen.PAIR_DETAIL,"fixed pair search regardless of GPU load");
            detail=next;
        }
        require(OriginalCadence.needsPulse(SLOT,4*SLOT,true),"initial capture refill");
        require(!OriginalCadence.needsPulse(SLOT/2,SLOT,true),"no duplicate swap at 120 Hz");
        require(OriginalCadence.needsPulse(SLOT,SLOT,false),"display pulse");
        require(OriginalCadence.needsPulse(SLOT,Long.MAX_VALUE,true),"idle wake");
        long[] fractional45={0,22_222_222L,44_444_444L,66_666_667L};
        OriginalCadence.Choice displaySample=new OriginalCadence.Choice();
        OriginalCadence.selectPlayout(fractional45,3,4,SLOT,SLOT,0,AIFrameGen.MAX_PAIR,false,false,displaySample);
        phase(displaySample,.75f,"runtime 45 fps cannot snap a 5.56 ms early original");
        require(displaySample.time==SLOT,"runtime phase equals display instant");
        adaptivePlayout();stalledSource();
        adaptiveSourceGrid();
        adaptiveOriginalPreference();
        adaptiveNearThirty();
        uniformRuntime();
        variableInput(false,false);variableInput(true,false);
        variableInput(false,true);variableInput(true,true);
        OriginalCadence.NativeBypass bypass=new OriginalCadence.NativeBypass();
        for(int i=0;i<3;i++)bypass.observe(1e9/54.,12,60);
        require(bypass.active(),"54 fps enters native bypass");
        bypass.observe(1e9/47.,12,60);bypass.observe(1e9/52.,12,60);
        require(bypass.active(),"isolated jitter does not restart motion");
        for(int i=0;i<3;i++)bypass.observe(1e9/49.,12,60);
        require(!bypass.active(),"sustained slowdown restarts motion");
        for(int i=0;i<12;i++)bypass.observe(1e9/45.,12,60);
        require(!bypass.active(),"45 fps still uses frame generation");
        for(int i=0;i<3;i++)bypass.observe(1e9/60.,12,60);
        bypass.observe(1e9/60.,12,90);
        require(!bypass.active(),"bypass scoped to 60 fps target");
        require(OriginalCadence.originalsOnly(40*MS,SLOT,12,true),"thermal bypass at 25");
        require(OriginalCadence.originalsOnly(22*MS,SLOT,2,false),"startup bypass at 45");
        require(!OriginalCadence.originalsOnly(40*MS,SLOT,12,false),"25 fps is supported");
        require(OriginalCadence.liveDelay(40*MS,SLOT)==48*MS,"25 fps bounded lookahead");
        for(double rate:new double[]{25,27.5,29.97,30,35,40,44.9,45})
            require(OriginalCadence.liveDelay(1e9/rate,SLOT)==48*MS,"fixed low latency budget "+rate);
        require(OriginalCadence.doubleRate(1e9/30,1_000_000_000L/60),"integer display clock accepts 30 FPS");
        require(!OriginalCadence.doubleRate(1e9/29.97,SLOT),"29.97 FPS uses fractional phases");
        long[] pair25={0,40*MS};
        OriginalCadence.Choice phase25=new OriginalCadence.Choice();
        for(int k=1;k<=2;k++){
            OriginalCadence.selectUniform(pair25,pair25,1,2,k*SLOT,SLOT,(k-1)*SLOT,AIFrameGen.MAX_PAIR,false,false,phase25);
            require(phase25.a==0&&phase25.b==1&&phase25.time==k*SLOT,"reuse 25 fps pair");
            phase(phase25,k*SLOT/(40f*MS),"distinct 25 fps phase");
        }
        OriginalCadence.selectUniform(pair25,new long[]{0,67*MS},1,2,SLOT,SLOT,0,AIFrameGen.MAX_PAIR,false,false,phase25);
        require(phase25.reason==OriginalCadence.PAIR_GAP&&phase25.a==phase25.b,"fractional raw stall rejected");
        require(OriginalCadence.recoveryTarget(90*MS,100*MS,120*MS,141*MS)==100*MS,"recovery holds first original without rebasing");
        require(OriginalCadence.recoveryTarget(117*MS,100*MS,150*MS,141*MS)==117*MS,"recovery restores normal timeline");
        require(OriginalCadence.recoveryTarget(117*MS,100*MS,130*MS,141*MS)==117*MS,"valid timeline advances during refill");
        require(!OriginalCadence.allowOnDemand(false,SLOT,SLOT),"busy GPU forbids emergency flow");
        require(!OriginalCadence.allowOnDemand(true,SLOT/8,SLOT),"late GPU forbids emergency flow");
        require(!OriginalCadence.allowOnDemand(true,SLOT/4,SLOT),"quarter slot is insufficient for urgent flow");
        require(OriginalCadence.allowOnDemand(true,SLOT/2,SLOT),"ready GPU allows motion");
        require(OriginalCadence.usefulPreparation(100*MS,140*MS,110*MS,100*MS,SLOT,55*MS),"known future pair is useful");
        require(!OriginalCadence.usefulPreparation(100*MS,140*MS,150*MS,100*MS,SLOT,55*MS),"past pair is not prepared");
        for(long gap:new long[]{66*MS,100*MS,149*MS,232*MS})
            require(!OriginalCadence.usefulPreparation(100*MS,100*MS+gap,110*MS,100*MS,SLOT,55*MS),"no speculative flow across source gap");
        lockedRuntimeDrift();
        clockRegression();
        OriginalCadence.Clock recoveryClock=new OriginalCadence.Clock();
        recoveryClock.reset(5*MS);
        require(recoveryClock.restart(245*MS,200*MS,true)==5*MS,"forward gap preserves known clock offset");
        require(recoveryClock.restart(303*MS,300*MS,true)==3*MS,"forward gap accepts lower measured delay");
        require(recoveryClock.restart(105*MS,50*MS,false)==55*MS,"new clock epoch uses fresh offset");
        // A 70ms output discontinuity is not a producer clock discontinuity.
        recoveryClock.reset(5*MS);
        long repaired=OriginalCadence.rebaseTarget(100*MS,170*MS,90*MS,SLOT,true);
        require(repaired==170*MS,"fresh frame permits forward playout rebase");
        require(OriginalCadence.rebaseTarget(170*MS,100*MS,150*MS,SLOT,true)==170*MS,"no large backward rebase");
        require(OriginalCadence.rebaseTarget(100*MS,170*MS,90*MS,SLOT,false)==100*MS,"no large rebase without a fresh frame");
        require(recoveryClock.observe(205*MS,200*MS,SLOT)==5*MS&&recoveryClock.error==0,"playout rebase preserves producer clock");
        OriginalCadence.GridPhase grid=new OriginalCadence.GridPhase();
        for(int i=0;i<12;i++)grid.observe((i+i/3)*SLOT+5*MS,SLOT);
        require(grid.aligned(),"quantized 45 grid detected");
        long correction=0;for(int i=0;i<12;i++)correction=grid.offset(0,correction,SLOT);
        require(Math.abs(correction-5*MS)<1000,"phase aligns to source lattice");
        grid.reset();for(int i=0;i<12;i++)grid.observe(Math.round(i*1e9/45),SLOT);
        require(!grid.aligned(),"even 45fps not quantized");
        long[] quantized={5*MS,5*MS+SLOT,5*MS+2*SLOT,5*MS+4*SLOT};
        OriginalCadence.Choice snap=new OriginalCadence.Choice();
        OriginalCadence.select(quantized,3,4,5*MS+SLOT+MS,SLOT,Long.MIN_VALUE,AIFrameGen.MAX_PAIR,false,false,true,snap);
        require(snap.a==1&&snap.b==1,"grid-aligned near original");
        OriginalCadence.select(quantized,3,4,5*MS+3*SLOT,SLOT,Long.MIN_VALUE,AIFrameGen.MAX_PAIR,false,false,true,snap);
        phase(snap,.5f,"quantized missing slot synthesized");
        require(OriginalCadence.liveDelay(22_222_222.,SLOT)>=41*MS,"45fps future bracket budget");
        require(OriginalCadence.pairLimit(22_222_222.,SLOT,false)>34*MS,"fractional cadence jitter tolerance");
        long[] shortPair={0,SLOT,3*SLOT};OriginalCadence.Choice fractional=new OriginalCadence.Choice();
        OriginalCadence.select(shortPair,2,3,SLOT/2,SLOT,Long.MIN_VALUE,AIFrameGen.MAX_PAIR,false,false,fractional);phase(fractional,.5f,"short pair is not native when source rate is 45");
        require(OriginalCadence.fractionalTarget(50*MS,0,66*MS,41*MS,SLOT,true)==50*MS,"fractional clock does not chase fresh frame");
        OriginalCadence.Choice c=new OriginalCadence.Choice();
        long[] s={0,22_222_222L,44_444_444L,66_666_667L};
        OriginalCadence.select(s,3,4,SLOT,SLOT,0,c);phase(c,.75f,"45->60 first intermediate");
        OriginalCadence.select(s,3,4,2*SLOT,SLOT,SLOT,c);phase(c,.5f,"45->60 second intermediate");
        OriginalCadence.select(s,3,4,3*SLOT,SLOT,2*SLOT,c);phase(c,.25f,"45->60 third intermediate");
        OriginalCadence.select(s,3,4,4*SLOT,SLOT,3*SLOT,c);require(c.a==3&&c.b==3,"45->60 aligned original");
        s=new long[]{0,33_333_333L,66_666_666L};
        OriginalCadence.select(s,2,3,SLOT,SLOT,0,c);phase(c,.5f,"30->60 midpoint");
        s=new long[]{0,100*MS,133*MS};
        OriginalCadence.select(s,2,3,50*MS,SLOT,0,c);require(c.a==0&&c.reason==OriginalCadence.PAIR_GAP,"no warp or premature future frame across gap");
        OriginalCadence.select(s,2,3,150*MS,SLOT,133*MS,c);require(c.a==2&&c.reason==OriginalCadence.UNDERRUN,"no extrapolation");
        require(OriginalCadence.delay(33_333_333L,SLOT)==41_333_333L,"bounded delay");
        require(OriginalCadence.nextDue(100*MS,111*MS,SLOT)==100*MS+SLOT,"fixed grid");
        require(OriginalCadence.missedSlots(100*MS,135*MS,SLOT)==2,"skip only genuinely missed slots");
        require(OriginalCadence.pairLimit(33_333_333.,SLOT,true)>=50*MS,"2:1 jitter tolerance");
        require(OriginalCadence.pairLimit(33_333_333.,SLOT,true)<=AIFrameGen.MAX_PAIR,"bounded pair safety");
        s=new long[]{0,33_250_000L,66_500_000L,99_750_000L};
        OriginalCadence.select(s,3,4,36*MS,SLOT,0,AIFrameGen.MAX_PAIR,true,c);require(c.a==1&&c.b==1,"2:1 snap original despite drift");
        OriginalCadence.select(s,3,4,52*MS,SLOT,33_250_000L,AIFrameGen.MAX_PAIR,true,c);phase(c,.5f,"2:1 snap midpoint");
        require(Math.abs(OriginalCadence.phaseCorrection(6*MS,SLOT))<=SLOT/32,"bounded phase correction");
        OriginalCadence.select(s,3,4,41*MS,SLOT,33_250_000L,AIFrameGen.MAX_PAIR,true,c);require(c.a==1&&c.b==1,"locked original even outside old snap window");
        OriginalCadence.select(s,3,4,57*MS,SLOT,33_250_000L,AIFrameGen.MAX_PAIR,true,c);phase(c,.5f,"locked midpoint even outside old snap window");
        OriginalCadence.select(s,3,4,52*MS,SLOT,33_250_000L,AIFrameGen.MAX_PAIR,false,c);require(Math.abs(c.phase-.5f)>.01f,"non-2:1 preserves exact phase");
        require(OriginalCadence.missedSlots(100*MS,116*MS,SLOT)==1,"missed slot honors early pulse tolerance");
        require(OriginalCadence.phaseOffset(SLOT,0,SLOT)==SLOT/2,"total phase offset bounded");
        require(OriginalCadence.liveTarget(0,200*MS,41*MS,SLOT,true)>159*MS,"rebase stale timeline");
        require(OriginalCadence.producerDrift(33_250_000L,SLOT)<0,"negative producer drift");
        require(OriginalCadence.producerDrift(50*MS,SLOT)==0,"jitter is not clock drift");
        require(OriginalCadence.preparationBudget(100*MS,104*MS,SLOT)==SLOT-4*MS,"normal preparation budget");
        require(OriginalCadence.preparationBudget(100*MS,120*MS,SLOT)==2*SLOT-20*MS,"delayed pulse retains next-slot budget");
        require(OriginalCadence.preparationBudget(100*MS,133*MS,SLOT)<MS,"near deadline must still defer");
        require(OriginalCadence.preparationBudget(100*MS,100*MS,0)==0,"invalid preparation interval");
        require(OriginalCadence.vsyncMissed(0,2*SLOT,SLOT)==1,"one missed VSYNC");
        require(OriginalCadence.vsyncMissed(0,SLOT+500_000L,SLOT)==0,"no false missed VSYNC");
        runLongClock(33_250_000L);runLongClock(33_366_700L);runLongClock(33_420_000L);
        for(int tenths=250;tenths<=600;tenths++){
            double rate=tenths/10.;runRate(rate,false);runRate(rate,true);
        }
        require(AIFrameGen.SYNTH.contains("consistent")&&AIFrameGen.SYNTH.contains("onlyA")&&AIFrameGen.SYNTH.contains("onlyB")&&!AIFrameGen.SYNTH.contains("inverseField")&&!AIFrameGen.SYNTH.contains("photo(")&&!AIFrameGen.SYNTH.contains("anchorEvidence")&&!AIFrameGen.SYNTH.contains("mix(baseA,baseB"),"gradient synthesis uses geometry and nearest fallback");
        System.out.println("PairCadenceTest passed");
    }
}
