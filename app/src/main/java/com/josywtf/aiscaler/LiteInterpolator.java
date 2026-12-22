package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES30;
import android.opengl.GLES31;
import android.opengl.GLES11Ext;
import java.nio.*;

// Pair-only GPU engine. Four original surfaces, two coarse and two fine flow
// targets. No history, global brightness switch, readback or full GPU wait.
final class LiteInterpolator {
    private static final int N=AIFrameGen.RING,PYRAMID=2*N,CAMERA=3*N,COARSE=CAMERA+1,MID=COARSE+2,FINE=MID+1,SYNTH=FINE+6,IDENTITY=SYNTH+1,TOTAL=IDENTITY+1;
    private static final String V="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    private static final String V300="#version 300 es\nin vec2 aPos;in vec2 aUV;out highp vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    private static final String COPY="#extension GL_OES_EGL_image_external : require\nprecision highp float;varying vec2 vUV;uniform highp samplerExternalOES image;uniform mat4 uMatrix;void main(){gl_FragColor=vec4(texture2D(image,(uMatrix*vec4(vUV,0.,1.)).xy).rgb,1.);}";
    private static final String HOLD_COPY="precision highp float;varying vec2 vUV;uniform highp sampler2D image;void main(){gl_FragColor=texture2D(image,vUV);}";
    private final int[] textures=new int[TOTAL],fbos=new int[TOTAL];
    private final long[] stamps=new long[N],lumaStamps=new long[N];
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final int w,h,lw,lh,pw,ph,cw,ch,mw,mh,fw,fh;private final float flowScale,flowStepX,flowStepY;private final boolean rgbaInput,simple;
    private Program copy,luma,pyramid,camera,motion,mid,refine,synth,holdCopy,probeProgram;
    private boolean computeSynthesis;
    private int preparedHits,preparedMisses,historyCandidates,prepReady,prepPending,budgetFallbacks;
    private float detail=AIFrameGen.PAIR_DETAIL;
    void budget(boolean ready,boolean late){
        if(ready)prepReady++;else prepPending++;
        detail=AIFrameGen.detailBudget(detail,!ready||late,Math.min(w,h));
    }
    private String queueStats(){
        int queued=0;
        for(int k=0;k<frames;k++)if(stamps[(current+N-k)%N]>lastTime)queued++;
        String stats=" queue_ahead="+queued+" queue_lag_us="+(frames==0||lastTime==Long.MIN_VALUE?-1:(stamps[current]-lastTime)/1000)+
            " flow_detail_permille="+Math.round(1000*detail)+" flow_history_pairs="+historyCandidates+
            " prep_ready_ticks="+prepReady+" prep_pending_ticks="+prepPending;
        historyCandidates=prepReady=prepPending=0;
        return stats;
    }
    private int current=-1,frames,selectedA,selectedB,shownTexture=-1;private int ringExchanges,ringCopies,holdExchanges,identityMissRun;private int drawTargetTexture;
    private final long[] cacheA={Long.MIN_VALUE,Long.MIN_VALUE,Long.MIN_VALUE},cacheB={Long.MIN_VALUE,Long.MIN_VALUE,Long.MIN_VALUE};private final boolean[] cacheUrgent=new boolean[3];private int urgentHits,urgentBuilds;private int flowSlot,replaceFlow;private GpuDiagnostics diagnostics;private FrameIntegrity trace;private long flowA=Long.MIN_VALUE,flowB=Long.MIN_VALUE,synthA=Long.MIN_VALUE,synthB=Long.MIN_VALUE;
    private long lastTime=Long.MIN_VALUE,lastA=Long.MIN_VALUE,lastB=Long.MIN_VALUE,selectedTime;
    private float lastPhase=-1f,synthPhase=-1f,selectedPhase;
    private boolean changed,heldSelection,sameOutput,shownGenerated,synthFallback;private long lastGap,lastRenderedOriginal=Long.MIN_VALUE;
    private Program identityProgram;private boolean identityFailed;private int identityCooldown,identityChecks,identityMatches,staticPairs;
    private final int[] identityQueries=new int[N],identityResult=new int[1];
    private final long[] identityPrevious=new long[N],equalPrevious=new long[N];
    private final OriginalCadence.Choice nextChoice=new OriginalCadence.Choice();private int precomputed;
    private int skipped,dropped,flowBuilds,flowHits,synthBuilds,synthHits,lumaBuilds,holds,nearEndpoints,midpoints;private long rejectGapMax,phaseErrorMax;private int eagerFlows,flowLate,precomputeNoPair,precomputeCached,duplicateHolds,prepTooFew,prepOriginal,prepPast;private final int[] prepReasons=new int[6];private long selectedTarget;private long phaseMin=Long.MAX_VALUE,phaseMax;private final int[] skipReasons=new int[6];
    private final OriginalCadence.Choice choice=new OriginalCadence.Choice();
    // A small async diagnostic readback only while session logging is enabled.
    // Never wait on a fence; skip a sample rather than stalling the renderer.
    private static final int PW=32,PH=24,PB=PW*PH*4;
    private static final String PROBE="precision highp float;varying vec2 vUV;uniform highp sampler2D image,a,b;uniform float generated;uniform vec2 sourceSize;"+
        // Reserve the low bit of each diagnostic luma byte for green/magenta bias.
        "float y(vec3 c){float tint=abs(c.g-.5*(c.r+c.b));"+
        "return (2.*floor(dot(c,vec3(.2126,.7152,.0722))*127.+.5)+step(.25,tint))/255.;}"+
        "void main(){vec2 uv=(floor(vUV*sourceSize)+.5)/sourceSize;vec4 c=texture2D(image,uv);float l=y(c.rgb);"+
        "gl_FragColor=vec4(l,c.a*generated,y(texture2D(a,uv).rgb),y(texture2D(b,uv).rgb));}";
    private final int[] probePbo=new int[3],probeTex=new int[1],probeFbo=new int[1];
    private final long[] probeFence=new long[3],probeId=new long[3];private final boolean[] probeSynth=new boolean[3];private final float[] probePhase=new float[3];
    private final byte[] probeBytes=new byte[PB];
    private int tintA,tintB,tintFg,tintNew,brightNew;
    private long probeInterval=AutoArtifact.PROBE_INTERVAL;
    private SessionLog probeSession;
    private long lastProbeSubmission=-1;
    boolean sampledContent(long id){return lastProbeSubmission==id;}
    private final byte[] prevLuma=new byte[PW*PH];private long probeSerial,prevSerial=-1,nextProbeNs,probeCpuMax;
    private final long[] probeAt=new long[3],probeA=new long[3],probeB=new long[3];
    private long shownRawA,shownRawB,bandA,bandB;
    private static final int BAND_WIDTH=8;
    private int probeOverruns,bandColumn,bandRow=-1,bandScore,bandDeltaA,bandDeltaB,bandDeltaFg,bandPhase;
    private long probeSampleAt;private int probeWorstReject,probeWorstPhase;
    private int probeSamples,probePairs,probeUnique,probeDrops,probeGenerated,probeNear,probeMoving,probeWarped,probeConfidence,probeWeight,probeStepCount;
    private final int[] probeReasons=new int[8];private double prevStep=-1,probeStepError;
    private boolean probeFailed;private int probeMovingFrames,probeMovingNear;private double probePhaseError;
    private void initProbe(){
        probeProgram=new Program(PROBE);GLES20.glGenTextures(1,probeTex,0);GLES20.glGenFramebuffers(1,probeFbo,0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,probeTex[0]);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,PW,PH,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,probeFbo[0]);GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,probeTex[0],0);
        if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("FG probe framebuffer");
        android.opengl.GLES30.glGenBuffers(probePbo.length,probePbo,0);
        for(int id:probePbo){android.opengl.GLES30.glBindBuffer(android.opengl.GLES30.GL_PIXEL_PACK_BUFFER,id);android.opengl.GLES30.glBufferData(android.opengl.GLES30.GL_PIXEL_PACK_BUFFER,PB,null,android.opengl.GLES30.GL_STREAM_READ);}
        check("probe init");
    }
    private void consumeProbe(java.nio.ByteBuffer data,int i){
        int warpedBefore=probeWarped,changedPixels=0,total=0,da=0,db=0,moving=0,movingA=0,movingB=0;boolean adjacent=prevSerial+1==probeId[i]&&prevSerial>=0;
        // Compare corresponding local edges before averaging. Opposite changes
        // in adjacent columns must not cancel. Probe rows arrive bottom-up.
        data.get(probeBytes);
        if(probeSession!=null){
            AutoArtifact.Metrics m=AutoArtifact.probe(probeBytes,PW,PH,probeSynth[i]);
            String details=" submission_id="+probeId[i]+" sample_ns="+probeAt[i]+" result_ns="+System.nanoTime()+
                " a_ns="+probeA[i]+" b_ns="+probeB[i]+" phase_permille="+Math.round(probePhase[i]*1000)+
                " generated="+probeSynth[i]+" grid="+PW+"x"+PH+" candidates="+AutoArtifact.label(m.flags)+m.fields();
            probeSession.event("AUTO_PROBE"+details);
            probeSession.evidence("PROBE_GRID","layout=output_luma_tint,synth_meta,a_luma_tint,b_luma_tint origin=bottom_left"+details,probeBytes.clone());
            if(m.flags!=0){
                probeSession.event("AUTO_ARTIFACT stage=synth confidence=suspected"+details);
                if(trace!=null)trace.request(System.nanoTime());
            }
        }
        int dA=0,dB=0,dFg=0;
        for(int p=0;p<PW*PH;p++){
            int y=probeBytes[p*4]&255,meta=probeBytes[p*4+1]&255,a=probeBytes[p*4+2]&255,b=probeBytes[p*4+3]&255;
            tintA+=a&1;tintB+=b&1;tintFg+=y&1;
            if((y&1)!=0&&((a|b)&1)==0)tintNew++;
            a&=254;b&=254;y&=254;
            if(y>=240&&y-Math.max(a,b)>=48)brightNew++;
            int x=Math.abs(y-a),z=Math.abs(y-b);
            if(p>=PW&&probeSynth[i]){
                int above=(p-PW)*4;
                dA+=Math.abs(a-(probeBytes[above+2]&254));
                dB+=Math.abs(b-(probeBytes[above+3]&254));
                dFg+=Math.abs(y-(probeBytes[above]&254));
                if((p+1)%BAND_WIDTH==0){
                    // Prefer a boundary amplified by motion over a strong edge already in both inputs.
                    int input=Math.max(dA,dB);
                    int score=Math.max(0,dFg-input)*(255*BAND_WIDTH+1)+Math.max(input,dFg);
                    if(bandRow<0||score>bandScore){
                        bandScore=score;bandRow=PH-p/PW;bandColumn=p%PW+1-BAND_WIDTH;
                        bandPhase=Math.round(probePhase[i]*1000);bandA=probeA[i];bandB=probeB[i];
                        bandDeltaA=dA/BAND_WIDTH;bandDeltaB=dB/BAND_WIDTH;bandDeltaFg=dFg/BAND_WIDTH;
                    }
                    dA=dB=dFg=0;
                }
            }
            if(adjacent){int d=Math.abs(y-(prevLuma[p]&255));total+=d;if(d>=3)changedPixels++;}
            prevLuma[p]=(byte)y;
            if(probeSynth[i]){da+=x;db+=z;if(x+z>=6){moving++;movingA+=x;movingB+=z;probeMoving++;probeConfidence+=(meta>>3)&3;probeWeight+=meta&7;probeReasons[meta>>5]++;if((meta&7)>=4)probeWarped++;}}
        }
        probeSamples++;
        if(probeSynth[i]){probeGenerated++;if(Math.min(da,db)<PW*PH*2)probeNear++;
            if(moving>=PW*PH/50&&movingA+movingB>0){probeMovingFrames++;
                int rejected=(moving-(probeWarped-warpedBefore))*1000/moving;
                if(probeSampleAt==0||rejected>probeWorstReject){probeWorstReject=rejected;probeWorstPhase=Math.round(probePhase[i]*1000);probeSampleAt=probeAt[i];}
                double fraction=movingA/(double)(movingA+movingB);probePhaseError+=Math.abs(fraction-probePhase[i]);if(Math.min(fraction,1.-fraction)<.15&&probePhase[i]>.2f&&probePhase[i]<.8f)probeMovingNear++;}}
        if(adjacent){probePairs++;if(changedPixels>=Math.max(1,PW*PH/100))probeUnique++;
            double step=total/(double)(PW*PH);
            if(prevStep>=0&&step+prevStep>=2.){probeStepError+=Math.abs(step-prevStep)/(step+prevStep);probeStepCount++;}
            prevStep=step;
        }else prevStep=-1;
        prevSerial=probeId[i];
    }
    private void pollProbe(){
        for(int k=0;k<probeFence.length;k++){
            int i=-1;for(int j=0;j<probeFence.length;j++)if(probeFence[j]!=0&&(i<0||probeId[j]<probeId[i]))i=j;
            if(i<0)return;
            int state=android.opengl.GLES30.glClientWaitSync(probeFence[i],0,0);
            if(state==android.opengl.GLES30.GL_TIMEOUT_EXPIRED)return;
            android.opengl.GLES30.glDeleteSync(probeFence[i]);probeFence[i]=0;
            if(state==android.opengl.GLES30.GL_WAIT_FAILED){probeDrops++;continue;}
            android.opengl.GLES30.glBindBuffer(android.opengl.GLES30.GL_PIXEL_PACK_BUFFER,probePbo[i]);
            java.nio.Buffer mapped=android.opengl.GLES30.glMapBufferRange(android.opengl.GLES30.GL_PIXEL_PACK_BUFFER,0,PB,android.opengl.GLES30.GL_MAP_READ_BIT);
            if(mapped instanceof java.nio.ByteBuffer){try{consumeProbe((java.nio.ByteBuffer)mapped,i);}finally{android.opengl.GLES30.glUnmapBuffer(android.opengl.GLES30.GL_PIXEL_PACK_BUFFER);}}
            else{if(mapped!=null)android.opengl.GLES30.glUnmapBuffer(android.opengl.GLES30.GL_PIXEL_PACK_BUFFER);probeDrops++;}
        }
    }
    void warmProbe(){
        if(probeProgram!=null||probeFailed)return;
        try{initProbe();}
        catch(RuntimeException|LinkageError failure){probeFailed=true;probeDrops++;GLES20.glGetError();}
        finally{GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    // Poll fences even on frames that have no spare sampling budget.
    // Submission IDs count every draw, so skipped samples are never adjacent.
    private long followUp=-1;
    void sampleContent(SessionLog session,boolean eligible,float phase,long submission){
        boolean enabled=session!=null&&DiagnosticLevel.pixels(session.level);
        if(probeSession!=(enabled?session:null)){
            if(probeSession!=null){releaseProbe();probeFailed=false;}
            probeSession=enabled?session:null;
            prevSerial=followUp=-1;prevStep=-1;nextProbeNs=0;probeInterval=AutoArtifact.PROBE_INTERVAL;
        }
        probeSerial=submission;
        if(!enabled){
            if(probeProgram!=null)releaseProbe();
            prevSerial=followUp=-1;prevStep=-1;nextProbeNs=0;return;
        }
        if(probeProgram==null&&!probeFailed)warmProbe();
        if(probeProgram==null||probeFailed||shownTexture<0){prevSerial=-1;prevStep=-1;return;}
        // Sparse diagnostics only. A gap between samples is never an adjacent frame.
        long started=System.nanoTime();
        boolean pending=probeFence[0]!=0||probeFence[1]!=0||probeFence[2]!=0;
        boolean second=followUp==submission;
        boolean due=eligible&&(second||(shownGenerated&&!heldSelection&&started>=nextProbeNs));
        if(!pending&&!due)return;
        try{
            if(pending)pollProbe();
            if(!due)return;
            if(second)followUp=-1;
            else{nextProbeNs=started+probeInterval;followUp=submission+1;}
            int i=-1;for(int j=0;j<probeFence.length;j++)if(probeFence[j]==0){i=j;break;}
            if(i<0){probeDrops++;return;}
            boolean generated=!heldSelection&&phase>0f&&selectedA!=selectedB&&shownTexture==textures[SYNTH];
            drawTargetTexture=probeTex[0];GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,probeFbo[0]);GLES20.glViewport(0,0,PW,PH);GLES20.glUseProgram(probeProgram.id);
            // Read the exact texel centre so metadata bytes stay intact without
            // changing the filtering of any texture used for presentation.
            bind(probeProgram,"image",0,shownTexture);
            bind(probeProgram,"a",1,generated?textures[selectedA]:shownTexture);bind(probeProgram,"b",2,generated?textures[selectedB]:shownTexture);
            GLES20.glUniform2f(probeProgram.u("sourceSize"),w,h);
            GLES20.glUniform1f(probeProgram.u("generated"),generated?1f:0f);draw(probeProgram);
            probeAt[i]=started;probeA[i]=shownRawA;probeB[i]=shownRawB;
            android.opengl.GLES30.glBindBuffer(android.opengl.GLES30.GL_PIXEL_PACK_BUFFER,probePbo[i]);
            android.opengl.GLES30.glReadPixels(0,0,PW,PH,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,0);
            probeId[i]=probeSerial;probeSynth[i]=generated;probePhase[i]=phase;probeFence[i]=android.opengl.GLES30.glFenceSync(android.opengl.GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
            if(probeFence[i]==0){probeFailed=true;probeDrops++;}
            check("content probe");
            if(probeFence[i]!=0)lastProbeSubmission=submission;
        }catch(RuntimeException|LinkageError failure){probeFailed=true;probeDrops++;GLES20.glGetError();}
        finally{android.opengl.GLES30.glBindBuffer(android.opengl.GLES30.GL_PIXEL_PACK_BUFFER,0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            long cost=System.nanoTime()-started;probeCpuMax=Math.max(probeCpuMax,cost);
            // Readback cost is device dependent. Back off without silencing the log.
            if(cost>2_000_000L&&!probeFailed){
                probeOverruns++;followUp=-1;
                probeInterval=Math.min(8_000_000_000L,probeInterval*4);
                nextProbeNs=started+probeInterval;
            }
        }
    }
    String takeContentStats(long elapsed,int displaySlots){
        String s=" content_probe="+(probeFailed?"unavailable":probeProgram==null?"inactive":"async")
            + " probe_overruns="+probeOverruns+" probe_cpu_max_us="+probeCpuMax/1000+" probe_sample_age_ms="+(probeSampleAt==0?-1:(System.nanoTime()-probeSampleAt)/1_000_000L)+" probe_reject_max_permille="+probeWorstReject+" probe_phase_permille="+probeWorstPhase
            +(bandRow<0?" band_row=-1":" band_row="+bandRow+" band_rows="+PH+" band_x="+bandColumn+" band_width="+BAND_WIDTH+" band_cols="+PW+" band_dy_a="+bandDeltaA+" band_dy_b="+bandDeltaB+" band_dy_fg="+bandDeltaFg
                    +" band_a_pts_us="+bandA/1000+" band_b_pts_us="+bandB/1000+" band_phase_permille="+bandPhase)
            +" probe_interval_ms="+probeInterval/1_000_000L+" probe_pixels="+(probeSamples*PW*PH)
            +" tint_a="+tintA+" tint_b="+tintB+" tint_fg="+tintFg+" tint_fg_only="+tintNew+" bright_fg_only="+brightNew
            +" content_samples="+probeSamples+" content_adjacent_pairs="+probePairs+" content_probe_drops="+probeDrops
            +" unique_output_fps_est="+(probePairs==0?-1:Math.round(probeUnique*(displaySlots*1000f/Math.max(1,elapsed))/probePairs))
            +" content_changed_permille="+(probePairs==0?-1:probeUnique*1000/probePairs)
            +" synth_content_samples="+probeGenerated+" synth_near_endpoint="+probeNear
            +" synth_moving_samples="+probeMovingFrames+" synth_moving_near_endpoint="+probeMovingNear
            +" synth_motion_phase_proxy_error_permille="+(probeMovingFrames==0?-1:Math.round(probePhaseError*1000/probeMovingFrames))
            +" motion_sample_pixels="+probeMoving+" motion_confidence_permille="+(probeMoving==0?-1:(int)(probeConfidence*1000L/(3L*probeMoving)))
            +" warp_coverage_permille="+(probeMoving==0?-1:(int)(probeWarped*1000L/probeMoving))
            +" fallback_weight_permille="+(probeMoving==0?-1:1000-(int)(probeWeight*1000L/(7L*probeMoving)))
            +" motion_step_proxy_permille="+(probeStepCount==0?-1:Math.round(probeStepError*1000/probeStepCount))
            +" flow_diag_layout=2 flow_pyramid=16_4_1 flow_camera=local_candidate flow_scale="+flowScale
            +" warp_both_pixels="+probeReasons[0]+" warp_forward_only_pixels="+probeReasons[1]+" warp_backward_only_pixels="+probeReasons[2]
            +" reject_flow_pixels="+probeReasons[3]+" reject_geometry_pixels="+probeReasons[4]+" reject_photo_pixels="+probeReasons[5]
            +" reject_evidence_pixels="+probeReasons[6]+" reject_visibility_pixels="+probeReasons[7];
        tintA=tintB=tintFg=tintNew=brightNew=0;
        probeCpuMax=0;bandRow=-1;bandScore=0;
        probeSampleAt=0;probeWorstReject=probeWorstPhase=0;java.util.Arrays.fill(probeReasons,0);
        probeSamples=probePairs=probeUnique=probeDrops=probeGenerated=probeNear=probeMoving=probeWarped=probeConfidence=probeWeight=probeStepCount=0;probeStepError=0;probeMovingFrames=probeMovingNear=0;probePhaseError=0;return s;
    }
    private void releaseProbe(){
        if(probeProgram==null)return;
        for(int i=0;i<probeFence.length;i++)if(probeFence[i]!=0){android.opengl.GLES30.glDeleteSync(probeFence[i]);probeFence[i]=0;}
        android.opengl.GLES30.glDeleteBuffers(probePbo.length,probePbo,0);GLES20.glDeleteTextures(1,probeTex,0);GLES20.glDeleteFramebuffers(1,probeFbo,0);probeProgram.delete();probeProgram=null;
    }
    private static final class Program {
        final int id,pos,uv;final java.util.HashMap<String,Integer> uniforms=new java.util.HashMap<>();
        Program(String f){this(f,false);}
        Program(String f,boolean compute){id=compute?GameRenderer.linkCompute(f):GameRenderer.link(f.startsWith("#version 300 es")?V300:V,f);pos=compute?-1:GLES20.glGetAttribLocation(id,"aPos");uv=compute?-1:GLES20.glGetAttribLocation(id,"aUV");}
        int u(String name){Integer v=uniforms.get(name);if(v==null){v=GLES20.glGetUniformLocation(id,name);uniforms.put(name,v);}return v;}
        void delete(){GLES20.glDeleteProgram(id);}
    }
    LiteInterpolator(int width,int height,boolean rgbaInput,boolean simple){
        this.rgbaInput=rgbaInput;this.simple=simple;
        w=width;h=height;lw=div(w,AIFrameGen.LUMA_DIVISOR);lh=div(h,AIFrameGen.LUMA_DIVISOR);pw=div(lw,4);ph=div(lh,4);
        // Match search radius and block footprint in normalized screen space.
        flowScale=Math.max(1f,Math.min(3f,Math.min(w,h)/720f));flowStepX=flowScale/lw;flowStepY=flowScale/lh;
        int coarse=Math.max(1,Math.round(AIFrameGen.COARSE_BLOCK*flowScale)),fine=Math.max(1,Math.round(AIFrameGen.FINE_BLOCK*flowScale));
        mw=div(w,coarse);mh=div(h,coarse);cw=div(w,coarse*2);ch=div(h,coarse*2);fw=div(w,fine);fh=div(h,fine);
        quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
        reset();
        try{
            String version=GLES20.glGetString(GLES20.GL_VERSION);
            boolean es3=version!=null&&version.startsWith("OpenGL ES 3");
            if(es3&&!simple){int[] minor=new int[1];GLES30.glGetIntegerv(GLES30.GL_MINOR_VERSION,minor,0);computeSynthesis=minor[0]>=1;}
            copy=new Program(rgbaInput?(es3?AIFrameGen.RGBA_COPY_ES3:RgbaCapture.sampler2D(COPY)):COPY);if(!simple){luma=new Program(AIFrameGen.motionShader(AIFrameGen.LUMA,es3));pyramid=new Program(AIFrameGen.motionShader(lw==pw*4&&lh==ph*4?AIFrameGen.PYRAMID_FAST:AIFrameGen.PYRAMID,es3));camera=new Program(AIFrameGen.motionShader(AIFrameGen.CAMERA,es3));motion=new Program(AIFrameGen.motionShader(AIFrameGen.MOTION,es3));mid=new Program(AIFrameGen.motionShader(AIFrameGen.MID,es3));
            refine=new Program(AIFrameGen.motionShader(AIFrameGen.REFINE,es3));}synth=new Program(simple?AIFrameGen.SIMPLE_SYNTH:computeSynthesis?AIFrameGen.computeSynthesis():AIFrameGen.motionShader(AIFrameGen.SYNTH,es3),computeSynthesis);holdCopy=new Program(HOLD_COPY);
            GLES20.glGenTextures(TOTAL,textures,0);GLES20.glGenFramebuffers(TOTAL,fbos,0);
            for(int i=0;i<TOTAL;i++){
                // Blend uses only the isolated original ring and synthesis target.
                if((simple&&i>=N&&i<SYNTH)||(i==IDENTITY&&(simple||!es3)))continue;
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,textures[i]);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
                int tw,th;
                if(i<N||i>=SYNTH){tw=w;th=h;}else if(i<PYRAMID){tw=lw;th=lh;}else if(i<CAMERA){tw=pw;th=ph;}
                else if(i==CAMERA){tw=th=1;}else if(i<MID){tw=cw;th=ch;}else if(i==MID){tw=mw;th=mh;}else{tw=fw;th=fh;}
                if(i>=CAMERA&&i<FINE){GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);}
                // Use ordinary RGBA8 storage for every FG pass on ES3; ES2 uses RGBA.
                // Keep capture-owned textures out of these framebuffer attachments.
                // Ring and synthesis allocations can exchange ownership, so both
                // must have immutable storage for imageStore on GLES 3.1+.
                if(computeSynthesis&&(i<N||i==SYNTH))GLES30.glTexStorage2D(GLES20.GL_TEXTURE_2D,1,GLES30.GL_RGBA8,tw,th);
                else GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,i==IDENTITY?GLES30.GL_R8:es3?GLES30.GL_RGBA8:GLES20.GL_RGBA,tw,th,0,i==IDENTITY?GLES30.GL_RED:GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbos[i]);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,textures[i],0);
                int status=GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER);
                if(status!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("Pair FG framebuffer "+i);
            }
            check("init");
            // Optional motion-path optimization; Blend must not issue identity queries.
            if(es3&&!simple)try{identityProgram=new Program(FrameIdentity.FRAGMENT);check("identity init");}
            catch(RuntimeException|LinkageError failure){disableIdentity();}
        }catch(RuntimeException e){release();throw e;}finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    private static int div(int x,int d){return Math.max(1,(x+d-1)/d);}
    void reset(){clearIdentity();prevSerial=followUp=-1;prevStep=-1;current=-1;frames=0;shownTexture=-1;lastTime=lastA=lastB=flowA=flowB=synthA=synthB=Long.MIN_VALUE;lastPhase=synthPhase=-1f;java.util.Arrays.fill(cacheA,Long.MIN_VALUE);java.util.Arrays.fill(cacheB,Long.MIN_VALUE);flowSlot=replaceFlow=0;skipped=dropped=0;java.util.Arrays.fill(skipReasons,0);changed=heldSelection=sameOutput=shownGenerated=false;lastRenderedOriginal=Long.MIN_VALUE;lastGap=0;java.util.Arrays.fill(lumaStamps,Long.MIN_VALUE);}
    void capture(int external,float[] matrix,long rawTimestamp,boolean checkIdentity,RgbaCapture capture,FrameIntegrity trace){
        pollIdentity();int previous=current;
        int next=(current+1)%N;discardIdentity(next);
        if(frames==N&&stamps[next]>lastTime&&lastTime!=Long.MIN_VALUE)dropped++;
        try{
            // Retain a displayed original before its ring slot is overwritten.
            // Reuse the synthesis target, which is not the displayed texture here.
            if(shownTexture==textures[next]){
                int t=textures[SYNTH];textures[SYNTH]=textures[next];textures[next]=t;
                int f=fbos[SYNTH];fbos[SYNTH]=fbos[next];fbos[next]=f;holdExchanges++;
                synthA=synthB=Long.MIN_VALUE;synthPhase=-1f;
            }
            // Capture owns its shared upload texture until sealSource's renderer fence.
            // Copy once into our own ring; never hand an attached FG texture to the uploader.
            if(external==0||external==textures[next])throw new IllegalStateException("FG capture texture alias");
            target(next,w,h,copy);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(rgbaInput?GLES20.GL_TEXTURE_2D:GLES11Ext.GL_TEXTURE_EXTERNAL_OES,external);
            GLES20.glUniform1i(copy.u("image"),0);GLES20.glUniformMatrix4fv(copy.u("uMatrix"),1,false,matrix,0);draw(copy);
            check("capture copy");ringCopies++;
            if(trace!=null)trace.capture(external,matrix,textures[next],rawTimestamp,capture);
            current=next;stamps[current]=rawTimestamp;lumaStamps[current]=Long.MIN_VALUE;frames=Math.min(N,frames+1);
            if(!simple&&checkIdentity&&previous>=0)submitIdentity(previous,current);
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    // Return the currently visible source to the uploader before destroying the ring.
    void returnSource(RgbaCapture capture){if(capture==null)return;for(int i=0;i<TOTAL;i++){int replacement=capture.returnTexture(textures[i]);if(replacement!=0){textures[i]=replacement;capture.sealSource();return;}}}
    private void discardIdentity(int i){
        if(identityQueries[i]!=0){GLES30.glDeleteQueries(1,identityQueries,i);identityQueries[i]=0;}
        equalPrevious[i]=identityPrevious[i]=FrameIdentity.UNKNOWN;
    }
    private void clearIdentity(){for(int i=0;i<N;i++)discardIdentity(i);identityCooldown=identityMissRun=0;}
    private void disableIdentity(){identityFailed=true;clearIdentity();GLES20.glGetError();}
    private void pollIdentity(){
        if(identityFailed||identityProgram==null)return;
        try{
            for(int i=0;i<N;i++){
                if(identityQueries[i]==0)continue;
                GLES30.glGetQueryObjectuiv(identityQueries[i],GLES30.GL_QUERY_RESULT_AVAILABLE,identityResult,0);check("identity availability");
                if(identityResult[0]==0)continue;
                GLES30.glGetQueryObjectuiv(identityQueries[i],GLES30.GL_QUERY_RESULT,identityResult,0);check("identity result");
                GLES30.glDeleteQueries(1,identityQueries,i);identityQueries[i]=0;
                if(identityResult[0]==0){equalPrevious[i]=identityPrevious[i];identityCooldown=identityMissRun=0;identityMatches++;}
                else {identityMissRun=Math.min(4,identityMissRun+1);identityCooldown=FrameIdentity.cooldown(identityMissRun);}
            }
        }catch(RuntimeException|LinkageError failure){disableIdentity();}
    }
    private void submitIdentity(int a,int b){
        if(identityFailed||identityProgram==null)return;
        if(identityCooldown>0){identityCooldown--;return;}
        // One in-flight query; if the GPU is busy, take the ordinary path.
        for(int q:identityQueries)if(q!=0)return;
        try{
            GLES30.glGenQueries(1,identityQueries,b);
            if(identityQueries[b]==0)throw new IllegalStateException("identity query");
            identityPrevious[b]=stamps[a];
            target(IDENTITY,w,h,identityProgram);bind(identityProgram,"a",0,textures[a]);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);GLES20.glTexParameteri(GLES20