package com.josywtf.aiscaler;

/** Timestamp-based bounded playout. All timestamps here are producer nanoseconds. */
final class OriginalCadence {
    static final int NONE=0,PAIR_GAP=1,TOO_LATE=2,UNDERRUN=3,RING_OVERRUN=4,NATIVE_RATE=5;
    static final class Choice {
        int a,b,reason;float phase;long time;
        void set(int x,int y,float p,long t){a=x;b=y;phase=p;time=t;reason=NONE;}
        void original(int i,long[] stamps,int why){set(i,i,0f,stamps[i]);reason=why;}
    }
    private OriginalCadence(){}
    static long delay(double period,long slot){
        // A little lookahead absorbs capture/VSync jitter. No extra inference queue.
        long jitter=Math.min(8_000_000L,slot/2);
        return Math.max(AIFrameGen.MIN_DELAY,Math.min(AIFrameGen.MAX_DELAY,
            Math.max(slot,(long)period)+jitter));
    }
    static long nextDue(long due,long tick,long slot){
        if(due==0)return tick+slot;
        long next=due+slot;
        if(next<=tick)next+=((tick-next)/slot+1)*slot;
        return next;
    }
    static long pairLimit(double period,long slot){
        return Math.min(AIFrameGen.MAX_PAIR,Math.max(slot*2,(long)(period*AIFrameGen.PAIR_GAP_FACTOR)));
    }
    static boolean doubleRate(double period,long slot){return doubleRate(period,slot,false);}
    static boolean doubleRate(double period,long slot,boolean active){
        double ratio=period/slot;
        return active?ratio>=1.80&&ratio<=2.20:ratio>=1.90&&ratio<=2.10;
    }
    static void selectDouble(long[] stamps,int current,int frames,long target,long slot,long lastTime,long maxPair,Choice out){
        int n=stamps.length,oldest=(current-frames+1+n)%n;
        if(lastTime==Long.MIN_VALUE){select(stamps,current,frames,target,slot,lastTime,maxPair,out);return;}
        int left=-1,right=-1;
        for(int i=0;i<frames;i++){
            int j=(oldest+i)%n;
            if(stamps[j]<=lastTime)left=j;else{right=j;break;}
        }
        if(left<0){out.original(oldest,stamps,RING_OVERRUN);return;}
        if(right<0){out.original(left,stamps,target>stamps[left]+slot/2?UNDERRUN:NONE);return;}
        long a=stamps[left],b=stamps[right],gap=b-a;
        // Never skip the right original after its midpoint.
        if(lastTime>a){out.original(right,stamps,NONE);return;}
        if(gap<=0||gap>maxPair||gap>slot*2.45){out.original(right,stamps,PAIR_GAP);return;}
        if(gap<slot*1.55){out.original(right,stamps,NATIVE_RATE);return;}
        if(target>b+slot/2){out.original(right,stamps,TOO_LATE);return;}
        out.set(left,right,.5f,a+gap/2);
    }
    static void select(long[] stamps,int current,int frames,long target,long slot,long lastTime,Choice out){
        select(stamps,current,frames,target,slot,lastTime,AIFrameGen.MAX_PAIR,out);
    }
    static void select(long[] stamps,int current,int frames,long target,long slot,long lastTime,long maxPair,Choice out){
        int n=stamps.length,oldest=(current-frames+1+n)%n;
        long t=Math.max(target,lastTime);
        int nearest=oldest;long best=Long.MAX_VALUE;
        int left=-1,right=-1;
        for(int i=0;i<frames;i++){
            int idx=(oldest+i)%n;long stamp=stamps[idx];
            long dist=Math.abs(stamp-t);if(dist<best){best=dist;nearest=idx;}
            if(stamp<=t)left=idx;else if(right<0)right=idx;
        }
        if(best<=slot*2/5&&stamps[nearest]>lastTime){
            out.original(nearest,stamps,NONE);return;
        }
        if(left<0){out.original(oldest,stamps,NONE);return;}
        if(right<0){out.original(left,stamps,t>stamps[left]+slot/2?UNDERRUN:NONE);return;}
        long a=stamps[left],b=stamps[right],gap=b-a;
        if(gap<=0||gap>maxPair||t-a>AIFrameGen.STALE_ORIGINAL){
            out.original(right,stamps,PAIR_GAP);return;
        }
        if(gap<slot*AIFrameGen.MIN_SYNTH_RATIO){
            out.original(a>lastTime?left:right,stamps,NATIVE_RATE);return;
        }
        float phase=(float)((double)(t-a)/gap);
        if(phase<=AIFrameGen.MIN_PHASE&&a>=lastTime){out.original(left,stamps,NONE);return;}
        if(phase>=AIFrameGen.MAX_PHASE){out.original(right,stamps,NONE);return;}
        if(gap>=slot*1.8&&gap<=slot*2.2&&phase>=.40f&&phase<=.60f){
            long mid=a+gap/2;
            if(mid>lastTime){out.set(left,right,.5f,mid);return;}
            // Do not publish the same nominal midpoint twice.
            out.original(right,stamps,NONE);return;
        }
        if(t<=lastTime){out.original(right,stamps,TOO_LATE);return;}
        out.set(left,right,Math.max(AIFrameGen.MIN_PHASE,Math.min(AIFrameGen.MAX_PHASE,phase)),t);
    }
}
