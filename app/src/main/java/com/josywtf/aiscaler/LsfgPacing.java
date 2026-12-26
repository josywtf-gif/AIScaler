package com.josywtf.aiscaler;

import java.util.Queue;
import java.util.function.Consumer;
import java.util.function.ToLongFunction;

/** Source-time output credit; bounded work and hysteresis, independent of display stalls. */
final class LsfgPacing {
    private double credit;
    private int target,slow,misses,fastSamples,slowSamples,rateTarget,requestedScale,effectiveScale;
    private int jobs,warmJobs,completed,phases,readyPhases,discarded,identical,cuts,scaleChanges,backoffs,inputMax,outputMax;
    private long fenceMax,vulkanMax,jobMax,probeMax,delayMax;
    private String lastDrop="none";
    private boolean nativeRate;
    private long blockedUntil,baseline;
    void resetCredit(){credit=0;target=0;}
    void resetWorkload(){requestedScale=effectiveScale=slow=misses=0;blockedUntil=baseline=0;resetCredit();}
    int accuracy(int requested){
        requested=FrameTiming.scale(requested);
        if(requestedScale!=requested){resetWorkload();requestedScale=effectiveScale=requested;}
        return effectiveScale;
    }
    void resetRate(){nativeRate=false;rateTarget=fastSamples=slowSamples=0;baseline=0;}
    int mask(double sourcePeriod,int fps){
        if(target!=fps){target=fps;credit=0;}
        double desired=sourcePeriod*fps/1_000_000_000.;
        if(desired<=1.||desired>5.){credit=0;return 0;}
        // Suppress 0/2 phase oscillation around integer cadence (e.g. 30 -> 60).
        double integer=Math.rint(desired);
        if(integer>=2&&Math.abs(desired-integer)<=.025)desired=integer;
        credit+=desired-1.;
        int count=Math.min(3,(int)Math.floor(credit+1e-6));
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
    // A source pair has more time than a single output refresh. Slow work is
    // feedback, not by itself a reason to discard a completed, ordered phase.
    static long workBudget(int fps,double sourcePeriod){
        return Math.max(FrameTiming.period(fps),(long)(sourcePeriod*.75));
    }
    void feedback(long cost,int fps,int mask,double sourcePeriod,long now,boolean missed){
        if(mask==0)return;
        boolean regressed=baseline>0&&sourcePeriod>baseline*1.35&&sourcePeriod>baseline*(Integer.bitCount(mask)+1)/1.15;
        // Scale-dependent native pipelines cannot be swapped safely in gameplay.
        // Observe overload but do not reset history, downgrade or disable FG.
        slow=cost>workBudget(fps,sourcePeriod)||regressed?slow+1:Math.max(0,slow-1);
        misses=missed?misses+1:Math.max(0,misses-1);
    }
    static long phaseStamp(long a,long b,int mask,int pass){
        if(b<=a||pass<0||pass>2||(mask&(1<<pass))==0)throw new IllegalArgumentException("Invalid LSFG phase");
        // Native resource uniforms: midpoint, thirds (mask 5), or quarters (mask 7).
        return a+(b-a)*(mask==5?(pass==0?1:2):pass+1)/(mask==5?3:4);
    }
    static long playoutDelay(double sourcePeriod,int fps){
        long tick=FrameTiming.period(fps);
        // Budget capture age, pair execution, phase lead and the next refresh.
        return Math.max(tick*3,Math.min(120_000_000L,2*(long)sourcePeriod+2*tick));
    }
    static long playoutDeadline(long now,long delay,int fps){
        return now-delay+FrameTiming.period(fps)/2;
    }
    static long catchupDeadline(long now,long delay,int fps){return now-delay-2*FrameTiming.period(fps);}
    static <T> T pollReady(Queue<T> ordered,long due,long hardDue,ToLongFunction<T> pts,Consumer<T> discard){
        T head=ordered.peek();
        if(head==null||pts.applyAsLong(head)>due)return null;
        T next=ordered.remove();
        while(pts.applyAsLong(next)<hardDue&&!ordered.isEmpty()&&pts.applyAsLong(ordered.peek())<=due){
            discard.accept(next);next=ordered.remove();
        }
        return next;
    }
    void readyPhase(){readyPhases++;}
    void queueDepth(int in,int out,long delay){inputMax=Math.max(inputMax,in);outputMax=Math.max(outputMax,out);delayMax=Math.max(delayMax,delay);}
    void submitted(int mask){jobs++;if(mask==0)warmJobs++;}
    void completed(long total,long fence,long vk){
        completed++;jobMax=Math.max(jobMax,total);fenceMax=Math.max(fenceMax,fence);vulkanMax=Math.max(vulkanMax,vk);
    }
    void probe(long elapsed){probeMax=Math.max(probeMax,elapsed);}
    void identity(){identical++;}
    void cut(){cuts++;}
    void presented(){phases++;}
    void discard(String why){discarded++;lastDrop=why;}
    String takeStats(){
        String s=" lsfg_jobs="+jobs+" lsfg_history_jobs="+warmJobs+" lsfg_completed="+completed+
            " lsfg_phases="+phases+" lsfg_ready_phases="+readyPhases+" lsfg_discarded="+discarded+" lsfg_last_drop="+lastDrop+
            " lsfg_input_queue_max="+inputMax+" lsfg_output_queue_max="+outputMax+" lsfg_playout_delay_us="+delayMax/1000+
            " lsfg_identity="+identical+" lsfg_scene_cuts="+cuts+" lsfg_scale="+effectiveScale+
            " lsfg_scale_changes="+scaleChanges+" lsfg_backoffs="+backoffs+
            " lsfg_job_max_us="+jobMax/1000+" lsfg_fence_max_us="+fenceMax/1000+
            " lsfg_vk_wall_max_us="+vulkanMax/1000+" lsfg_probe_max_us="+probeMax/1000;
        jobs=warmJobs=completed=phases=readyPhases=discarded=identical=cuts=scaleChanges=backoffs=inputMax=outputMax=0;
        jobMax=fenceMax=vulkanMax=probeMax=delayMax=0;lastDrop="none";return s;
    }
    static boolean gap(long previous,long next){return previous!=Long.MIN_VALUE&&(next<=previous||next-previous>100_000_000L);}
    static boolean stale(long job,long newest,double period){return newest>job&&newest-job>Math.max(50_000_000.,period*2.5);}
    static boolean followsOriginal(long pairStartId,long previous){return pairStartId>=0&&previous==pairStartId;}
    static boolean canPresent(long jobId,long previous,long jobStamp,long newest,double period,int jobFps,int fps){
        return jobId>previous&&jobFps==fps&&!stale(jobStamp,newest,period);
    }
    static boolean probeMissed(long elapsed,long jobId,long newestId,int fps,double period){
        return newestId>jobId&&elapsed>=Math.max(FrameTiming.period(fps),period);
    }
    static boolean tooLate(long elapsed,int fps,double period){return elapsed>Math.max(FrameTiming.period(fps)*2,period*1.5);}
}
