package com.josywtf.aiscaler;

/** Timestamp-based bounded playout. All timestamps here are producer nanoseconds. */
final class OriginalCadence {
    static final class Choice {
        int a,b;float phase;long time;
        void set(int x,int y,float p,long t){a=x;b=y;phase=p;time=t;}
    }
    private OriginalCadence(){}
    static long delay(double period,long slot){
        return Math.max(AIFrameGen.MIN_DELAY,Math.min(AIFrameGen.MAX_DELAY,
            Math.max(slot,(long)period)));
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
    // At nominal 2x, the source sequence is authoritative, not the wall-clock phase.
    // Every eligible pair gets at most one midpoint and its next original is mandatory.
    static boolean doubleRate(double period,long slot){return period>=slot*1.80&&period<=slot*2.20;}
    static void selectDouble(long[] stamps,int current,int frames,long target,long slot,long lastTime,long maxPair,Choice out){
        int n=stamps.length,oldest=(current-frames+1+n)%n;
        if(lastTime==Long.MIN_VALUE){select(stamps,current,frames,target,slot,lastTime,maxPair,out);return;}
        int left=-1,right=-1;
        for(int i=0;i<frames;i++){
            int j=(oldest+i)%n;
            if(stamps[j]<=lastTime)left=j;else{right=j;break;}
        }
        if(left<0){out.set(oldest,oldest,0f,stamps[oldest]);return;}
        if(right<0){out.set(left,left,0f,stamps[left]);return;}
        long a=stamps[left],b=stamps[right],gap=b-a;
        if(lastTime==a&&gap>=slot*1.65&&gap<=slot*2.35&&gap<=maxPair&&target>=a+gap/2-slot/2&&target<=b+slot/2){
            out.set(left,right,.5f,a+gap/2);return;
        }
        // After a midpoint show B itself, not another synthetic phase of A/B or B/C.
        // Large gaps get a real frame instead of fabricated motion.
        if(lastTime>a||target>=b-slot/2||gap<=slot*1.65){out.set(right,right,0f,b);return;}
        out.set(left,left,0f,a);
    }
    // Nearest original wins within 40% of a display slot. At 30->60 the
    // midpoint remains synthetic; at 45->60 most source frames stay original.
    static void select(long[] stamps,int current,int frames,long target,long slot,long lastTime,Choice out){
        select(stamps,current,frames,target,slot,lastTime,AIFrameGen.MAX_PAIR,out);
    }
    static void select(long[] stamps,int current,int frames,long target,long slot,long lastTime,long maxPair,Choice out){
        int n=stamps.length,oldest=(current-frames+1+n)%n;
        long t=Math.max(target,lastTime);
        int nearest=oldest;long best=Long.MAX_VALUE;
        int left=-1,right=-1;
        for(int i=0;i<frames;i++){
            int idx=(oldest+i)%n;long s=stamps[idx];
            long dist=Math.abs(s-t);if(dist<best){best=dist;nearest=idx;}
            if(s<=t)left=idx;else if(right<0)right=idx;
        }
        // Never go backwards to an original older than the last shown sample.
        if(best<=slot*2/5&&stamps[nearest]>=lastTime){
            out.set(nearest,nearest,0f,stamps[nearest]);return;
        }
        if(left<0){out.set(oldest,oldest,0f,stamps[oldest]);return;}
        if(right<0){out.set(left,left,0f,stamps[left]);return;}
        long a=stamps[left],b=stamps[right],gap=b-a;
        if(gap<=0||gap>maxPair||t-a>AIFrameGen.STALE_ORIGINAL||gap<slot*AIFrameGen.MIN_SYNTH_RATIO){
            if(a>=lastTime){out.set(left,left,0f,a);return;}
            out.set(right,right,0f,b);return;
        }
        float phase=(float)((double)(t-a)/gap);
        if(phase<=AIFrameGen.MIN_PHASE&&a>=lastTime){out.set(left,left,0f,a);return;}
        if(phase>=AIFrameGen.MAX_PHASE){out.set(right,right,0f,b);return;}
        // Suppress tiny phase oscillations around the nominal 2x midpoint.
        if(gap>=slot*1.8&&gap<=slot*2.2&&phase>=.40f&&phase<=.60f&&a+gap/2>=lastTime){
            out.set(left,right,.5f,a+gap/2);return;
        }
        out.set(left,right,Math.max(AIFrameGen.MIN_PHASE,Math.min(AIFrameGen.MAX_PHASE,phase)),t);
    }
}
