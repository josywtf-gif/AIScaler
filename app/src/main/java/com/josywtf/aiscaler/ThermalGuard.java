package com.josywtf.aiscaler;

/** Hysteresis for Android thermal status and nonblocking sampled GPU execution time. */
final class ThermalGuard {
    private int temperature,gpu,over,good;
    private long coolSince=-1,gpuCoolSince=-1;
    int level(){return Math.max(temperature,gpu);}
    boolean bypass(){return level()>=2;}
    int accuracy(int requested){return level()==0?FrameTiming.scale(requested):Math.max(20,Math.round(FrameTiming.scale(requested)*.8f));}
    // Compare the queued owner's effective resolution, not the raw UI setting.
    boolean canPrepare(int requested,int activeAccuracy){return !bypass()&&accuracy(requested)==activeAccuracy;}
    void observeTemperature(int status,long now){
        if(status>=3){temperature=2;coolSince=-1;}
        else if(status>=2){if(temperature<1)temperature=1;coolSince=-1;}
        else if(temperature>0){if(coolSince<0)coolSince=now;if(now-coolSince>=15000){temperature--;coolSince=now;}}
    }
    void observeGpu(long ns,long budget,long now){
        if(budget<=0||ns<0)return;
        if(ns>budget){good=0;gpuCoolSince=-1;if(++over>=3){gpu=2;over=0;}}
        else if(ns<budget*3/4){over=0;if(gpu>0){if(gpuCoolSince<0)gpuCoolSince=now;if(++good>=6&&now-gpuCoolSince>=5000){gpu--;good=0;gpuCoolSince=now;}}}
        else {over=good=0;gpuCoolSince=-1;}
    }
}
