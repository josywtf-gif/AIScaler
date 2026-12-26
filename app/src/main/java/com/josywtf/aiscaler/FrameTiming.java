package com.josywtf.aiscaler;

/** Monotonic render pacing; only the GL thread waits, never the main/capture threads. */
final class FrameTiming {
    private static final long SECOND=1_000_000_000L;
    static int target(int value){return Math.max(45,Math.min(120,value));}
    static int limiter(int value){return Math.max(30,Math.min(120,value));}
    static int scale(int value){return Math.max(25,Math.min(100,value));}
    static int dimension(int nativeSize,int percent){return Math.max(1,Math.round(nativeSize*Math.max(20,Math.min(100,percent))/100f));}
    static int cap(int mode,int displayHz,int limit){
        int cap=Math.max(1,displayHz);
        if(mode>0)cap=Math.min(cap,target(mode));
        if(limit>0)cap=Math.min(cap,limiter(limit));
        return cap;
    }
    static long period(int fps){return SECOND/Math.max(1,fps);}
    static long nextDeadline(long due,long now,long vsync,int fps){
        long step=period(fps);
        long anchor=due!=0?due:(vsync>0&&vsync<=now&&now-vsync<step?vsync:now);
        return anchor+(Math.max(0,now-anchor)/step+1)*step;
    }
    static final class Pacer {
        private volatile int rate;
        private volatile long deadline;
        boolean due(long vsync,int fps){return rate!=fps||deadline==0||vsync+500_000L>=deadline;}
        void reset(){deadline=0;rate=0;}
        void await(int fps,long vsync){
            if(fps<=0){reset();return;}
            if(rate!=fps){deadline=0;rate=fps;}
            long due=deadline,now=System.nanoTime();
            // The kernel parks the GL thread; spurious/early wake-ups sleep again.
            while(due>now){
                long remaining=due-now;
                try{Thread.sleep(remaining/1_000_000L,(int)(remaining%1_000_000L));}
                catch(InterruptedException interrupted){Thread.currentThread().interrupt();break;}
                now=System.nanoTime();
            }
            deadline=nextDeadline(due,System.nanoTime(),vsync,fps);
        }
    }
}
