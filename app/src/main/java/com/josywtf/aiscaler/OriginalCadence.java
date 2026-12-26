package com.josywtf.aiscaler;

/** Resample the producer timeline on an independent, uniformly spaced output grid. */
final class OriginalCadence {
    static final int NONE=0,PAIR_GAP=1,TOO_LATE=2,UNDERRUN=3,RING_OVERRUN=4,NATIVE_RATE=5;
    static final class Choice {
        int a,b,reason;float phase;long time;
        void set(int x,int y,float p,long t){a=x;b=y;phase=p;time=t;reason=NONE;}
        void original(int i,long[] stamps,int why){set(i,i,0f,stamps[i]);reason=why;}
    }
    private OriginalCadence(){}
    static final class Clock {
        private final long[] samples=new long[32]; private int size,index;
        long anchor,error,correction;
        void reset(long initial){size=index=0;anchor=initial;error=correction=0;}
        // A forward capture gap does not change the producer clock epoch.
        // Do not turn a late first arrival after a stall into a new clock offset.
        long restart(long arrival,long pts,boolean sameEpoch){
            long measured=arrival-pts;
            reset(sameEpoch?Math.min(anchor,measured):measured);
            return anchor;
        }
        long observe(long arrival,long pts,long slot){
            if(slot<=0)return anchor;
            samples[index]=arrival-pts;index=(index+1)%samples.length;size=Math.min(samples.length,size+1);
            long floor=samples[0];for(int i=1;i<size;i++)floor=Math.min(floor,samples[i]);
            error=floor-anchor;long bound=Math.max(1,slot/128);
            correction=Math.abs(error)<100_000L?0:Math.max(-bound,Math.min(bound,error/4));
            anchor+=correction;return anchor;
        }
    }
    static final class CadenceLock {
        private int good,bad;private boolean locked;
        void reset(){good=bad=0;locked=false;}
        boolean update(double period,long slot,int intervals){
            if(slot<=0||intervals<4)return locked;
            if(doubleRate(period,slot,locked)){bad=0;if(!locked&&++good>=3){locked=true;good=0;}}
            else{good=0;if(locked&&++bad>=8){locked=false;bad=0;}}
            return locked;
        }
    }
    // Quantized 45fps producer PTS share a 60Hz lattice. True evenly
    // spaced 45fps has rotating residuals and retains exact interpolation.
    static final class GridPhase {
        private final double[] x=new double[12],y=new double[12];private int size,index;private double sx,sy;
        void reset(){size=index=0;sx=sy=0;}
        void observe(long pts,long slot){if(slot<=0)return;double a=2*Math.PI*Math.floorMod(pts,slot)/(double)slot;
            if(size==x.length){sx-=x[index];sy-=y[index];}else size++;
            x[index]=Math.cos(a);y[index]=Math.sin(a);sx+=x[index];sy+=y[index];index=(index+1)%x.length;}
        boolean aligned(){return size>=8&&Math.hypot(sx,sy)/size>=.94;}
        long offset(long target,long old,long slot){
            long desired=0;if(aligned()){
                double mean=Math.atan2(sy,sx)*slot/(2*Math.PI);
                desired=Math.round(mean-Math.floorMod(target,slot));
                desired=Math.floorMod(desired+slot/2,slot)-slot/2;
            }
            long step=Math.max(1,slot/16);return Math.max(-slot/2,Math.min(slot/2,old+Math.max(-step,Math.min(step,desired-old))));
        }
    }
    // Quantized capture timestamps need not be the game's evenly spaced simulation times.
    // Normalize quantized intervals within one VSync, including 25 to 59 FPS.
    // Missing source frames are never invented; a large gap reanchors to real PTS.
    static final class SourceTimeline {
        private long raw=Long.MIN_VALUE,logical=Long.MIN_VALUE;
        long adjustment;
        void reset(){raw=logical=Long.MIN_VALUE;adjustment=0;}
        long accept(long pts,double period,long slot,boolean stable){
            long previous=raw;raw=pts;
            if(logical==Long.MIN_VALUE||previous==Long.MIN_VALUE||pts<=previous||slot<=0){logical=pts;adjustment=0;return logical;}
            double ratio=period/slot;
            boolean regular=ratio>AIFrameGen.MIN_SYNTH_RATIO&&ratio<=2.50;
            long gap=pts-previous,ideal=Math.round(period),candidate=logical+ideal;
            long tolerance=ratio>=1.88?slot:slot*3/4;
            if(stable&&regular&&gap<=AIFrameGen.MAX_PAIR&&gap>=slot*0.70
                    &&Math.abs(candidate-pts)<=tolerance&&candidate>logical){
                // Small correction prevents a fixed-rate predictor accumulating drift.
                long error=pts-candidate,step=slot/96;
                logical=candidate+Math.max(-step,Math.min(step,error/16));
            }else if(gap>AIFrameGen.MAX_PAIR){logical=pts;}else{
                // Rate transitions should shed prior normalization gradually, not jump a VSync.
                long oldOffset=logical-previous,step=Math.max(1,slot/8);
                long offset=oldOffset-Math.max(-step,Math.min(step,oldOffset));
                logical=Math.max(logical+1,pts+offset);
            }
            logical=Math.max(pts-slot,Math.min(pts+slot,logical));
            adjustment=logical-pts;return logical;
        }
    }
    // When the two neighboring pairs are both locally close to 2:1,
    // a small phase offset must not turn almost every output into a synth.
    // This is an endpoint preference within the adaptive sampler, not a
    // fixed midpoint mode; all other slots retain their exact phase.
    static long endpointWindow(long[] stamps,long[] raw,int oldest,int current,int nearest,long slot,long maxPair){
        long narrow=Math.min(1_200_000L,slot/16);
        if(nearest==oldest||nearest==current||slot<=0)return narrow;
        int n=stamps.length,prev=(nearest+n-1)%n,next=(nearest+1)%n;
        long before=stamps[nearest]-stamps[prev],after=stamps[next]-stamps[nearest];
        if(Math.abs(before-2*slot)>slot*.10||Math.abs(after-2*slot)>slot*.10)return narrow;
        if(!allowMidpoint(raw[nearest]-raw[prev],before,slot,maxPair)
            ||!allowMidpoint(raw[next]-raw[nearest],after,slot,maxPair))return narrow;
        return slot*45/100;
    }
    // Sample the display instant, not the closest original within half a VSync.
    // Wide snapping creates unequal motion steps at fractional source rates.
    // A genuinely late future bracket may still use a fresh nearby original.
    static void selectPlayout(long[] pts,int current,int frames,long target,long slot,long last,long limit,boolean locked,boolean nativeRate,Choice out){
        selectUniform(pts,pts,current,frames,target,slot,last,limit,locked,nativeRate,out);
        if(!locked&&!nativeRate&&out.reason==UNDERRUN&&target>last&&pts[current]>last
                &&Math.abs(pts[current]-target)<=slot/2)out.original(current,pts,NONE);
    }
    // Runtime selection samples one independent time grid, without snapping
    // to the nearest arbitrary source frame or feeding selection error back.
    static void selectUniform(long[] stamps,long[] rawStamps,int current,int frames,long target,long slot,long lastTime,long maxPair,boolean locked,boolean nativeRate,Choice out){
        int n=stamps.length,oldest=(current-frames+1+n)%n,left=-1,right=-1,nearest=oldest;long best=Long.MAX_VALUE;
        for(int i=0;i<frames;i++){int j=(oldest+i)%n;long s=stamps[j],d=Math.abs(s-target);
            if(d<best){best=d;nearest=j;}if(s<=target)left=j;else if(right<0)right=j;}
        if(target<=lastTime){out.original(left<0?oldest:left,stamps,UNDERRUN);return;}
        if(nativeRate){
            // Pick a fresh nearby original even when the target falls just after the newest PTS.
            // A genuinely missing native frame is held, not fabricated from an unrelated pair.
            if(stamps[nearest]>lastTime&&best<=slot*3/5){out.original(nearest,stamps,NATIVE_RATE);return;}
            out.original(left<0?oldest:left,stamps,right<0||left<0?UNDERRUN:NATIVE_RATE);
            return;
        }
        // For non-integer ratios sample the actual display instant. Successive
        // slots may share a pair, but each has its own phase and output time.
        if(!locked){
            if(best<=endpointWindow(stamps,rawStamps,oldest,current,nearest,slot,maxPair)&&stamps[nearest]>lastTime){
                out.original(nearest,stamps,NONE);return;
            }
            if(left<0){out.original(oldest,stamps,RING_OVERRUN);return;}
            if(right<0){out.original(left,stamps,UNDERRUN);return;}
            long gap=stamps[right]-stamps[left],raw=rawStamps[right]-rawStamps[left];
            long bound=Math.min(maxPair,AIFrameGen.MAX_PAIR);
            if(gap<=0||gap>bound||raw<slot*.70||raw>bound){
                out.original(left,stamps,PAIR_GAP);return;
            }
            float phase=(float)((double)(target-stamps[left])/gap);
            // Snap only to an unshown endpoint of this validated pair.
            if(phase<AIFrameGen.MIN_PHASE&&stamps[left]>lastTime){out.original(left,stamps,NONE);return;}
            if(phase>AIFrameGen.MAX_PHASE){out.original(right,stamps,NONE);return;}
            out.set(left,right,phase,target);
            return;
        }
        // In a locked 2:1 stream, only originals and midpoints are valid
        // samples of a regular pair. Prefer the earliest unshown sample within
        // the jitter window so phase drift cannot skip a valid midpoint.
        long limit=slot*3/4,chosen=Long.MAX_VALUE;int ca=-1,cb=-1;
        for(int i=0;i<frames;i++){
            int a=(oldest+i)%n;long s=stamps[a],d=Math.abs(s-target);
            if(s>lastTime&&d<=limit&&s<chosen){chosen=s;ca=cb=a;}
            if(i+1<frames){int b=(a+1)%n;long gap=stamps[b]-s;
                if(allowMidpoint(rawStamps[b]-rawStamps[a],gap,slot,maxPair)){
                    long mid=s+gap/2;d=Math.abs(mid-target);
                    if(mid>lastTime&&d<=limit&&mid<chosen){chosen=mid;ca=a;cb=b;}
                }
            }
        }
        if(ca>=0){if(ca==cb)out.original(ca,stamps,NONE);else out.set(ca,cb,.5f,chosen);return;}
        if(left<0){out.original(oldest,stamps,RING_OVERRUN);return;}
        if(right<0){out.original(left,stamps,UNDERRUN);return;}
        long a=stamps[left],b=stamps[right],gap=b-a;
        if(!allowMidpoint(rawStamps[right]-rawStamps[left],gap,slot,maxPair)){
            out.original(left,stamps,PAIR_GAP);return;
        }
        // A late grid may still use the one unshown midpoint.
        long mid=a+gap/2;
        if(mid>lastTime&&Math.abs(target-mid)<=slot){out.set(left,right,.5f,mid);return;}
        out.original(left,stamps,UNDERRUN);
    }
    static long boundedAdvance(long previous,long desired,long slot){
        long expected=previous+slot,limit=Math.max(1,slot/64);
        return expected+Math.max(-limit,Math.min(limit,desired-expected));
    }
    static long recoveryTarget(long target,long oldest,long now,long refillUntil){
        return now<refillUntil?Math.max(oldest,target):target;
    }
    // Repair only the output target. The source clock is owned by arrival/PTS observations.
    static long rebaseTarget(long target,long bounded,long previous,long slot,boolean fresh){
        if(bounded==target)return target;
        if(Math.abs(bounded-target)<=slot/8)return bounded;
        return fresh&&bounded>previous?bounded:target;
    }
    static long uniformTarget(long target,long oldest,long latest,long delay,long slot){
        // Normal capture jitter must not rebase the display clock every frame.
        if(target<oldest-slot||target>latest+2*slot)return Math.max(oldest,latest-delay+slot/2);
        // Recover phase gradually before the ring runs out; never jump backwards here.
        if(target<latest-delay-slot)return Math.min(latest-delay,target+slot/8);
        return target;
    }
    static boolean nativeRate(double period,long slot){return period<=slot*AIFrameGen.MIN_SYNTH_RATIO;}
    // Count only fresh producer intervals, never display pulses. Hysteresis prevents
    // individual missed frames from restarting optical flow near a 60 Hz target.
    static final class NativeBypass {
        private boolean active;
        private int good,bad;
        void reset(){active=false;good=bad=0;}
        boolean active(){return active;}
        void observe(double period,int intervals,int cap){
            if(cap!=60||intervals<6){reset();return;}
            if(active){
                good=0;
                if(period>1e9/50.){if(++bad>=3)reset();}else bad=0;
            }else{
                bad=0;
                if(period<=1e9/54.){if(++good>=3){active=true;good=0;}}else good=0;
            }
        }
    }
    // Exclude one unplayable gap from an established rate. A second long
    // interval is evidence of a slowdown. Raw pair validation stays independent.
    static double sourcePeriod(long[] samples,int n,long sum){
        if(n>=6){
            long gap=0;
            for(int i=0;i<n;i++)if(samples[i]>AIFrameGen.MAX_PAIR){
                if(gap!=0)return sum/(double)n;
                gap=samples[i];
            }
            if(gap!=0)return (sum-gap)/(double)(n-1);
        }
        return sum/(double)n;
    }
    static boolean canIdle(boolean held,long shown,long newest,boolean pending){
        return held&&!pending&&shown>=newest;
    }
    static boolean originalsOnly(double period,long slot,int intervals,boolean hot){
        return hot||intervals<6||nativeRate(period,slot)||period>slot*2.50;
    }
    // Preparation and presentation use the same locked 2:1 pair. A 50/16 ms
    // producer jitter cycle is safe only when logical spacing is still regular.
    static boolean allowMidpoint(long rawGap,long logicalGap,long slot,long maxPair){
        long limit=Math.min(AIFrameGen.MAX_PAIR,maxPair);
        return slot>0&&rawGap>=slot*.90&&rawGap<=Math.min(limit,slot*3.1)
            &&logicalGap<=limit&&logicalGap>=slot*1.72&&logicalGap<=slot*2.28;
    }
    static long liveDelay(double period,long slot){
        // One 40 ms pair plus 8 ms slack; do not queue four display slots.
        // Keep a constant target across the adaptive range, including 30 FPS.
        if(!nativeRate(period,slot)&&period<=slot*2.50&&Math.abs(slot-16_666_667L)<=1)
            return 48_000_000L;
        // 45fps on a 60Hz producer arrives at alternating 16/33ms gaps.
        double budget=nativeRate(period,slot)?period:Math.max(period,slot*2.0);
        // Keep space for a 40 ms frame at 25 FPS, without extending delay on stalls.
        if(period>slot*2.50)budget=AIFrameGen.DEFAULT_PERIOD;
        return Math.min(delay(budget,slot),delay(40_000_000L,slot));
    }
    // Reserve half a display interval only for stable 30 to 60 fps playback.
    static long liveDelay(double period,long slot,boolean locked){
        long base=liveDelay(period,slot);
        return base;
    }
    static long slewDelay(long current,long desired,long slot){long step=Math.max(1,slot/64);return current+Math.max(-step,Math.min(step,desired-current));}
    static long delay(double period,long slot){
        return Math.max(AIFrameGen.MIN_DELAY,Math.min(AIFrameGen.MAX_DELAY,
            Math.max(slot,(long)period)+Math.min(8_000_000L,slot/2)));
    }
    // A delayed Choreographer timestamp may be more than one slot old.
    // Use the next future deadline for preparation only; never move playout.
    static boolean allowOnDemand(boolean ready,long remaining,long slot){return ready&&slot>0&&remaining>=slot/2;}
    static boolean usefulPreparation(long a,long b,long target,long last,long slot,long maxPair){
        long gap=b-a;return slot>0&&gap>=slot*.70&&gap<=Math.min(maxPair,AIFrameGen.MAX_PAIR)&&b>Math.max(target,last)&&a<target+2*slot;
    }
    static long preparationBudget(long tick,long now,long slot){
        if(slot<=0)return 0;
        long age=Math.max(0,now-tick);
        return slot-age%slot;
    }
    static boolean needsPulse(long tick,long due,boolean pending){
        // While filling the initial queue, collect captures even before the
        // first display deadline. Afterwards coalesce sub-slot wakeups.
        return tick+AIFrameGen.PULSE_TOLERANCE>=due||pending&&(due==Long.MAX_VALUE||due-tick>16_666_667L);
    }
    static long missedSlots(long due,long tick,long slot){return Math.max(0L,tick-due+AIFrameGen.PULSE_TOLERANCE)/slot;}
    static long nextDue(long due,long tick,long slot){return due==0?tick+slot:due+(missedSlots(due,tick,slot)+1)*slot;}
    static long pairLimit(double period,long slot){return Math.min(AIFrameGen.MAX_PAIR,Math.max(slot*2,(long)(period*AIFrameGen.PAIR_GAP_FACTOR)));}
    static boolean doubleRate(double period,long slot){return doubleRate(period,slot,false);}
    static boolean doubleRate(double period,long slot,boolean active){
        // One midpoint per pair cannot fill 60 slots if the source is slower
        // than half rate. Allow for truncating two slots to whole nanoseconds.
        double ratio=period/slot;
        return active?ratio>=1.80&&ratio<=2.20:ratio>=1.994&&period<=2*slot+2;
    }
    static void select(long[] stamps,int current,int frames,long target,long slot,long lastTime,Choice out){
        select(stamps,current,frames,target,slot,lastTime,AIFrameGen.MAX_PAIR,out);
    }
    static long pairLimit(double period,long slot,boolean locked){
        // A 30fps producer can deliver 50/16ms intervals while averaging 30fps.
        // Allow one extra VSync of jitter, still capped at the existing 55ms safety bound.
        // A switch to 25 FPS can deliver three display slots before the rate window catches up.
        if(locked)return AIFrameGen.MAX_PAIR;
        if(nativeRate(period,slot))return pairLimit(period,slot);
        return Math.min(AIFrameGen.MAX_PAIR,Math.max(3*slot+slot/4,(long)(period+slot+2_000_000L)));
    }
    // The display grid is independent from source-phase corrections. Limit the
    // total phase offset, not just the size of one correction.
    static long phaseOffset(long offset,long correction,long slot){return Math.max(-slot/2,Math.min(slot/2,offset+correction));}
    // Never let a slow source clock/PLL consume the entire capture ring.
    // Re-anchor toward the live pair; the caller retains monotonic presentation.
    static long liveTarget(long target,long latest,long delay,long slot,boolean fresh){
        if(target<latest-delay||fresh&&target>latest+slot)return latest-delay+slot/2;
        return target;
    }
    // Fractional cadence keeps the display clock independent of the latest producer frame.
    static long fractionalTarget(long target,long oldest,long latest,long delay,long slot,boolean fresh){
        if(target<oldest-slot||fresh&&target>latest+2*slot)return Math.max(oldest,latest-delay+slot/2);
        return target;
    }
    // Track producer drift rather than feeding snapped selection error back into the clock.
    static long producerDrift(long gap,long slot){long expected=slot*2;if(gap<expected-slot/4||gap>expected+slot/4)return 0;return Math.max(-slot/64,Math.min(slot/64,gap-expected));}
    static long vsyncMissed(long previous,long tick,long slot){return Math.max(0,Math.round((tick-previous)/(double)slot)-1);}
    static long phaseCorrection(long error,long slot){return Math.max(-slot/32,Math.min(slot/32,error/4));}
    static void select(long[] stamps,int current,int frames,long target,long slot,long lastTime,long maxPair,Choice out){
        select(stamps,current,frames,target,slot,lastTime,maxPair,false,out);
    }
    static void select(long[] stamps,int current,int frames,long target,long slot,long lastTime,long maxPair,boolean locked,Choice out){
        select(stamps,current,frames,target,slot,lastTime,maxPair,locked,true,out);
    }
    static void select(long[] stamps,int current,int frames,long target,long slot,long lastTime,long maxPair,boolean locked,boolean nativeRate,Choice out){
        select(stamps,current,frames,target,slot,lastTime,maxPair,locked,nativeRate,false,out);
    }
    static void select(long[] stamps,int current,int frames,long target,long slot,long lastTime,long maxPair,boolean locked,boolean nativeRate,boolean gridAligned,Choice out){
        int n=stamps.length,oldest=(current-frames+1+n)%n;
        long t=Math.max(target,lastTime);
        int left=-1,right=-1,nearest=oldest;long best=Long.MAX_VALUE;
        for(int i=0;i<frames;i++){
            int idx=(oldest+i)%n;long stamp=stamps[idx],dist=Math.abs(stamp-t);
            if(dist<best){best=dist;nearest=idx;}
            if(stamp<=t)left=idx;else if(right<0)right=idx;
        }
        // At a normal 2:1 cadence choose the nearest discrete original/midpoint.
        // Unlike a narrow snap window this cannot synthesize two different phases
        // for the same normal pair when the source clock drifts.
        if(locked&&left>=0&&right>=0){long a=stamps[left],b=stamps[right],gap=b-a;
            if(gap>=slot*1.65&&gap<=slot*2.35&&gap<=maxPair){
                long mid=a+gap/2;long dMid=Math.abs(t-mid),dOriginal=Math.abs(t-stamps[nearest]);
                if(stamps[nearest]>=lastTime&&dOriginal<=dMid&&dOriginal<=slot*0.60){out.original(nearest,stamps,NONE);return;}
                if(mid>=lastTime&&dMid<=slot*0.60){out.set(left,right,.5f,mid);return;}
                // A normal locked pair may produce only its midpoint.
                // The caller holds its last sample if the nearest sample
                // would rewind the presentation timeline.
                if(dOriginal<=dMid)out.original(nearest,stamps,NONE);
                else out.set(left,right,.5f,mid);
                return;
            }
        }
        // Snap only sub-millisecond timestamp noise outside the locked cadence.
        long epsilon=locked?Math.min(6_000_000L,slot*3/8):gridAligned?Math.min(2_000_000L,slot/8):Math.min(750_000L,slot/24);
        if(best<=epsilon&&stamps[nearest]>=lastTime){out.original(nearest,stamps,NONE);return;}
        if(left<0){out.original(oldest,stamps,RING_OVERRUN);return;}
        if(right<0){out.original(left,stamps,UNDERRUN);return;}
        long a=stamps[left],b=stamps[right],gap=b-a;
        if(gap<=0||gap>maxPair){
            // Do not jump into a future original before its presentation time.
            out.original(left,stamps,PAIR_GAP);return;
        }
        if(nativeRate&&gap<=slot*1.08){
            // Native-rate input does not require optical flow.
            int idx=stamps[nearest]>=lastTime?nearest:right;
            out.original(idx,stamps,NATIVE_RATE);return;
        }
        // In the 2:1 cadence only, lock near the midpoint of a normal pair.
        // Irregular pairs retain timestamp-based interpolation; 45->60 is unchanged.
        long mid=a+gap/2;
        if(locked&&gap>=slot*1.65&&gap<=slot*2.35&&Math.abs(t-mid)<=epsilon&&mid>lastTime){out.set(left,right,.5f,mid);return;}
        float phase=(float)((double)(t-a)/gap);
        out.set(left,right,Math.max(0f,Math.min(1f,phase)),t);
    }
}
