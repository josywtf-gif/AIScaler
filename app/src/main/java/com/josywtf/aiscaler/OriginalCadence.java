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
    static long delay(double period,long slot){
        return Math.max(AIFrameGen.MIN_DELAY,Math.min(AIFrameGen.MAX_DELAY,
            Math.max(slot,(long)period)+Math.min(8_000_000L,slot/2)));
    }
    static long missedSlots(long due,long tick,long slot){return Math.max(0L,tick-due+AIFrameGen.PULSE_TOLERANCE)/slot;}
    static long nextDue(long due,long tick,long slot){return due==0?tick+slot:due+(missedSlots(due,tick,slot)+1)*slot;}
    static long pairLimit(double period,long slot){return Math.min(AIFrameGen.MAX_PAIR,Math.max(slot*2,(long)(period*AIFrameGen.PAIR_GAP_FACTOR)));}
    static boolean doubleRate(double period,long slot){return doubleRate(period,slot,false);}
    static boolean doubleRate(double period,long slot,boolean active){
        double ratio=period/slot;return active?ratio>=1.80&&ratio<=2.20:ratio>=1.90&&ratio<=2.10;
    }
    static void select(long[] stamps,int current,int frames,long target,long slot,long lastTime,Choice out){
        select(stamps,current,frames,target,slot,lastTime,AIFrameGen.MAX_PAIR,out);
    }
    static long pairLimit(double period,long slot,boolean locked){
        // A 30fps producer can deliver 50/16ms intervals while averaging 30fps.
        // Allow one extra VSync of jitter, still capped at the existing 55ms safety bound.
        return locked?Math.min(AIFrameGen.MAX_PAIR,Math.max(pairLimit(period,slot),(long)(period+slot+2_000_000L))):pairLimit(period,slot);
    }
    // The display grid is independent from source-phase corrections. Limit the
    // total phase offset, not just the size of one correction.
    static long phaseOffset(long offset,long correction,long slot){return Math.max(-slot/2,Math.min(slot/2,offset+correction));}
    // Never let a slow source clock/PLL consume the entire five-frame ring.
    // Re-anchor toward the live pair; the caller retains monotonic presentation.
    static long liveTarget(long target,long latest,long delay,long slot,boolean fresh){
        if(target<latest-delay||fresh&&target>latest+slot)return latest-delay+slot/2;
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
            }
        }
        // Snap only sub-millisecond timestamp noise outside the locked cadence.
        long epsilon=locked?Math.min(6_000_000L,slot*3/8):Math.min(750_000L,slot/24);
        if(best<=epsilon&&stamps[nearest]>=lastTime){out.original(nearest,stamps,NONE);return;}
        if(left<0){out.original(oldest,stamps,RING_OVERRUN);return;}
        if(right<0){out.original(left,stamps,UNDERRUN);return;}
        long a=stamps[left],b=stamps[right],gap=b-a;
        if(gap<=0||gap>maxPair){
            // Do not jump into a future original before its presentation time.
            out.original(left,stamps,PAIR_GAP);return;
        }
        if(gap<=slot*1.08){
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
