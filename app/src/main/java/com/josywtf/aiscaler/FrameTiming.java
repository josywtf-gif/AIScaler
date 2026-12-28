package com.josywtf.aiscaler;

/** Monotonic pacing driven by the display callback, never by a sleeping GL thread. */
final class FrameTiming {
    private static final long SECOND=1_000_000_000L;
    // Request a low-rate producer display only when interpolation is active at session start.
    static int sourceRefresh(int sdk,boolean generation){return sdk>=34&&generation?30:0;}
    static int target(int value){return Math.max(45,Math.min(120,value));}
    // Prefer a native 60 Hz mode, then an integer multiple for uniform cadence.
    static boolean evenRefresh(float hz,int fps){return fps>0&&hz>=fps-.5f&&Math.abs(hz-Math.round(hz/fps)*fps)<.5f;}
    // LSFG 3.1 has seven mip levels (0..6); the smallest must never be zero.
    static float flowDivisor(int width,int height,int percent){
        return Math.min(200f/scale(percent),Math.min(width,height)/64f);
    }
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
        private int rate,refresh;
        private long deadline,lastVsync=Long.MIN_VALUE;
        synchronized boolean claim(long vsync,int fps){
            if(fps<=0){reset();return false;}
            if(rate!=fps){deadline=0;rate=fps;}
            if(deadline!=0&&vsync+500_000L<deadline)return false;
            deadline=nextDeadline(deadline,vsync,vsync,fps);
            return true;
        }
        // When display callbacks already match the target (or an integer multiple),
        // never accumulate a nominal nanosecond period against the physical clock.
        synchronized boolean claim(long vsync,int fps,int displayHz){
            if(fps<=0){reset();return false;}
            if(refresh!=displayHz||rate!=fps){reset();refresh=displayHz;rate=fps;}
            if(displayHz>=fps&&displayHz%fps==0){
                long threshold=(long)((displayHz/(double)fps-.5)*period(displayHz));
                if(lastVsync!=Long.MIN_VALUE&&vsync-lastVsync<threshold)return false;
                lastVsync=vsync;return true;
            }
            return claim(vsync,fps);
        }
        synchronized void reset(){deadline=0;rate=refresh=0;lastVsync=Long.MIN_VALUE;}
    }
}
