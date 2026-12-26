package com.josywtf.aiscaler;
import java.util.ArrayDeque;
import java.util.Arrays;
import android.opengl.EGL14;
final class GpuDiagnostics {
    static final String TRACE_KEY="gpuTrace30";
    private static final String[] STAGES={"copy","luma","motion","refine","synth","output","probe","pyramid","camera","mid","capture"};
    private static final class Query {final int id,stage;final long submission;Query(int id,int stage,long submission){this.id=id;this.stage=stage;this.submission=submission;}}
    private final ArrayDeque<Query> queries=new ArrayDeque<>();
    private static final class Present {final long id,submission;final int kind;Present(long id,int kind,long submission){this.id=id;this.kind=kind;this.submission=submission;}}
    private final ArrayDeque<Present> presents=new ArrayDeque<>();private int outputKind,shownOriginal,shownSynth,shownRepeat,shownOther;
    private final long[][] times=new long[STAGES.length][256];
    private final int[] counts=new int[STAGES.length];
    private final long[] gaps=new long[256];
    private int frame,presentCount,presentInvalid,disjoint,queryDropped,presentDropped;private long lastPresent;
    private boolean enabled,sampled,timer,present,checked,traceEnabled;
    private android.opengl.EGLContext context;private android.opengl.EGLSurface surface;
    private SessionLog session;
    private long submission;
    void beginFrame(SessionLog log,long id,boolean measureOutput){
        boolean logging=log!=null,trace=logging&&DiagnosticLevel.frames(log.level);
        boolean measure=logging||measureOutput;
        outputKind=0;if(!GpuNative.AVAILABLE||!measure&&!enabled&&queries.isEmpty()&&presents.isEmpty())return;
        android.opengl.EGLContext c=EGL14.eglGetCurrentContext();android.opengl.EGLSurface s=EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW);
        if(!c.equals(context)||!s.equals(surface)||log!=session){reset();context=c;surface=s;}
        session=log;submission=id;
        if(!measure){reset();return;}
        enabled=true;traceEnabled=trace;
        if(!checked){timer=GpuNative.timerSupported();present=GpuNative.presentSupported();checked=true;}
        sampled=trace&&timer&&++frame%DiagnosticLevel.timerInterval(log.level)==0;
        for(int i=0,n=queries.size();i<n;i++){
            Query q=queries.removeFirst();long ns=GpuNative.pollTimer(q.id);
            if(ns==-1){queries.addLast(q);continue;}
            if(ns<0){disjoint++;if(trace)log.frame("kind=gpu_timer_invalid submission_id="+q.submission+" stage="+STAGES[q.stage]+" status="+ns);continue;}
            if(trace)log.frame("kind=gpu_timer submission_id="+q.submission+" stage="+STAGES[q.stage]+" duration_ns="+ns);
            int k=counts[q.stage]++;times[q.stage][k%256]=ns;
        }
        while(!presents.isEmpty()){
            long ns=GpuNative.pollPresent(presents.peekFirst().id);
            if(ns==-1){if(presents.size()<24)break;presents.removeFirst();presentDropped++;continue;}
            Present sample=presents.removeFirst();
            if(ns<=0){presentInvalid++;if(trace)log.frame("kind=present_invalid submission_id="+sample.submission+" egl_frame_id="+sample.id+" status="+ns);continue;}
            if(trace)log.frame("kind=present submission_id="+sample.submission+" egl_frame_id="+sample.id+" output_kind="+sample.kind+" present_ns="+ns+" gap_ns="+(lastPresent>0?ns-lastPresent:-1));
            if(sample.kind==1)shownOriginal++;else if(sample.kind==2)shownSynth++;else if(sample.kind==3)shownRepeat++;else shownOther++;
            if(lastPresent>0&&ns>lastPresent)gaps[presentCount++%256]=ns-lastPresent;
            if(ns>lastPresent)lastPresent=ns;
        }
    }
    boolean sampling(){return enabled&&sampled;}
    int beginPass(int stage){if(!enabled||!sampled)return 0;if(queries.size()>=64){queryDropped++;return 0;}int id=GpuNative.beginTimer();if(id!=0)queries.addLast(new Query(id,stage,submission));return id;}
    void endPass(){GpuNative.endTimer();}
    void noteOutput(int kind){outputKind=kind;}
    void endFrame(){if(!enabled||!present)return;long id=GpuNative.nextFrameId();if(id>=0){if(presents.size()>=24){presents.removeFirst();presentDropped++;}presents.addLast(new Present(id,outputKind,submission));}}
    private static long pct(long[] a,int n,double p){n=Math.min(n,a.length);if(n==0)return 0;long[] b=Arrays.copyOf(a,n);Arrays.sort(b);return b[(int)Math.ceil(p*n)-1]/1000;}
    boolean hasActualOutput(){return present&&actualOutput()>0;}
    int actualOutput(){return shownOriginal+shownSynth+shownRepeat;}
    int actualUseful(){return shownOriginal+shownSynth;}
    int actualSynth(){return shownSynth;}
    String takeStats(){
        StringBuilder b=new StringBuilder(" gpu_timer=").append(!traceEnabled?"disabled_live":timer?"sampled":"unavailable").append(" gpu_timer_disjoint=").append(disjoint).append(" gpu_timer_dropped=").append(queryDropped);
        for(int i=0;i<STAGES.length;i++){b.append(" gpu_").append(STAGES[i]).append("_n=").append(counts[i]).append(" gpu_").append(STAGES[i]).append("_p50_us=").append(pct(times[i],counts[i],.5)).append(" gpu_").append(STAGES[i]).append("_p95_us=").append(pct(times[i],counts[i],.95)).append(" gpu_").append(STAGES[i]).append("_p99_us=").append(pct(times[i],counts[i],.99)).append(" gpu_").append(STAGES[i]).append("_max_us=").append(pct(times[i],counts[i],1));counts[i]=0;}
        b.append(" actual_present=").append(!present?"unavailable":presentCount>0?"egl_timestamp":"pending").append(" present_gap_samples=").append(presentCount).append(" present_gap_p50_us=").append(pct(gaps,presentCount,.5)).append(" present_gap_p95_us=").append(pct(gaps,presentCount,.95)).append(" present_gap_p99_us=").append(pct(gaps,presentCount,.99)).append(" present_gap_max_us=").append(pct(gaps,presentCount,1)).append(" present_invalid=").append(presentInvalid).append(" present_dropped=").append(presentDropped);
        b.append(" presented_original=").append(shownOriginal).append(" presented_synth=").append(shownSynth).append(" presented_repeat=").append(shownRepeat).append(" presented_other=").append(shownOther);
        resetWindow();return b.toString();
    }
    void resetWindow(){
        Arrays.fill(counts,0);shownOriginal=shownSynth=shownRepeat=shownOther=0;
        presentCount=presentInvalid=presentDropped=disjoint=queryDropped=0;
    }
    void reset(){
        if(present&&surface!=null&&surface.equals(EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)))GpuNative.stopPresent();
        if(GpuNative.AVAILABLE&&context!=null&&context.equals(EGL14.eglGetCurrentContext()))for(Query q:queries)GpuNative.deleteTimer(q.id);queries.clear();presents.clear();Arrays.fill(counts,0);presentCount=presentInvalid=presentDropped=disjoint=queryDropped=frame=0;lastPresent=0;outputKind=shownOriginal=shownSynth=shownRepeat=shownOther=0;enabled=sampled=timer=present=checked=traceEnabled=false;context=null;surface=null;session=null;}
}
