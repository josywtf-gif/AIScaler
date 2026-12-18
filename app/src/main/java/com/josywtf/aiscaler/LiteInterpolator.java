package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES11Ext;
import java.nio.*;

// Pair-only GPU engine. Three original surfaces, two coarse and two fine flow
// targets. No history, global brightness switch, readback or full GPU wait.
final class LiteInterpolator {
    private static final int N=AIFrameGen.RING,COARSE=2*N,FINE=COARSE+2,SYNTH=FINE+2,NPU_INPUT=SYNTH+1,NPU_OUTPUT=NPU_INPUT+1,TOTAL=NPU_OUTPUT+1;
    private static final String V="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    private static final String COPY="#extension GL_OES_EGL_image_external : require\nprecision highp float;varying vec2 vUV;uniform samplerExternalOES image;uniform mat4 uMatrix;void main(){gl_FragColor=vec4(texture2D(image,(uMatrix*vec4(vUV,0.,1.)).xy).rgb,1.);}";
    private static final String OUTPUT="precision highp float;varying vec2 vUV;uniform sampler2D image;uniform mat4 uMatrix;uniform vec2 uStep;uniform float uQuality,uSat;"+
        "vec3 qualitySample(vec2 p){return texture2D(image,p).rgb;}"+ImageQuality.SHADER+
        "void main(){vec2 p=(uMatrix*vec4(vUV,0.,1.)).xy;vec3 c=qualitySample(p);gl_FragColor=vec4(enhance(c,c,p,uStep,uQuality,uSat),1.);}";
    private final int[] textures=new int[TOTAL],fbos=new int[TOTAL];
    private final long[] stamps=new long[N],lumaStamps=new long[N];
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final int w,h,lw,lh,mw,mh,fw,fh;private final int modelW,modelH,modelX,modelY;private final float[] modelCrop=new float[16];
    private Program copy,luma,motion,refine,synth,output,resize,staticGuard;
    private final boolean htpOnly;private final android.os.PowerManager power;private long nextThermal;private boolean thermalHold;
    private ByteBuffer read0,read1;private int npuShown,npuMiss,npuSubmitted;private long maxNpuUs,maxReadUs;
    private NpuFrameGen npu;private final java.util.function.Consumer<String> event;private long npuA=Long.MIN_VALUE,npuB=Long.MIN_VALUE;private boolean useNpu;private long requestedA=Long.MIN_VALUE,requestedB=Long.MIN_VALUE;private ByteBuffer lastRead;private long lastReadStamp=Long.MIN_VALUE;
    private int current=-1,frames,selectedA,selectedB,shownTexture=-1;
    private long flowA=Long.MIN_VALUE,flowB=Long.MIN_VALUE,synthA=Long.MIN_VALUE,synthB=Long.MIN_VALUE;
    private long lastTime=Long.MIN_VALUE,lastA=Long.MIN_VALUE,lastB=Long.MIN_VALUE,selectedTime;
    private float lastPhase=-1f,synthPhase=-1f,selectedPhase;
    private boolean changed;
    private int skipped,dropped;
    private final OriginalCadence.Choice choice=new OriginalCadence.Choice();
    private static final class Program {
        final int id,pos,uv;final java.util.HashMap<String,Integer> uniforms=new java.util.HashMap<>();
        Program(String f){id=GameRenderer.link(V,f);pos=GLES20.glGetAttribLocation(id,"aPos");uv=GLES20.glGetAttribLocation(id,"aUV");}
        int u(String name){Integer v=uniforms.get(name);if(v==null){v=GLES20.glGetUniformLocation(id,name);uniforms.put(name,v);}return v;}
        void delete(){GLES20.glDeleteProgram(id);}
    }
    LiteInterpolator(int width,int height,android.content.Context context,java.util.function.Consumer<String> event){
        this.event=event;htpOnly=NpuFrameGen.supported();power=context.getSystemService(android.os.PowerManager.class);
        w=width;h=height;float ms=Math.min(NpuFrameGen.W/(float)w,NpuFrameGen.H/(float)h);modelW=Math.min(NpuFrameGen.W,Math.max(1,Math.round(w*ms)));modelH=Math.min(NpuFrameGen.H,Math.max(1,Math.round(h*ms)));modelX=(NpuFrameGen.W-modelW)/2;modelY=(NpuFrameGen.H-modelH)/2;lw=div(w,AIFrameGen.LUMA_DIVISOR);lh=div(h,AIFrameGen.LUMA_DIVISOR);
        mw=div(w,AIFrameGen.COARSE_BLOCK);mh=div(h,AIFrameGen.COARSE_BLOCK);fw=div(w,AIFrameGen.FINE_BLOCK);fh=div(h,AIFrameGen.FINE_BLOCK);
        quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
        reset();
        try{
            copy=new Program(COPY);luma=new Program(AIFrameGen.LUMA);motion=new Program(AIFrameGen.MOTION);
            refine=new Program(AIFrameGen.REFINE);synth=new Program(AIFrameGen.SYNTH);output=new Program(OUTPUT);resize=new Program("precision highp float;varying vec2 vUV;uniform sampler2D image;void main(){gl_FragColor=texture2D(image,vUV);}");
            GLES20.glGenTextures(TOTAL,textures,0);GLES20.glGenFramebuffers(TOTAL,fbos,0);
            for(int i=0;i<TOTAL;i++){
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,textures[i]);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
                int tw=i>=NPU_INPUT?NpuFrameGen.W:i<N||i==SYNTH?w:i<COARSE?lw:i<FINE?mw:fw,th=i>=NPU_INPUT?NpuFrameGen.H:i<N||i==SYNTH?h:i<COARSE?lh:i<FINE?mh:fh;
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,tw,th,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbos[i]);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,textures[i],0);
                if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("Pair FG framebuffer "+i);
            }
            check("init");if(htpOnly){staticGuard=new Program(AIFrameGen.NPU_STATIC_GUARD);read0=ByteBuffer.allocateDirect(NpuFrameGen.PIXELS*4);read1=ByteBuffer.allocateDirect(NpuFrameGen.PIXELS*4);npu=new NpuFrameGen(context,event);}else event.accept("NPU unsupported; GPU backend");
        }catch(RuntimeException e){release();throw e;}finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    private static int div(int x,int d){return Math.max(1,(x+d-1)/d);}
    void reset(){useNpu=false;npuA=npuB=requestedA=requestedB=lastReadStamp=Long.MIN_VALUE;lastRead=null;current=-1;frames=0;shownTexture=-1;lastTime=lastA=lastB=flowA=flowB=synthA=synthB=Long.MIN_VALUE;lastPhase=synthPhase=-1f;skipped=dropped=0;changed=false;java.util.Arrays.fill(lumaStamps,Long.MIN_VALUE);}
    void capture(int external,float[] matrix,long timestamp,boolean doubleRate,long maxPair){
        int next=(current+1)%N;
        if(frames==N&&stamps[next]>lastTime&&lastTime!=Long.MIN_VALUE)dropped++;
        try{
            target(next,w,h,copy);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,external);
            GLES20.glUniform1i(copy.u("image"),0);GLES20.glUniformMatrix4fv(copy.u("uMatrix"),1,false,matrix,0);draw(copy);check("capture");
            current=next;stamps[current]=timestamp;lumaStamps[current]=Long.MIN_VALUE;frames=Math.min(N,frames+1);
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
        updateThermal();
        if(npuReady()&&!thermalHold&&doubleRate&&frames>=2&&npu.available()){
            int prev=(current-1+N)%N;long a=stamps[prev],b=stamps[current],gap=b-a;
            if(gap>=25_000_000L&&gap<=Math.min(maxPair,40_000_000L)){
                try{
                    long start=System.nanoTime();
                    ByteBuffer x=lastReadStamp==a?lastRead:readSmall(prev,read0);
                    ByteBuffer y=readSmall(current,x==read0?read1:read0);lastRead=y;lastReadStamp=b;
                    maxReadUs=Math.max(maxReadUs,(System.nanoTime()-start)/1000);
                    if(npu.submit(a,b,x,y)){requestedA=a;requestedB=b;npuSubmitted++;}
                }catch(RuntimeException e){npu.disable("readback "+e.getMessage());}
            }
        }
    }
    private ByteBuffer readSmall(int i,ByteBuffer pixels){
        pixels.clear();
        try{
            target(NPU_INPUT,NpuFrameGen.W,NpuFrameGen.H,resize);GLES20.glClearColor(0,0,0,1);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);GLES20.glViewport(modelX,modelY,modelW,modelH);bind(resize,"image",0,textures[i]);draw(resize);
            GLES20.glReadPixels(0,0,NpuFrameGen.W,NpuFrameGen.H,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,pixels);
            check("NPU readback");return pixels;
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    private void updateThermal(){
        if(!htpOnly||power==null)return;
        long now=System.nanoTime();if(now<nextThermal)return;nextThermal=now+1_000_000_000L;
        int status=power.getCurrentThermalStatus();
        boolean hold=thermalHold?status>=android.os.PowerManager.THERMAL_STATUS_MODERATE:status>=android.os.PowerManager.THERMAL_STATUS_SEVERE;
        if(hold!=thermalHold){thermalHold=hold;event.accept("NPU thermal hold="+hold+" status="+status);}
    }
    boolean npuReady(){return npu!=null&&npu.ready()&&!thermalHold;}
    String backend(){return !htpOnly?"gpu":thermalHold?"htp_thermal_hold":npu==null||npu.failed()?"htp_failed_originals":npu.ready()?"htp":"htp_initializing";}
    String takeNpuStats(){
        String s=" htp_frames="+npuShown+" htp_miss="+npuMiss+" htp_submit="+npuSubmitted+" htp_max_us="+maxNpuUs+" htp_readback_max_us="+maxReadUs;
        npuShown=npuMiss=npuSubmitted=0;maxNpuUs=maxReadUs=0;return s;
    }
    float prepareSelected(){
        useNpu=false;
        if(!htpOnly){estimate();return selectedPhase;}
        long a=stamps[selectedA],b=stamps[selectedB];
        if(npuReady()&&Math.abs(selectedPhase-.5f)<.001f){
            if(npuA==a&&npuB==b){useNpu=true;return selectedPhase;}
            NpuFrameGen.Result result=npu.take(a,b);
            if(result!=null){
                try{
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,textures[NPU_OUTPUT]);
                    result.pixels.position(0);
                    GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D,0,0,0,NpuFrameGen.W,NpuFrameGen.H,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,result.pixels);
                    // Restore genuinely unchanged full-resolution details, including static shadow edges and HUD.
                    // Never average two independently displaced images.
                    target(SYNTH,w,h,staticGuard);bind(staticGuard,"a",0,textures[selectedA]);bind(staticGuard,"b",1,textures[selectedB]);bind(staticGuard,"mid",2,textures[NPU_OUTPUT]);
                    GLES20.glUniform4f(staticGuard.u("uModel"),modelW/(float)NpuFrameGen.W,modelH/(float)NpuFrameGen.H,modelX/(float)NpuFrameGen.W,modelY/(float)NpuFrameGen.H);
                    GLES20.glUniform2f(staticGuard.u("uStep"),1f/w,1f/h);draw(staticGuard);
                    check("NPU guarded upload");npuA=a;npuB=b;useNpu=true;maxNpuUs=Math.max(maxNpuUs,result.us);return selectedPhase;
                }catch(RuntimeException e){npu.disable("upload "+e.getMessage());}
                finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
            }
        }
        // An unavailable midpoint is a real repeated/original sample, not a second GPU generator.
        // Never move backwards after a previously presented synthetic timestamp.
        npuMiss++;
        int original=lastTime>a||selectedPhase>.5f?selectedB:selectedA;
        return choose(original,original,0f,stamps[original]);
    }
    private int index(long t){for(int i=0;i<frames;i++){int j=(current-i+N)%N;if(stamps[j]==t)return j;}return -1;}
    float select(long timestamp,long slot,boolean scheduled,long maxPair,boolean doubleRate){
        if(frames==0)throw new IllegalStateException("No captured frames");
        if(!scheduled&&lastPhase>=0f){int a=index(lastA),b=index(lastB);if(a>=0&&b>=0)return choose(a,b,lastPhase,lastTime);}
        if(doubleRate)OriginalCadence.selectDouble(stamps,current,frames,timestamp,slot,lastTime,maxPair,choice);
        else OriginalCadence.select(stamps,current,frames,timestamp,slot,lastTime,maxPair,choice);
        // Keep the last actually presented sample during an underrun; never
        // display an older original after its midpoint has already been shown.
        if(choice.time<lastTime){int a=index(lastA),b=index(lastB);if(a>=0&&b>=0)return choose(a,b,lastPhase,lastTime);choice.set(current,current,0f,stamps[current]);}
        if(choice.a==choice.b&&choice.a!=current){int b=(choice.a+1)%N;if(stamps[b]-stamps[choice.a]>maxPair&&timestamp>stamps[choice.a]&&timestamp<stamps[b])skipped++;}
        return choose(choice.a,choice.b,choice.phase,choice.time);
    }
    private float choose(int a,int b,float phase,long time){
        selectedA=a;selectedB=b;selectedPhase=phase;selectedTime=time;if(phase<=0f)useNpu=false;
        changed=lastA!=stamps[a]||lastB!=stamps[b]||Math.abs(lastPhase-phase)>.001f;
        return phase;
    }
    long pairGap(){return stamps[selectedB]-stamps[selectedA];}
    boolean changed(){return changed;}
    int takeDroppedOriginals(){int n=dropped;dropped=0;return n;}
    int takeSkippedSynthesis(){int n=skipped;skipped=0;return n;}
    void presented(float phase){if(changed&&phase>0f&&useNpu)npuShown++;lastA=stamps[selectedA];lastB=stamps[selectedB];lastPhase=phase;lastTime=Math.max(lastTime,selectedTime);}
    private void ensureLuma(int i){
        if(lumaStamps[i]==stamps[i])return;
        target(N+i,lw,lh,luma);bind(luma,"image",0,textures[i]);GLES20.glUniform2f(luma.u("uStep"),1f/w,1f/h);draw(luma);lumaStamps[i]=stamps[i];
    }
    private void flow(int a,int b,int raw,int fine){
        target(raw,mw,mh,motion);bind(motion,"a",0,textures[N+a]);bind(motion,"b",1,textures[N+b]);GLES20.glUniform2f(motion.u("uStep"),1f/lw,1f/lh);draw(motion);
        target(fine,fw,fh,refine);bind(refine,"a",0,textures[a]);bind(refine,"b",1,textures[b]);bind(refine,"seed",2,textures[raw]);GLES20.glUniform2f(refine.u("uStep"),1f/lw,1f/lh);GLES20.glUniform2f(refine.u("uPixel"),1f/w,1f/h);draw(refine);
    }
    void estimate(){
        if(selectedA==selectedB||pairGap()<=0||pairGap()>AIFrameGen.MAX_PAIR)return;
        if(flowA==stamps[selectedA]&&flowB==stamps[selectedB])return;
        try{
            ensureLuma(selectedA);ensureLuma(selectedB);
            flow(selectedA,selectedB,COARSE,FINE);flow(selectedB,selectedA,COARSE+1,FINE+1);check("flow");
            flowA=stamps[selectedA];flowB=stamps[selectedB];
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    void render(float phase,float[] crop,float q,float s,int x,int y,int width,int height){
        int tex=textures[selectedA];
        if(phase>0f&&useNpu&&npuA==stamps[selectedA]&&npuB==stamps[selectedB]){tex=textures[SYNTH];}
        else if(phase>0f&&selectedA!=selectedB&&pairGap()>0&&pairGap()<=AIFrameGen.MAX_PAIR){
            if(flowA!=stamps[selectedA]||flowB!=stamps[selectedB])throw new IllegalStateException("FG flow does not belong to selected pair");
            if(synthA!=stamps[selectedA]||synthB!=stamps[selectedB]||Math.abs(synthPhase-phase)>.0001f){
                try{
                    target(SYNTH,w,h,synth);bind(synth,"a",0,textures[selectedA]);bind(synth,"b",1,textures[selectedB]);bind(synth,"forwardFlow",2,textures[FINE]);bind(synth,"backwardFlow",3,textures[FINE+1]);
                    GLES20.glUniform1f(synth.u("uPhase"),Math.max(0f,Math.min(1f,phase)));GLES20.glUniform2f(synth.u("uStep"),1f/lw,1f/lh);draw(synth);check("synthesis");
                    synthA=stamps[selectedA];synthB=stamps[selectedB];synthPhase=phase;
                }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
            }
            tex=textures[SYNTH];
        }
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glViewport(x,y,width,height);
        GLES20.glUseProgram(output.id);bind(output,"image",0,tex);
        if(tex==textures[NPU_OUTPUT]){System.arraycopy(crop,0,modelCrop,0,16);float sx=modelW/(float)NpuFrameGen.W,sy=modelH/(float)NpuFrameGen.H;modelCrop[0]*=sx;modelCrop[5]*=sy;modelCrop[12]=crop[12]*sx+modelX/(float)NpuFrameGen.W;modelCrop[13]=crop[13]*sy+modelY/(float)NpuFrameGen.H;GLES20.glUniformMatrix4fv(output.u("uMatrix"),1,false,modelCrop,0);}else GLES20.glUniformMatrix4fv(output.u("uMatrix"),1,false,crop,0);GLES20.glUniform2f(output.u("uStep"),tex==textures[NPU_OUTPUT]?1f/NpuFrameGen.W:1f/w,tex==textures[NPU_OUTPUT]?1f/NpuFrameGen.H:1f/h);GLES20.glUniform1f(output.u("uQuality"),q);GLES20.glUniform1f(output.u("uSat"),s);
        draw(output);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);shownTexture=tex;
    }
    private void target(int i,int w,int h,Program p){
        for(int unit=0;unit<4;unit++){GLES20.glActiveTexture(GLES20.GL_TEXTURE0+unit);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,0);}
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbos[i]);GLES20.glViewport(0,0,w,h);
        // Packed motion fields are numeric data, not colors. Never dither their bytes.
        GLES20.glDisable(GLES20.GL_DITHER);GLES20.glDisable(GLES20.GL_BLEND);GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glDisable(GLES20.GL_DEPTH_TEST);GLES20.glDisable(GLES20.GL_STENCIL_TEST);GLES20.glDisable(GLES20.GL_CULL_FACE);GLES20.glColorMask(true,true,true,true);GLES20.glUseProgram(p.id);
    }
    private static void bind(Program p,String name,int unit,int texture){GLES20.glActiveTexture(GLES20.GL_TEXTURE0+unit);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture);GLES20.glUniform1i(p.u(name),unit);}
    private void draw(Program p){
        if(p.pos<0)throw new IllegalStateException("FG missing position");
        quad.position(0);GLES20.glEnableVertexAttribArray(p.pos);GLES20.glVertexAttribPointer(p.pos,2,GLES20.GL_FLOAT,false,16,quad);
        if(p.uv>=0){quad.position(2);GLES20.glEnableVertexAttribArray(p.uv);GLES20.glVertexAttribPointer(p.uv,2,GLES20.GL_FLOAT,false,16,quad);}
        try{GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);}finally{GLES20.glDisableVertexAttribArray(p.pos);if(p.uv>=0)GLES20.glDisableVertexAttribArray(p.uv);}
    }
    private static void check(String stage){int e=GLES20.glGetError();if(e!=GLES20.GL_NO_ERROR)throw new IllegalStateException("Pair FG "+stage+" GL "+e);}
    void release(){
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
        if(npu!=null){npu.close();npu=null;}
        for(Program p:new Program[]{copy,luma,motion,refine,synth,output,resize,staticGuard})if(p!=null)p.delete();
        GLES20.glDeleteTextures(TOTAL,textures,0);GLES20.glDeleteFramebuffers(TOTAL,fbos,0);reset();
    }
}
