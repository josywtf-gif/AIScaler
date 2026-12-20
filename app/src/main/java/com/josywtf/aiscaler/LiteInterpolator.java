package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES30;
import android.opengl.GLES11Ext;
import java.nio.*;

// Pair-only GPU engine. Four original surfaces, two coarse and two fine flow
// targets. No history, global brightness switch, readback or full GPU wait.
final class LiteInterpolator {
    private static final int N=AIFrameGen.RING,PYRAMID=2*N,CAMERA=3*N,COARSE=CAMERA+1,MID=COARSE+2,FINE=MID+1,SYNTH=FINE+4,PREPARED=SYNTH+1,TOTAL=PREPARED+1;
    private static final String V="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    private static final String COPY="#extension GL_OES_EGL_image_external : require\nprecision highp float;varying vec2 vUV;uniform highp samplerExternalOES image;uniform mat4 uMatrix;void main(){gl_FragColor=vec4(texture2D(image,(uMatrix*vec4(vUV,0.,1.)).xy).rgb,1.);}";
    private static final String HOLD_COPY="precision highp float;varying vec2 vUV;uniform highp sampler2D image;void main(){gl_FragColor=texture2D(image,vUV);}";
    private final int[] textures=new int[TOTAL],fbos=new int[TOTAL];
    private final long[] stamps=new long[N],rawStamps=new long[N],lumaStamps=new long[N];
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final int w,h,lw,lh,pw,ph,cw,ch,mw,mh,fw,fh;private final float flowScale,flowStepX,flowStepY;private final boolean rgbaInput;
    private Program copy,luma,pyramid,camera,motion,mid,refine,synth,holdCopy,probeProgram;
    private long preparedA=Long.MIN_VALUE,preparedB=Long.MIN_VALUE,preparedFence;private float preparedPhase=-1f;private int preparedHits,preparedMisses;
    private int current=-1,frames,selectedA,selectedB,shownTexture=-1;private int ringExchanges,holdExchanges,identityMissRun;
    private final long[] cacheA={Long.MIN_VALUE,Long.MIN_VALUE},cacheB={Long.MIN_VALUE,Long.MIN_VALUE};private int flowSlot,replaceFlow;private GpuDiagnostics diagnostics;private long flowA=Long.MIN_VALUE,flowB=Long.MIN_VALUE,synthA=Long.MIN_VALUE,synthB=Long.MIN_VALUE;
    private long lastTime=Long.MIN_VALUE,lastA=Long.MIN_VALUE,lastB=Long.MIN_VALUE,selectedTime;
    private float lastPhase=-1f,synthPhase=-1f,selectedPhase;
    private boolean changed,heldSelection,sameOutput,shownGenerated;private long lastGap,lastRenderedOriginal=Long.MIN_VALUE;
    private Program identityProgram;private boolean identityFailed;private int identityCooldown,identityChecks,identityMatches,staticPairs;
    private final int[] identityQueries=new int[N],identityResult=new int[1];
    private final long[] identityPrevious=new long[N],equalPrevious=new long[N];
    private final OriginalCadence.Choice nextChoice=new OriginalCadence.Choice();private int precomputed;
    private int skipped,dropped,flowBuilds,flowHits,synthBuilds,synthHits,lumaBuilds,holds,nearEndpoints,midpoints;private long rejectGapMax,phaseErrorMax;private int eagerFlows,flowLate,precomputeNoPair,precomputeCached,duplicateHolds,prepTooFew,prepOriginal,prepPast;private final int[] prepReasons=new int[6];private long selectedTarget;private long phaseMin=Long.MAX_VALUE,phaseMax;private final int[] skipReasons=new int[6];
    private final OriginalCadence.Choice choice=new OriginalCadence.Choice();
    // A small async diagnostic readback only while session logging is enabled.
    // Never wait on a fence; skip a sample rather than stalling the renderer.
    private static final int PW=48,PH=27,PB=PW*PH*4;
    private static final String PROBE="precision highp float;varying vec2 vUV;uniform sampler2D image,a,b;uniform float generated;"+
        "float y(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}"+
        "void main(){vec4 c=texture2D(image,vUV);float l=y(c.rgb);"+
        "gl_FragColor=vec4(l,c.a*generated,abs(l-y(texture2D(a,vUV).rgb))*generated,abs(l-y(texture2D(b,vUV).rgb))*generated);}";
    private final int[] probePbo=new int[3],probeTex=new int[1],probeFbo=new int[1];
    private final long[] probeFence=new long[3],probeId=new long[3];private final boolean[] probeSynth=new boolean[3];private final float[] probePhase=new float[3];
    private final byte[] prevLuma=new byte[PW*PH];private long probeSerial,prevSerial=-1;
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
        int changedPixels=0,total=0,da=0,db=0,moving=0,movingA=0,movingB=0;boolean adjacent=prevSerial+1==probeId[i]&&prevSerial>=0;
        for(int p=0;p<PW*PH;p++){
            int y=data.get(p*4)&255,meta=data.get(p*4+1)&255,x=data.get(p*4+2)&255,z=data.get(p*4+3)&255;
            if(adjacent){int d=Math.abs(y-(prevLuma[p]&255));total+=d;if(d>=3)changedPixels++;}
            prevLuma[p]=(byte)y;
            if(probeSynth[i]){da+=x;db+=z;if(x+z>=6){moving++;movingA+=x;movingB+=z;probeMoving++;probeConfidence+=(meta>>3)&3;probeWeight+=meta&7;probeReasons[meta>>5]++;if((meta&7)>=4)probeWarped++;}}
        }
        probeSamples++;
        if(probeSynth[i]){probeGenerated++;if(Math.min(da,db)<PW*PH*2)probeNear++;
            if(moving>=PW*PH/50&&movingA+movingB>0){probeMovingFrames++;double fraction=movingA/(double)(movingA+movingB);probePhaseError+=Math.abs(fraction-probePhase[i]);if(Math.min(fraction,1.-fraction)<.15&&probePhase[i]>.2f&&probePhase[i]<.8f)probeMovingNear++;}}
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
    void sampleContent(boolean enabled,float phase){
        if(!enabled){if(probeProgram!=null)releaseProbe();prevSerial=-1;prevStep=-1;return;}
        if(probeFailed||shownTexture<0){prevSerial=-1;prevStep=-1;probeSerial+=2;return;}
        probeSerial++;
        // Contiguous one-second sample bursts preserve adjacent-frame metrics.
        try{
            boolean burst=(android.os.SystemClock.elapsedRealtime()/1000L)%10L==0;
            if(probeProgram!=null)pollProbe();
            if(!burst){prevSerial=-1;prevStep=-1;return;}
            if(probeProgram==null)initProbe();int i=-1;for(int j=0;j<probeFence.length;j++)if(probeFence[j]==0){i=j;break;}
            if(i<0){probeDrops++;return;}
            boolean generated=!heldSelection&&phase>0f&&selectedA!=selectedB&&(shownTexture==textures[SYNTH]||shownTexture==textures[PREPARED]);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,probeFbo[0]);GLES20.glViewport(0,0,PW,PH);GLES20.glUseProgram(probeProgram.id);
            bind(probeProgram,"image",0,shownTexture);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
            try{
                bind(probeProgram,"a",1,generated?textures[selectedA]:shownTexture);bind(probeProgram,"b",2,generated?textures[selectedB]:shownTexture);
                GLES20.glUniform1f(probeProgram.u("generated"),generated?1f:0f);draw(probeProgram);
            }finally{GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);}
            android.opengl.GLES30.glBindBuffer(android.opengl.GLES30.GL_PIXEL_PACK_BUFFER,probePbo[i]);
            android.opengl.GLES30.glReadPixels(0,0,PW,PH,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,0);
            probeId[i]=probeSerial;probeSynth[i]=generated;probePhase[i]=phase;probeFence[i]=android.opengl.GLES30.glFenceSync(android.opengl.GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
            if(probeFence[i]==0){probeFailed=true;probeDrops++;}
            check("content probe");
        }catch(RuntimeException|LinkageError failure){probeFailed=true;probeDrops++;GLES20.glGetError();}
        finally{android.opengl.GLES30.glBindBuffer(android.opengl.GLES30.GL_PIXEL_PACK_BUFFER,0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);}
    }
    String takeContentStats(long elapsed,int displaySlots){
        String s=" content_probe="+(probeFailed?"unavailable":probeProgram==null?"inactive":"async")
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
        java.util.Arrays.fill(probeReasons,0);
        probeSamples=probePairs=probeUnique=probeDrops=probeGenerated=probeNear=probeMoving=probeWarped=probeConfidence=probeWeight=probeStepCount=0;probeStepError=0;probeMovingFrames=probeMovingNear=0;probePhaseError=0;return s;
    }
    private void releaseProbe(){
        if(probeProgram==null)return;
        for(int i=0;i<probeFence.length;i++)if(probeFence[i]!=0){android.opengl.GLES30.glDeleteSync(probeFence[i]);probeFence[i]=0;}
        android.opengl.GLES30.glDeleteBuffers(probePbo.length,probePbo,0);GLES20.glDeleteTextures(1,probeTex,0);GLES20.glDeleteFramebuffers(1,probeFbo,0);probeProgram.delete();probeProgram=null;
    }
    private static final class Program {
        final int id,pos,uv;final java.util.HashMap<String,Integer> uniforms=new java.util.HashMap<>();
        Program(String f){id=GameRenderer.link(V,f);pos=GLES20.glGetAttribLocation(id,"aPos");uv=GLES20.glGetAttribLocation(id,"aUV");}
        int u(String name){Integer v=uniforms.get(name);if(v==null){v=GLES20.glGetUniformLocation(id,name);uniforms.put(name,v);}return v;}
        void delete(){GLES20.glDeleteProgram(id);}
    }
    LiteInterpolator(int width,int height,boolean rgbaInput){
        this.rgbaInput=rgbaInput;
        w=width;h=height;lw=div(w,AIFrameGen.LUMA_DIVISOR);lh=div(h,AIFrameGen.LUMA_DIVISOR);pw=div(lw,4);ph=div(lh,4);
        // Match search radius and block footprint in normalized screen space.
        flowScale=Math.max(1f,Math.min(3f,Math.min(w,h)/720f));flowStepX=flowScale/lw;flowStepY=flowScale/lh;
        int coarse=Math.max(1,Math.round(AIFrameGen.COARSE_BLOCK*flowScale)),fine=Math.max(1,Math.round(AIFrameGen.FINE_BLOCK*flowScale));
        mw=div(w,coarse);mh=div(h,coarse);cw=div(w,coarse*2);ch=div(h,coarse*2);fw=div(w,fine);fh=div(h,fine);
        quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
        reset();
        try{
            copy=new Program(rgbaInput?RgbaCapture.sampler2D(COPY):COPY);luma=new Program(AIFrameGen.LUMA);pyramid=new Program(lw==pw*4&&lh==ph*4?AIFrameGen.PYRAMID_FAST:AIFrameGen.PYRAMID);camera=new Program(AIFrameGen.CAMERA);motion=new Program(AIFrameGen.MOTION);mid=new Program(AIFrameGen.MID);
            refine=new Program(AIFrameGen.REFINE);synth=new Program(AIFrameGen.SYNTH);holdCopy=new Program(HOLD_COPY);
            String version=GLES20.glGetString(GLES20.GL_VERSION);
            boolean es3=version!=null&&version.startsWith("OpenGL ES 3");
            GLES20.glGenTextures(TOTAL,textures,0);GLES20.glGenFramebuffers(TOTAL,fbos,0);
            for(int i=0;i<TOTAL;i++){
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,textures[i]);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
                int tw,th;
                if(i<N||i>=SYNTH){tw=w;th=h;}else if(i<PYRAMID){tw=lw;th=lh;}else if(i<CAMERA){tw=pw;th=ph;}
                else if(i==CAMERA){tw=th=1;}else if(i<MID){tw=cw;th=ch;}else if(i==MID){tw=mw;th=mh;}else{tw=fw;th=fh;}
                if(i>=CAMERA&&i<FINE){GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);}
                boolean singleChannel=es3&&i>=N&&i<CAMERA;
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,singleChannel?GLES30.GL_R8:GLES20.GL_RGBA,tw,th,0,singleChannel?GLES30.GL_RED:GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbos[i]);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,textures[i],0);
                int status=GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER);
                if(singleChannel&&(GLES20.glGetError()!=GLES20.GL_NO_ERROR||status!=GLES20.GL_FRAMEBUFFER_COMPLETE)){
                    GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,tw,th,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
                    status=GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER);
                }
                if(status!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("Pair FG framebuffer "+i);
            }
            check("init");
            // Optional ES3 optimization; shader failure cannot disable frame generation.
            if(es3)try{identityProgram=new Program(FrameIdentity.FRAGMENT);check("identity init");}
            catch(RuntimeException|LinkageError failure){disableIdentity();}
        }catch(RuntimeException e){release();throw e;}finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    private static int div(int x,int d){return Math.max(1,(x+d-1)/d);}
    void reset(){clearPrepared();clearIdentity();probeSerial+=2;prevSerial=-1;prevStep=-1;current=-1;frames=0;shownTexture=-1;lastTime=lastA=lastB=flowA=flowB=synthA=synthB=Long.MIN_VALUE;lastPhase=synthPhase=-1f;java.util.Arrays.fill(cacheA,Long.MIN_VALUE);java.util.Arrays.fill(cacheB,Long.MIN_VALUE);flowSlot=replaceFlow=0;skipped=dropped=0;java.util.Arrays.fill(skipReasons,0);changed=heldSelection=sameOutput=shownGenerated=false;lastRenderedOriginal=Long.MIN_VALUE;lastGap=0;java.util.Arrays.fill(lumaStamps,Long.MIN_VALUE);}
    void capture(int external,float[] matrix,long timestamp,long rawTimestamp,boolean checkIdentity,RgbaCapture capture){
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
            boolean normalized=rgbaInput&&java.util.Arrays.equals(matrix,SuperResolution.IDENTITY);
            int exchanged=normalized&&capture!=null&&external!=textures[next]?capture.exchangeTexture(external,textures[next]):0;
            if(exchanged!=0){
                textures[next]=exchanged;GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbos[next]);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,exchanged,0);
                if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("FG exchanged framebuffer");
                ringExchanges++;
            }else if(!normalized||external!=textures[next]){
            target(next,w,h,copy);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(rgbaInput?GLES20.GL_TEXTURE_2D:GLES11Ext.GL_TEXTURE_EXTERNAL_OES,external);
            // RGBA full-frame capture is an exact pixel-grid copy, with vertical flip.
            // Avoid an unnecessary bilinear footprint before motion estimation.
            boolean exact=rgbaInput&&Math.abs(matrix[0]-1f)<.000001f&&Math.abs(matrix[5]+1f)<.000001f&&Math.abs(matrix[12])<.000001f&&Math.abs(matrix[13]-1f)<.000001f;
            if(exact){GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);}
            try{GLES20.glUniform1i(copy.u("image"),0);GLES20.glUniformMatrix4fv(copy.u("uMatrix"),1,false,matrix,0);draw(copy);}
            finally{if(exact){GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);}}
            check("capture");
            }
            current=next;stamps[current]=timestamp;rawStamps[current]=rawTimestamp;lumaStamps[current]=Long.MIN_VALUE;frames=Math.min(N,frames+1);
            if(checkIdentity&&previous>=0)submitIdentity(previous,current);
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
            target(SYNTH,w,h,identityProgram);bind(identityProgram,"a",0,textures[a]);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
            bind(identityProgram,"b",1,textures[b]);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
            GLES20.glUniform2f(identityProgram.u("uStep"),1f/w,1f/h);
            // Do not change the synthesis target, even if it is the displayed hold.
            GLES20.glColorMask(false,false,false,false);
            GLES30.glBeginQuery(GLES30.GL_ANY_SAMPLES_PASSED,identityQueries[b]);
            try{draw(identityProgram);}finally{GLES30.glEndQuery(GLES30.GL_ANY_SAMPLES_PASSED);}
            check("identity compare");identityChecks++;
        }catch(RuntimeException|LinkageError failure){disableIdentity();}
        finally{
            GLES20.glColorMask(true,true,true,true);
            for(int unit=0;unit<2;unit++){
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0+unit);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,textures[unit==0?a:b]);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
            }
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
        }
    }
    private boolean samePixels(int a,int b){return FrameIdentity.same(stamps,equalPrevious,stamps[a],stamps[b]);}
    boolean staticPair(){return !heldSelection&&selectedA!=selectedB&&samePixels(selectedA,selectedB);}
    long oldestTimestamp(){return stamps[(current-frames+1+N)%N];}
    float select(long timestamp,long slot,boolean scheduled,long maxPair,boolean locked,boolean nativeRate,boolean gridAligned){
        pollIdentity();if(frames==0)throw new IllegalStateException("No captured frames");
        if(!scheduled&&shownTexture>=0)return hold();
        selectedTarget=timestamp;
        OriginalCadence.selectUniform(stamps,current,frames,timestamp,slot,lastTime,maxPair,locked,nativeRate,choice);
        rejectRawGap(choice,maxPair);
        // Keep the last actually presented sample during an underrun; never
        // display an older original after its midpoint has already been shown.
        if(scheduled&&choice.reason!=OriginalCadence.NONE){
            skipReasons[choice.reason]++;
            if(choice.reason==OriginalCadence.PAIR_GAP||choice.reason==OriginalCadence.TOO_LATE||choice.reason==OriginalCadence.RING_OVERRUN){
                skipped++;
                if(choice.reason==OriginalCadence.PAIR_GAP){int next=(choice.a+1)%N;if(choice.a!=current)rejectGapMax=Math.max(rejectGapMax,stamps[next]-stamps[choice.a]);}
            }
        }
        if(choice.time<lastTime&&shownTexture>=0){if(scheduled)holds++;return hold();}
        if(choice.time==lastTime&&shownTexture>=0){if(scheduled)duplicateHolds++;return hold();}
        if(scheduled&&choice.phase>0f){long p=Math.round(choice.phase*1000);phaseMin=Math.min(phaseMin,p);phaseMax=Math.max(phaseMax,p);}
        if(scheduled){phaseErrorMax=Math.max(phaseErrorMax,Math.abs(choice.time-timestamp));if(choice.phase>0f&&(choice.phase<.1f||choice.phase>.9f))nearEndpoints++;if(Math.abs(choice.phase-.5f)<.001f)midpoints++;}
        return choose(choice.a,choice.b,choice.phase,choice.time);
    }
    private void rejectRawGap(OriginalCadence.Choice c,long maxPair){if(c.a!=c.b){long gap=rawStamps[c.b]-rawStamps[c.a];if(gap<=0||gap>maxPair){rejectGapMax=Math.max(rejectGapMax,gap);c.original(c.a,stamps,OriginalCadence.PAIR_GAP);}}}
    private float hold(){heldSelection=true;changed=false;return Math.max(0f,lastPhase);}
    private float choose(int a,int b,float phase,long time){
        heldSelection=false;selectedA=a;selectedB=b;selectedPhase=phase;selectedTime=time;
        changed=lastA!=stamps[a]||lastB!=stamps[b]||Float.floatToIntBits(lastPhase)!=Float.floatToIntBits(phase);
        return phase;
    }
    long correction(long target,long slot){return !heldSelection&&changed&&choice.reason==OriginalCadence.NONE?OriginalCadence.phaseCorrection(selectedTime-target,slot):0;}
    long pairGap(){return heldSelection?lastGap:stamps[selectedB]-stamps[selectedA];}
    boolean changed(){return changed;}
    boolean holding(){return heldSelection;}
    boolean sameOutput(){return sameOutput;}
    boolean shownGenerated(){return shownGenerated;}
    int takeDroppedOriginals(){int n=dropped;dropped=0;return n;}
    int takeSkippedSynthesis(){int n=skipped;skipped=0;return n;}
    String takeSkipReasons(){String s=" ring_texture_exchanges="+ringExchanges+" hold_texture_exchanges="+holdExchanges+" identity_status="+(identityFailed?"disabled":identityProgram==null?"unavailable":"async")+" identity_checks="+identityChecks+" identity_matches="+identityMatches+" static_pairs="+staticPairs;ringExchanges=holdExchanges=identityChecks=identityMatches=staticPairs=0;s+=" prepared_hits="+preparedHits+" prepared_misses="+preparedMisses+" skip_pair="+skipReasons[OriginalCadence.PAIR_GAP]+" skip_late="+skipReasons[OriginalCadence.TOO_LATE]+" underrun="+skipReasons[OriginalCadence.UNDERRUN]+" skip_ring="+skipReasons[OriginalCadence.RING_OVERRUN]+" native_slots="+skipReasons[OriginalCadence.NATIVE_RATE];s+=" flow_precomputed="+precomputed+" eager_flows="+eagerFlows+" flow_builds="+flowBuilds+" flow_hits="+flowHits+" synth_passes="+synthBuilds+" synth_hits="+synthHits+" luma_passes="+lumaBuilds+" monotonic_holds="+holds+" endpoint_synth="+nearEndpoints+" midpoint_synth="+midpoints+" rejected_gap_max_us="+rejectGapMax/1000+" phase_error_max_us="+phaseErrorMax/1000+" ring_frames="+frames+" flow_on_demand="+flowLate+" precompute_no_pair="+precomputeNoPair+" precompute_cached="+precomputeCached+" duplicate_holds="+duplicateHolds+" prep_too_few="+prepTooFew+" prep_original="+prepOriginal+" prep_past="+prepPast+" prep_gap="+prepReasons[OriginalCadence.PAIR_GAP]+" prep_underrun="+prepReasons[OriginalCadence.UNDERRUN]+" prep_ring="+prepReasons[OriginalCadence.RING_OVERRUN]+" prep_native="+prepReasons[OriginalCadence.NATIVE_RATE]+" selected_target_us="+selectedTarget/1000+" selected_a_us="+(frames>0?stamps[selectedA]/1000:0)+" selected_b_us="+(frames>0?stamps[selectedB]/1000:0)+" selected_raw_pair_gap_us="+(frames>0?(rawStamps[selectedB]-rawStamps[selectedA])/1000:0)+" phase_min_permille="+(phaseMin==Long.MAX_VALUE?0:phaseMin)+" phase_max_permille="+phaseMax;preparedHits=preparedMisses=0;prepTooFew=prepOriginal=prepPast=0;java.util.Arrays.fill(prepReasons,0);phaseMin=Long.MAX_VALUE;phaseMax=0;flowLate=precomputeNoPair=precomputeCached=duplicateHolds=0;java.util.Arrays.fill(skipReasons,0);eagerFlows=precomputed=flowBuilds=flowHits=synthBuilds=synthHits=lumaBuilds=holds=nearEndpoints=midpoints=0;rejectGapMax=phaseErrorMax=0;return s;}
    void presented(float phase){if(heldSelection)return;lastGap=pairGap();lastA=stamps[selectedA];lastB=stamps[selectedB];lastPhase=phase;lastTime=Math.max(lastTime,selectedTime);}
    private void ensureLuma(int i){
        if(lumaStamps[i]==stamps[i])return;
        lumaBuilds++;target(N+i,lw,lh,luma);bind(luma,"image",0,textures[i]);GLES20.glUniform2f(luma.u("uStep"),1f/w,1f/h);draw(luma);target(PYRAMID+i,pw,ph,pyramid);bind(pyramid,"image",0,textures[N+i]);GLES20.glUniform2f(pyramid.u("uStep"),1f/lw,1f/lh);draw(pyramid);lumaStamps[i]=stamps[i];
    }
    private void flow(int a,int b,int raw,int fine){
        target(CAMERA,1,1,camera);bind(camera,"a",0,textures[PYRAMID+a]);bind(camera,"b",1,textures[PYRAMID+b]);GLES20.glUniform2f(camera.u("uStep"),flowStepX,flowStepY);draw(camera);
        target(raw,cw,ch,motion);bind(motion,"a",0,textures[PYRAMID+a]);bind(motion,"b",1,textures[PYRAMID+b]);bind(motion,"camera",2,textures[CAMERA]);GLES20.glUniform2f(motion.u("uStep"),flowStepX,flowStepY);GLES20.glUniform2f(motion.u("uPatch"),1f/pw,1f/ph);draw(motion);
        target(MID,mw,mh,mid);bind(mid,"a",0,textures[N+a]);bind(mid,"b",1,textures[N+b]);bind(mid,"seed",2,textures[raw]);bind(mid,"camera",3,textures[CAMERA]);GLES20.glUniform2f(mid.u("uStep"),flowStepX,flowStepY);GLES20.glUniform2f(mid.u("uPatch"),2*flowStepX,2*flowStepY);GLES20.glUniform2f(mid.u("uSeedStep"),1f/cw,1f/ch);draw(mid);
        target(fine,fw,fh,refine);bind(refine,"a",0,textures[a]);bind(refine,"b",1,textures[b]);bind(refine,"seed",2,textures[MID]);GLES20.glUniform2f(refine.u("uStep"),flowStepX,flowStepY);GLES20.glUniform2f(refine.u("uPixel"),flowScale/w,flowScale/h);GLES20.glUniform2f(refine.u("uSeedStep"),1f/mw,1f/mh);draw(refine);
    }
    void prepareNext(long target,long slot,long maxPair,boolean locked,boolean nativeRate,boolean gridAligned){
        if(nativeRate)return;
        if(frames<2){precomputeNoPair++;prepTooFew++;return;}
        OriginalCadence.selectUniform(stamps,current,frames,target,slot,lastTime,maxPair,locked,nativeRate,nextChoice);rejectRawGap(nextChoice,maxPair);
        if(nextChoice.reason!=OriginalCadence.NONE){precomputeNoPair++;prepReasons[nextChoice.reason]++;return;}
        if(nextChoice.time<=lastTime){precomputeNoPair++;prepPast++;return;}
        if(nextChoice.phase<=0||nextChoice.a==nextChoice.b){precomputeNoPair++;prepOriginal++;return;}
        pollIdentity();if(samePixels(nextChoice.a,nextChoice.b)||!preparedReady())return;
        if(matchesPrepared(nextChoice.a,nextChoice.b,nextChoice.phase))return;
        // A still-pending exact identity check on a likely static pair may
        // finish before the presentation deadline. The normal estimate path
        // still computes flow if identity is unproven when the frame is due.
        if(identityCooldown==0&&identityQueries[nextChoice.b]!=0&&identityPrevious[nextChoice.b]==stamps[nextChoice.a])return;
        if(shownTexture==textures[PREPARED])return;
        if(findFlow(nextChoice.a,nextChoice.b)>=0){precomputeCached++;}else{buildFlow(nextChoice.a,nextChoice.b);precomputed++;}
        int cached=findFlow(nextChoice.a,nextChoice.b);if(cached<0)return;
        clearPrepared();
        try{drawSynthesis(PREPARED,nextChoice.a,nextChoice.b,nextChoice.phase,cached);preparedA=stamps[nextChoice.a];preparedB=stamps[nextChoice.b];preparedPhase=nextChoice.phase;preparedFence=android.opengl.GLES30.glFenceSync(android.opengl.GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);GLES20.glFlush();if(preparedFence==0)clearPrepared();}finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    private void prepareNewest(long slot,long maxPair,boolean gridAligned){int a=(current+N-1)%N;long gap=stamps[current]-stamps[a],rawGap=rawStamps[current]-rawStamps[a];if(rawGap<=0||rawGap>maxPair||gap<=0||gap>maxPair||stamps[current]<=lastTime||findFlow(a,current)>=0||samePixels(a,current))return;buildFlow(a,current);precomputed++;eagerFlows++;}
    private boolean matchesPrepared(int a,int b,float phase){return preparedA==stamps[a]&&preparedB==stamps[b]&&Float.floatToIntBits(preparedPhase)==Float.floatToIntBits(phase);}
    private boolean preparedReady(){if(preparedFence==0)return true;int status=android.opengl.GLES30.glClientWaitSync(preparedFence,0,0);return status==android.opengl.GLES30.GL_ALREADY_SIGNALED||status==android.opengl.GLES30.GL_CONDITION_SATISFIED;}
    private void clearPrepared(){if(preparedFence!=0)android.opengl.GLES30.glDeleteSync(preparedFence);preparedFence=0;preparedA=preparedB=Long.MIN_VALUE;preparedPhase=-1f;}
    private void drawSynthesis(int dest,int a,int b,float phase,int flow){synthBuilds++;target(dest,w,h,synth);bind(synth,"a",0,textures[a]);bind(synth,"b",1,textures[b]);bind(synth,"forwardFlow",2,textures[FINE+2*flow]);bind(synth,"backwardFlow",3,textures[FINE+2*flow+1]);GLES20.glUniform1f(synth.u("uPhase"),phase);GLES20.glUniform2f(synth.u("uStep"),flowStepX,flowStepY);GLES20.glUniform2f(synth.u("uFieldSize"),fw,fh);draw(synth);check("prepared synthesis");}
    void estimate(){
        pollIdentity();
        if(heldSelection||selectedA==selectedB||staticPair()||pairGap()<=0||pairGap()>AIFrameGen.MAX_PAIR)return;
        if(matchesPrepared(selectedA,selectedB,selectedPhase))return; // Same GL context: queued writes precede sampling.
        int cached=findFlow(selectedA,selectedB);if(cached>=0){useFlow(cached);flowHits++;return;}
        flowLate++;buildFlow(selectedA,selectedB);
    }
    private int findFlow(int a,int b){for(int i=0;i<2;i++)if(cacheA[i]==stamps[a]&&cacheB[i]==stamps[b])return i;return -1;}
    private void useFlow(int i){flowSlot=i;flowA=cacheA[i];flowB=cacheB[i];replaceFlow=1-i;}
    private void buildFlow(int a,int b){
        int existing=findFlow(a,b);if(existing>=0){useFlow(existing);return;}
        int i=replaceFlow;
        flowBuilds++;
        try{
            ensureLuma(a);ensureLuma(b);
            flow(a,b,COARSE,FINE+2*i);flow(b,a,COARSE+1,FINE+2*i+1);check("flow");
            cacheA[i]=stamps[a];cacheB[i]=stamps[b];useFlow(i);
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    int render(float phase){
        int tex=heldSelection?shownTexture:textures[selectedA];
        boolean identical=phase>0f&&staticPair();if(identical)staticPairs++;
        boolean synthetic=!heldSelection&&phase>0f&&selectedA!=selectedB&&!identical&&pairGap()>0&&pairGap()<=AIFrameGen.MAX_PAIR;
        if(synthetic){
            if(matchesPrepared(selectedA,selectedB,phase)){tex=textures[PREPARED];preparedHits++;}else{preparedMisses++;
            if(flowA!=stamps[selectedA]||flowB!=stamps[selectedB])throw new IllegalStateException("FG flow does not belong to selected pair");
            if(synthA!=stamps[selectedA]||synthB!=stamps[selectedB]||Float.floatToIntBits(synthPhase)!=Float.floatToIntBits(phase)){
                try{
                    synthBuilds++;target(SYNTH,w,h,synth);bind(synth,"a",0,textures[selectedA]);bind(synth,"b",1,textures[selectedB]);bind(synth,"forwardFlow",2,textures[FINE+2*flowSlot]);bind(synth,"backwardFlow",3,textures[FINE+2*flowSlot+1]);
                    GLES20.glUniform1f(synth.u("uPhase"),Math.max(0f,Math.min(1f,phase)));GLES20.glUniform2f(synth.u("uStep"),flowStepX,flowStepY);GLES20.glUniform2f(synth.u("uFieldSize"),fw,fh);draw(synth);check("synthesis");
                    synthA=stamps[selectedA];synthB=stamps[selectedB];synthPhase=phase;
                }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
            }else synthHits++;
            tex=textures[SYNTH];}
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        sameOutput=heldSelection||(!synthetic&&lastRenderedOriginal!=Long.MIN_VALUE&&FrameIdentity.same(stamps,equalPrevious,lastRenderedOriginal,stamps[selectedA]));
        if(!heldSelection){shownGenerated=synthetic;lastRenderedOriginal=synthetic?Long.MIN_VALUE:stamps[selectedA];}
        shownTexture=tex;
        return tex;
    }
    private void target(int i,int w,int h,Program p){
        for(int unit=0;unit<4;unit++){GLES20.glActiveTexture(GLES20.GL_TEXTURE0+unit);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,0);}
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbos[i]);GLES20.glViewport(0,0,w,h);
        // Packed motion fields are numeric data, not colors. Never dither their bytes.
        GLES20.glDisable(GLES20.GL_DITHER);GLES20.glDisable(GLES20.GL_BLEND);GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glDisable(GLES20.GL_DEPTH_TEST);GLES20.glDisable(GLES20.GL_STENCIL_TEST);GLES20.glDisable(GLES20.GL_CULL_FACE);GLES20.glColorMask(true,true,true,true);GLES20.glUseProgram(p.id);
    }
    private static void bind(Program p,String name,int unit,int texture){GLES20.glActiveTexture(GLES20.GL_TEXTURE0+unit);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture);GLES20.glUniform1i(p.u(name),unit);}
    void diagnostics(GpuDiagnostics value){diagnostics=value;}
    private void draw(Program p){
        if(p.pos<0)throw new IllegalStateException("FG missing position");
        quad.position(0);GLES20.glEnableVertexAttribArray(p.pos);GLES20.glVertexAttribPointer(p.pos,2,GLES20.GL_FLOAT,false,16,quad);
        if(p.uv>=0){quad.position(2);GLES20.glEnableVertexAttribArray(p.uv);GLES20.glVertexAttribPointer(p.uv,2,GLES20.GL_FLOAT,false,16,quad);}
        int query=diagnostics==null?0:diagnostics.beginPass(p==copy||p==holdCopy?0:p==luma||p==pyramid?1:p==motion||p==camera||p==mid?2:p==refine?3:p==synth?4:p==probeProgram?6:5);
        try{GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);}finally{if(query!=0)diagnostics.endPass();GLES20.glDisableVertexAttribArray(p.pos);if(p.uv>=0)GLES20.glDisableVertexAttribArray(p.uv);}
    }
    private static void check(String stage){int e=GLES20.glGetError();if(e!=GLES20.GL_NO_ERROR)throw new IllegalStateException("Pair FG "+stage+" GL "+e);}
    void release(){clearPrepared();
        releaseProbe();
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
        for(Program p:new Program[]{copy,luma,pyramid,camera,motion,mid,refine,synth,holdCopy,identityProgram})if(p!=null)p.delete();
        GLES20.glDeleteTextures(TOTAL,textures,0);GLES20.glDeleteFramebuffers(TOTAL,fbos,0);reset();
    }
}
