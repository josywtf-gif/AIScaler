package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES11Ext;
import java.nio.*;

// Original mobile frame interpolation. All resources and commands are owned by
// the existing GL thread. No JNI, DLL, cross-API copy, readback or GPU-wide wait.
final class LiteInterpolator {
    private static final String V="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    private static final String COPY="#extension GL_OES_EGL_image_external : require\nprecision highp float;varying vec2 vUV;uniform samplerExternalOES image;uniform mat4 uMatrix;void main(){gl_FragColor=texture2D(image,(uMatrix*vec4(vUV,0.,1.)).xy);}";
    private static final String OUTPUT="precision highp float;varying vec2 vUV;uniform sampler2D image,uGuard,uA,uB;uniform mat4 uMatrix;uniform vec2 uStep;uniform float uQuality,uSat,uGenerated;"+
        "vec2 fallback;vec3 qualitySample(vec2 p){float a=fallback.x,b=fallback.y;float total=min(1.,a+b);"+
        "if(total<.004)return texture2D(image,p).rgb;if(a>.996)return texture2D(uA,p).rgb;if(b>.996)return texture2D(uB,p).rgb;"+
        "vec3 src;if(a<.004)src=texture2D(uB,p).rgb;else if(b<.004)src=texture2D(uA,p).rgb;else src=mix(texture2D(uA,p).rgb,texture2D(uB,p).rgb,b/(a+b));"+
        "if(total>.996)return src;return mix(texture2D(image,p).rgb,src,total);}"+
        ImageQuality.SHADER+
        "void main(){fallback=vec2(0.);if(uGenerated>.5)fallback=texture2D(uGuard,vec2(.5)).rg;vec2 p=(uMatrix*vec4(vUV,0.,1.)).xy;vec3 c=qualitySample(p);gl_FragColor=vec4(enhance(c,c,p,uStep,uQuality,uSat),1.);}";
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private static final int RING=4;
    private static final int BUFFER_COUNT=18;
    private final int[] textures=new int[BUFFER_COUNT],fbos=new int[BUFFER_COUNT];
    // Two pairs of filtered flow buffers: never sample a render target being written.
    private int filteredForward=12,filteredBackward=13;
    private final long[] stamps=new long[RING];
    private Program copy,luma,motion,refine,consistency,synth,guard,output;
    private final int w,h,lw,lh,mw,mh,fw,fh;
    private int current=-1,frames,selectedA,selectedB,flowA=-1,flowB=-1;
    private long flowStampA=Long.MIN_VALUE,flowStampB=Long.MIN_VALUE,lastA=Long.MIN_VALUE,lastB=Long.MIN_VALUE;
    private float lastPhase=-1f,synthPhase=-1f;
    private long synthA=Long.MIN_VALUE,synthB=Long.MIN_VALUE;
    private boolean changed;
    private long lastReal=Long.MIN_VALUE;
    private boolean generatedAfterReal;
    private int droppedOriginals,skippedSynthesis;
    private long blockedA=Long.MIN_VALUE,blockedB=Long.MIN_VALUE;
    private final long[] lumaStamps=new long[RING];
    private static final class Program {
        final int id,pos,uv;
        final java.util.HashMap<String,Integer> uniforms=new java.util.HashMap<>();
        Program(String f){id=GameRenderer.link(V,f);pos=GLES20.glGetAttribLocation(id,"aPos");uv=GLES20.glGetAttribLocation(id,"aUV");}
        int u(String key){Integer v=uniforms.get(key);if(v==null){v=GLES20.glGetUniformLocation(id,key);uniforms.put(key,v);}return v;}
        void delete(){GLES20.glDeleteProgram(id);}
    }
    LiteInterpolator(int width,int height){
        w=width;h=height;lw=Math.max(1,(w+AIFrameGen.LUMA_DIVISOR-1)/AIFrameGen.LUMA_DIVISOR);lh=Math.max(1,(h+AIFrameGen.LUMA_DIVISOR-1)/AIFrameGen.LUMA_DIVISOR);mw=Math.max(1,(w+AIFrameGen.COARSE_BLOCK-1)/AIFrameGen.COARSE_BLOCK);mh=Math.max(1,(h+AIFrameGen.COARSE_BLOCK-1)/AIFrameGen.COARSE_BLOCK);fw=Math.max(1,(w+AIFrameGen.FINE_BLOCK-1)/AIFrameGen.FINE_BLOCK);fh=Math.max(1,(h+AIFrameGen.FINE_BLOCK-1)/AIFrameGen.FINE_BLOCK);
        quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
        try{
            copy=new Program(COPY);luma=new Program(AIFrameGen.LUMA);motion=new Program(AIFrameGen.MOTION);refine=new Program(AIFrameGen.REFINE);consistency=new Program(AIFrameGen.CONSISTENCY);synth=new Program(AIFrameGen.SYNTH);guard=new Program(AIFrameGen.GUARD);output=new Program(OUTPUT);
            GLES20.glGenTextures(BUFFER_COUNT,textures,0);GLES20.glGenFramebuffers(BUFFER_COUNT,fbos,0);
            for(int i=0;i<BUFFER_COUNT;i++){
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,textures[i]);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,i==15?1:i<RING||i==14?w:i<2*RING?lw:i<10?mw:fw,i==15?1:i<RING||i==14?h:i<2*RING?lh:i<10?mh:fh,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbos[i]);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,textures[i],0);
                if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("Lite FG framebuffer");
            }
        }catch(RuntimeException e){release();throw e;}finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    void reset(){current=-1;frames=0;flowA=flowB=-1;flowStampA=flowStampB=Long.MIN_VALUE;filteredForward=12;filteredBackward=13;lastA=lastB=Long.MIN_VALUE;lastPhase=synthPhase=-1f;synthA=synthB=lastReal=Long.MIN_VALUE;generatedAfterReal=false;droppedOriginals=skippedSynthesis=0;blockedA=blockedB=Long.MIN_VALUE;java.util.Arrays.fill(lumaStamps,Long.MIN_VALUE);changed=false;}
    boolean ready(){return frames>0;}
    void capture(int external,float[] matrix,long timestamp){
        current=(current+1)%RING;
        if(frames==RING&&stamps[current]>lastReal&&lastReal!=Long.MIN_VALUE)droppedOriginals++;
        try{
            target(current,w,h,copy);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,external);
            GLES20.glUniform1i(copy.u("image"),0);GLES20.glUniformMatrix4fv(copy.u("uMatrix"),1,false,matrix,0);draw(copy);
            // Luma is built only for pairs that actually need synthesis.
            lumaStamps[current]=Long.MIN_VALUE;
            stamps[current]=timestamp;frames=Math.min(RING,frames+1);
            int err=GLES20.glGetError();if(err!=GLES20.GL_NO_ERROR)throw new IllegalStateException("Lite FG GL "+err);
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);}
    }
    private int index(long stamp){
        for(int i=0;i<frames;i++){int j=(current-i+RING)%RING;if(stamps[j]==stamp)return j;}return -1;
    }
    private float choose(int a,int b,float phase){
        phase=Float.isFinite(phase)?Math.max(0f,Math.min(1f,phase)):0f;
        selectedA=a;selectedB=b;
        changed=lastA!=stamps[a]||lastB!=stamps[b]||Math.abs(phase-lastPhase)>.001f;
        return phase;
    }
    float select(long timestamp,long slot,boolean nearDouble,boolean fixed,boolean scheduled,double ratio){
        if(!scheduled&&lastPhase>=0f){int a=index(lastA),b=index(lastB);if(a>=0&&b>=0)return choose(a,b,lastPhase);}
        int oldest=(current-frames+1+RING)%RING;
        int a=index(lastReal);
        if(a<0){
            // Startup or overrun: begin from the oldest retained original, never a synthetic.
            return choose(oldest,oldest,0f);
        }
        if(a==current)return choose(a,a,0f);
        int b=(a+1)%RING;
        int action=OriginalCadence.choose(stamps[a],stamps[b],timestamp,slot,generatedAfterReal,fixed,nearDouble,ratio);
        // Count each rejected pair once, not every VSync. A due original always wins.
        if(scheduled&&action==OriginalCadence.HOLD&&timestamp>stamps[a]&&!OriginalCadence.allowSynthesis(stamps[a],stamps[b],timestamp,ratio)
            &&(blockedA!=stamps[a]||blockedB!=stamps[b])){
            skippedSynthesis++;blockedA=stamps[a];blockedB=stamps[b];
        }
        if(action==OriginalCadence.ORIGINAL){
            // Only discard stale originals if the bounded ring is already falling behind.
            while(b!=current&&timestamp-stamps[b]>AIFrameGen.STALE_ORIGINAL){
                int next=(b+1)%RING;if(stamps[next]>timestamp)break;
                droppedOriginals++;b=next;
            }
            return choose(b,b,0f);
        }
        if(action==OriginalCadence.SYNTH)return choose(a,b,OriginalCadence.phase(stamps[a],stamps[b],timestamp,nearDouble));
        // Never go backwards from a midpoint to its older source on an underrun.
        if(generatedAfterReal&&lastPhase>0f){int x=index(lastA),y=index(lastB);if(x>=0&&y>=0)return choose(x,y,lastPhase);}
        return choose(a,a,0f);
    }
    int takeSkippedSynthesis(){int n=skippedSynthesis;skippedSynthesis=0;return n;}
    boolean changed(){return changed;}
    int takeDroppedOriginals(){int n=droppedOriginals;droppedOriginals=0;return n;}
    void presented(float phase){
        lastA=stamps[selectedA];lastB=stamps[selectedB];lastPhase=phase;
        if(phase<=.001f){if(lastReal!=lastA){lastReal=lastA;generatedAfterReal=false;}}
        else generatedAfterReal=true;
    }
    private void ensureLuma(int i){
        if(lumaStamps[i]==stamps[i])return;
        target(RING+i,lw,lh,luma);bind(luma,"image",0,textures[i]);GLES20.glUniform2f(luma.u("uStep"),1f/w,1f/h);draw(luma);
        lumaStamps[i]=stamps[i];
    }
    private void bindHistory(Program p,int unit,int history,float weight,float scale,float sign){
        bind(p,"uHistory",unit,textures[history]);
        GLES20.glUniform1f(p.u("uHistoryWeight"),weight);GLES20.glUniform1f(p.u("uHistoryScale"),scale);GLES20.glUniform1f(p.u("uHistorySign"),sign);
    }
    private void flow(int a,int b,int raw,int fine,int filtered,int history,float historyWeight,float historyScale,float historySign){
        target(raw,mw,mh,motion);bind(motion,"a",0,textures[RING+a]);bind(motion,"b",1,textures[RING+b]);GLES20.glUniform2f(motion.u("uStep"),1f/lw,1f/lh);bindHistory(motion,2,history,historyWeight,historyScale,historySign);draw(motion);
        target(fine,fw,fh,refine);bind(refine,"a",0,textures[a]);bind(refine,"b",1,textures[b]);bind(refine,"seed",2,textures[raw]);GLES20.glUniform2f(refine.u("uStep"),1f/lw,1f/lh);GLES20.glUniform2f(refine.u("uPixel"),1f/w,1f/h);draw(refine);
        target(filtered,fw,fh,consistency);bind(consistency,"image",0,textures[fine]);bind(consistency,"uHistory",1,textures[history]);
        GLES20.glUniform2f(consistency.u("uStep"),1f/fw,1f/fh);GLES20.glUniform2f(consistency.u("uFlowStep"),1f/lw,1f/lh);
        GLES20.glUniform1f(consistency.u("uHistoryWeight"),historyWeight);GLES20.glUniform1f(consistency.u("uHistoryScale"),historyScale);GLES20.glUniform1f(consistency.u("uHistorySign"),historySign);draw(consistency);
    }
    void estimate(){
        if(selectedA==selectedB)return;
        if(flowA==selectedA&&flowB==selectedB&&flowStampA==stamps[selectedA]&&flowStampB==stamps[selectedB])return;
        try{
            ensureLuma(selectedA);ensureLuma(selectedB);
            // Use history only for adjacent pairs with comparable time intervals.
            long dt=stamps[selectedB]-stamps[selectedA];
            boolean adjacent=flowStampB==stamps[selectedA]&&flowStampA!=Long.MIN_VALUE&&flowStampB>flowStampA&&flowStampB-flowStampA<=AIFrameGen.MAX_PAIR&&dt>0&&dt<=AIFrameGen.MAX_PAIR;
            float scale=adjacent?(float)((double)dt/(flowStampB-flowStampA)):1f;
            boolean historyValid=adjacent&&scale>=AIFrameGen.TEMPORAL_RATIO_MIN&&scale<=AIFrameGen.TEMPORAL_RATIO_MAX;
            int nextForward=filteredForward==12?16:12,nextBackward=filteredBackward==13?17:13;
            float historyWeight=historyValid?1f:0f;
            // Reproject to the previous anchor; direction is opposite for the backward field.
            flow(selectedA,selectedB,8,10,nextForward,filteredForward,historyWeight,historyValid?scale:1f,-1f);
            flow(selectedB,selectedA,9,11,nextBackward,filteredBackward,historyWeight,historyValid?scale:1f,1f);
            filteredForward=nextForward;filteredBackward=nextBackward;
            flowA=selectedA;flowB=selectedB;flowStampA=stamps[selectedA];flowStampB=stamps[selectedB];
            int err=GLES20.glGetError();if(err!=GLES20.GL_NO_ERROR)throw new IllegalStateException("Lite FG motion "+err);
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);}
    }
    void render(float phase,float[] crop,float q,float s,int x,int y,int width,int height){
        phase=Float.isFinite(phase)?Math.max(0f,Math.min(1f,phase)):0f;
        int tex=textures[phase>=.999f?selectedB:selectedA];
        if(phase>.001f&&phase<.999f&&selectedA!=selectedB&&stamps[selectedB]-stamps[selectedA]<=AIFrameGen.MAX_PAIR){
            if(synthA!=stamps[selectedA]||synthB!=stamps[selectedB]||Math.abs(synthPhase-phase)>.0001f){
                try{
                    target(14,w,h,synth);bind(synth,"image",0,textures[selectedB]);bind(synth,"prevImage",1,textures[selectedA]);bind(synth,"uForward",2,textures[filteredForward]);bind(synth,"uBackward",3,textures[filteredBackward]);
                    GLES20.glUniform1f(synth.u("uPhase"),phase);GLES20.glUniform2f(synth.u("uFlowStep"),1f/lw,1f/lh);draw(synth);
                    // Validate full-frame brightness loss before allowing a generated image to reach the output.
                    target(15,1,1,guard);bind(guard,"a",0,textures[selectedA]);bind(guard,"b",1,textures[selectedB]);bind(guard,"generated",2,textures[14]);GLES20.glUniform1f(guard.u("uPhase"),phase);draw(guard);
                    int err=GLES20.glGetError();if(err!=GLES20.GL_NO_ERROR)throw new IllegalStateException("FG synthesis GL "+err);
                    synthA=stamps[selectedA];synthB=stamps[selectedB];synthPhase=phase;
                }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
            }
            tex=textures[14];
        }
        GLES20.glViewport(x,y,width,height);GLES20.glUseProgram(output.id);bind(output,"image",0,tex);
        bind(output,"uGuard",1,textures[15]);bind(output,"uA",2,textures[selectedA]);bind(output,"uB",3,textures[selectedB]);GLES20.glUniform1f(output.u("uGenerated"),tex==textures[14]?1f:0f);
        GLES20.glUniformMatrix4fv(output.u("uMatrix"),1,false,crop,0);GLES20.glUniform2f(output.u("uStep"),1f/w,1f/h);GLES20.glUniform1f(output.u("uQuality"),q);GLES20.glUniform1f(output.u("uSat"),s);
        draw(output);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
    }
    private void target(int i,int w,int h,Program p){
        // No render target may remain bound as an input on any unit used by FG.
        for(int unit=0;unit<4;unit++){GLES20.glActiveTexture(GLES20.GL_TEXTURE0+unit);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,0);}
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbos[i]);GLES20.glViewport(0,0,w,h);
        GLES20.glDisable(GLES20.GL_BLEND);GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glDisable(GLES20.GL_DEPTH_TEST);GLES20.glDisable(GLES20.GL_STENCIL_TEST);GLES20.glDisable(GLES20.GL_CULL_FACE);GLES20.glColorMask(true,true,true,true);
        GLES20.glUseProgram(p.id);
    }
    private static void bind(Program p,String name,int unit,int texture){GLES20.glActiveTexture(GLES20.GL_TEXTURE0+unit);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture);GLES20.glUniform1i(p.u(name),unit);}
    private void draw(Program p){
        // A linked shader may optimize away an unused attribute (GUARD has no UV input).
        if(p.pos<0)throw new IllegalStateException("FG missing position attribute");
        quad.position(0);GLES20.glEnableVertexAttribArray(p.pos);GLES20.glVertexAttribPointer(p.pos,2,GLES20.GL_FLOAT,false,16,quad);
        if(p.uv>=0){
            quad.position(2);GLES20.glEnableVertexAttribArray(p.uv);GLES20.glVertexAttribPointer(p.uv,2,GLES20.GL_FLOAT,false,16,quad);
        }
        try{GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);}
        finally{
            GLES20.glDisableVertexAttribArray(p.pos);
            if(p.uv>=0)GLES20.glDisableVertexAttribArray(p.uv);
        }
    }
    void release(){
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
        for(Program p:new Program[]{copy,luma,motion,refine,consistency,synth,guard,output})if(p!=null)p.delete();
        GLES20.glDeleteTextures(BUFFER_COUNT,textures,0);GLES20.glDeleteFramebuffers(BUFFER_COUNT,fbos,0);reset();
    }
}
