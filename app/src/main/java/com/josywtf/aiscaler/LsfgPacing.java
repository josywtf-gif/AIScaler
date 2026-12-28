package com.josywtf.aiscaler;

/** Source-time output credit; bounded work and hysteresis, independent of display stalls. */
final class LsfgPacing {
    static final int MAX_PHASES=4;
    static final int ORIGINAL_QUEUE_CAPACITY=3;
    // Preallocated slots: drop the oldest pending original only on actual overflow.
    // The active pair and held original never belong to this queue.
    static final class OriginalQueue<T> {
        private final java.util.ArrayDeque<T> ready=new java.util.ArrayDeque<>(ORIGINAL_QUEUE_CAPACITY);
        private final java.util.ArrayDeque<T> free=new java.util.ArrayDeque<>(ORIGINAL_QUEUE_CAPACITY);
        void recycle(T slot){free.addLast(slot);}
        int size(){return ready.size();}
        boolean empty(){return ready.isEmpty();}
        boolean full(){return free.isEmpty();}
        T acquire(){return full()?ready.removeFirst():free.removeFirst();}
        void offer(T slot){ready.addLast(slot);}
        T take(T spare){T next=ready.removeFirst();recycle(spare);return next;}
        void clear(){while(!ready.isEmpty())recycle(ready.removeFirst());}
        T pollFree(){return free.pollFirst();}
    }
    // Establish a small look-ahead once, after history warm-up. Do not add a
    // fresh delay to every pair: subsequent output remains one phase per tick.
    static long initialLead(int fps,double period){
        long tick=FrameTiming.period(fps);
        return Math.min(70_000_000L,Math.max(2*tick+tick/2,(long)Math.ceil(period)+tick+tick/2));
    }
    // A completed pair plus a queued real frame already provides the recovery reserve.
    // Keep the existing timed prime when the worker or the next original is missing.
    static boolean primeWait(boolean needsPrime,long now,long until,boolean ready,boolean queued){
        return needsPrime&&now<until&&!(ready&&queued);
    }
    private double credit;
    private int target,slow,misses,fastSamples,slowSamples,rateTarget,requestedScale,effectiveScale;
    private int jobs,warmJobs,completed,phases,readyPhases,discarded,identical,cuts,scaleChanges,backoffs,inputMax,outputMax,capacityLimited;
    private long fenceMax,vulkanMax,jobMax,probeMax,delayMax;
    private int nativeBlits,nativeShaderCopies,sourceBlits,sourceShaderCopies;
    static boolean exactSourceCopy(boolean rendererOwned,float[] matrix){
        if(!rendererOwned||matrix==null||matrix.length!=16)return false;
        for(int i=0;i<16;i++)if(matrix[i]!=(i%5==0?1f:0f))return false;
        return true;
    }
    private String lastDrop="none";
    private boolean nativeRate;
    private long blockedUntil,baseline;
    // Average real source timestamps without snapping to a nominal FPS.
    // A rolling sum smooths quantized/compensated intervals with no per-frame sort.
    private final long[] sourceIntervals=new long[14];
    private int sourceCount,sourceIndex;
    private long sourceStamp=Long.MIN_VALUE,sourceTotal;
    void observeSource(long stamp){
        if(stamp==Long.MIN_VALUE||stamp==sourceStamp)return;
        if(sourceStamp!=Long.MIN_VALUE){
            long delta=stamp-sourceStamp;
            if(delta<=0||delta>100_000_000L){sourceCount=sourceIndex=0;sourceTotal=0;}
            else if(delta>=6_000_000L){
                if(sourceCount==sourceIntervals.length)sourceTotal-=sourceIntervals[sourceIndex];
                else sourceCount++;
                sourceIntervals[sourceIndex]=delta;sourceTotal+=delta;
                sourceIndex=(sourceIndex+1)%sourceIntervals.length;
            }
        }
        sourceStamp=stamp;
    }
    double sourcePeriod(double fallback){
        return sourceCount<3?fallback:sourceTotal/(double)sourceCount;
    }
    static boolean sceneApproved(int result){return result==0;}
    // Two fresh history submissions after a timestamp discontinuity; the cut
    // batch itself already advances native history, so one further warm pair suffices.
    static int gapWarmPairs(){return 2;}
    static int cutWarmPairs(){return 1;}
    void resetCredit(){credit=0;target=0;}
    void resetWorkload(){requestedScale=effectiveScale=slow=misses=0;blockedUntil=baseline=0;sourceCount=sourceIndex=0;sourceTotal=0;sourceStamp=Long.MIN_VALUE;resetCredit();}
    int accuracy(int requested){
        requested=FrameTiming.scale(requested);
        if(requestedScale!=requested){resetWorkload();requestedScale=effectiveScale=requested;}
        return effectiveScale;
    }
    void resetRate(){nativeRate=false;rateTarget=fastSamples=slowSamples=0;baseline=0;}
    int mask(double sourcePeriod,int fps){
        if(target!=fps){target=fps;credit=0;}
        double desired=sourcePeriod*fps/1_000_000_000.;
        if(!(desired>0.)){credit=0;return 0;}
        if(desired>MAX_PHASES+1.){capacityLimited++;desired=MAX_PHASES+1.;}
        // Retain fractional credit across pairs, including brief faster intervals.
        // Never round a source rate such as 29.99 or 33.21 to a nominal FPS.
        credit=Math.max(0.,credit+desired-1.);
        int count=Math.min(MAX_PHASES,(int)Math.floor(credit+1e-6));
        credit=Math.max(0,credit-count);
        if(credit>=1.)credit%=1.; // no burst debt when the workload cap was reached
        return count==0?0:count==1?2:count==2?5:count==3?7:15;
    }
    boolean rateBypass(double sourcePeriod,int fps,boolean fresh){
        if(rateTarget!=fps){resetRate();rateTarget=fps;}
        if(!fresh)return nativeRate;
        // Physical 59.94/60 Hz and timestamp jitter are native rate, not a
        // reason to dispatch full motion history every frame. Leave promptly
        // for real deficits; 55 Hz and all 25–45 Hz sources still interpolate.
        double ratio=sourcePeriod*fps/1_000_000_000.;
        if(nativeRate){
            if(ratio>1.015){if(++slowSamples>=3){nativeRate=false;slowSamples=0;fastSamples=0;}}
            else slowSamples=0;
        }else if(ratio<=1.005){if(++fastSamples>=8){nativeRate=true;fastSamples=0;slowSamples=0;}}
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
        if(b<=a||pass<0||pass>=MAX_PHASES||(mask&(1<<pass))==0||
            (mask&~((1<<MAX_PHASES)-1))!=0)throw new IllegalArgumentException("Invalid LSFG phase");
        // Same ordered rank/count as native phase uniforms: 1/2, thirds, quarters, fifths.
        int rank=Integer.bitCount(mask&((1<<(pass+1))-1));
        return a+(b-a)*rank/(Integer.bitCount(mask)+1);
    }
    static final int SKIP=-3,WAIT=-2,ORIGINAL=-1;
    // One batch, one phase per display tick. Allow the worker one source interval
    // to finish, without advancing B or reusing the output AHB prematurely.
    static int nextPhase(int expected,int remaining,boolean ready,boolean ordered,
                         long elapsed,int fps,double sourcePeriod,boolean newer){
        if(!ordered||expected==0||remaining==0)return ORIGINAL;
        long tick=FrameTiming.period(fps);
        // A pair normally arrives only once per source interval. A missed display
        // tick is not proof of overload: e.g. a 24 ms batch fits 30 Hz input.
        long pairBudget=Math.max(2*tick,(long)Math.ceil(sourcePeriod));
        // Reserve time to display the remaining phases after the worker finishes.
        // One queued newer original is normal, not a stale batch by itself.
        long staleBudget=Math.max(2*pairBudget+tick,pairBudget+(Integer.bitCount(expected)+1L)*tick);
        if(newer&&elapsed>staleBudget)return ORIGINAL;
        if(ready)return Integer.numberOfTrailingZeros(remaining);
        if(elapsed<pairBudget)return WAIT;
        // Bounded fallback on genuine overload; never block the GL thread.
        return Integer.bitCount(remaining)>1?SKIP:ORIGINAL;
    }
    void sourceCopy(boolean blit){if(blit)sourceBlits++;else sourceShaderCopies++;}
    void inputCopy(boolean blit){if(blit)nativeBlits++;else nativeShaderCopies++;}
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
            " lsfg_vk_wall_max_us="+vulkanMax/1000+" lsfg_probe_max_us="+probeMax/1000+" lsfg_capacity_limited="+capacityLimited+
            " lsfg_native_blits="+nativeBlits+" lsfg_native_shader_copies="+nativeShaderCopies+
            " lsfg_source_blits="+sourceBlits+" lsfg_source_shader_copies="+sourceShaderCopies;
        resetStats();return s;
    }
    void resetStats(){
        nativeBlits=nativeShaderCopies=sourceBlits=sourceShaderCopies=0;
        jobs=warmJobs=completed=phases=readyPhases=discarded=identical=cuts=scaleChanges=backoffs=inputMax=outputMax=capacityLimited=0;
        jobMax=fenceMax=vulkanMax=probeMax=delayMax=0;lastDrop="none";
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
