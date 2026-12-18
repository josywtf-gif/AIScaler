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
    // Nearest original wins within 40% of a display slot. At 30->60 the
    // midpoint remains synthetic; at 45->60 most source frames stay original.
    static void select(long[] stamps,int current,int frames,long target,long slot,long lastTime,Choice out){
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
        if(gap<=0||gap>AIFrameGen.MAX_PAIR||t-a>AIFrameGen.STALE_ORIGINAL){
            if(a>=lastTime){out.set(left,left,0f,a);return;}
            out.set(right,right,0f,b);return;
        }
        float phase=(float)((double)(t-a)/gap);
        if(phase<=AIFrameGen.MIN_PHASE&&a>=lastTime){out.set(left,left,0f,a);return;}
        if(phase>=AIFrameGen.MAX_PHASE){out.set(right,right,0f,b);return;}
        out.set(left,right,Math.max(AIFrameGen.MIN_PHASE,Math.min(AIFrameGen.MAX_PHASE,phase)),t);
    }
}
