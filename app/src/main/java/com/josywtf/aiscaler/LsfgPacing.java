package com.josywtf.aiscaler;

/** Source-time output credit; bounded work and hysteresis, independent of display stalls. */
final class LsfgPacing {
    private double credit;
    private int target,limit=3,slow,good,fastSamples,slowSamples,rateTarget;
    private boolean nativeRate;
    private long blockedUntil,baseline;
    void resetCredit(){credit=0;target=0;}
    void resetRate(){nativeRate=false;rateTarget=fastSamples=slowSamples=0;baseline=0;}
    int mask(double sourcePeriod,int fps){
        if(target!=fps){target=fps;credit=0;}
        double desired=sourcePeriod*fps/1_000_000_000.;
        if(desired<=1.02||desired>5.){credit=0;return 0;}
        credit+=desired-1.;
        int count=Math.min(limit,Math.min(3,(int)Math.floor(credit+1e-6)));
        credit=Math.max(0,credit-count);
        if(credit>=1.)credit%=1.; // no burst debt when the workload cap was reached
        return count==0?0:count==1?2:count==2?5:7;
    }
    boolean rateBypass(double sourcePeriod,int fps,boolean fresh){
        if(rateTarget!=fps){resetRate();rateTarget=fps;}
        if(!fresh)return nativeRate;
        double ratio=sourcePeriod*fps/1_000_000_000.;
        if(nativeRate){
            if(ratio>1.17){if(++slowSamples>=3){nativeRate=false;slowSamples=0;fastSamples=0;}}
            else slowSamples=0;
        }else if(ratio<1.055){if(++fastSamples>=8){nativeRate=true;fastSamples=0;slowSamples=0;}}
        else fastSamples=0;
        return nativeRate;
    }
    void baseline(double period){if(period>=5_000_000&&period<=100_000_000)baseline=baseline==0?(long)period:(long)(baseline*.9+period*.1);}
    boolean blocked(long now){return now<blockedUntil;}
    void feedback(long cost,int fps,int mask,double sourcePeriod,long now){
        if(mask==0)return;
        long budget=FrameTiming.period(fps);
        boolean regressed=baseline>0&&sourcePeriod>baseline*1.35&&sourcePeriod>baseline*(Integer.bitCount(mask)+1)/1.15;
        if(cost>budget||regressed){
            good=0;
            if(++slow>=2){
                slow=0;credit=0;
                if(limit>1)limit--;
                else{blockedUntil=now+5_000_000_000L;baseline=0;}
            }
        }else if(cost<budget*3/4){
            slow=0;
            if(++good>=120){limit=Math.min(3,limit+1);good=0;}
        }else{slow=0;good=0;}
    }
    static boolean gap(long previous,long next){return previous!=Long.MIN_VALUE&&(next<=previous||next-previous>100_000_000L);}
    static boolean stale(long job,long newest,double period){return newest>job&&newest-job>Math.max(50_000_000.,period*2.5);}
    static boolean overBudget(long cost,int fps){return cost>FrameTiming.period(fps);}
}
