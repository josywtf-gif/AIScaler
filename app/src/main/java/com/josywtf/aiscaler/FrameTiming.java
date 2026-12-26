package com.josywtf.aiscaler;

/** Monotonic pacing driven by the display callback, never by a sleeping GL thread. */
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
        private int rate;
        private long deadline;
        synchronized boolean claim(long vsync,int fps){
            if(fps<=0){reset();return false;}
            if(rate!=fps){deadline=0;rate=fps;}
            if(deadline!=0&&vsync+500_000L<deadline)return false;
            deadline=nextDeadline(deadline,vsync,vsync,fps);
            return true;
        }
        synchronized void reset(){deadline=0;rate=0;}
    }
}
