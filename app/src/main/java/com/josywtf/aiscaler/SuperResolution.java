package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES30;
import android.opengl.GLES11Ext;
import java.nio.*;

/** Bounded SGSR1 presentation, with the original FSR path as compatibility fallback. */
final class SuperResolution {
    private static final String VERTEX="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    static final float[] IDENTITY={1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private Program output2D,outputOes,easu2D,easuOes,bypass2D,bypassOes;
    private Program gsr2D,gsrOes;
    private boolean gsrFailed,gsrProbe;
    private int gsrPasses,gsrHits,gsrGenerated,gsrWidth,gsrHeight;
    private int framebuffer,texture,width,height,sharpFramebuffer,sharpTexture;
    private int sharpLevel=-1;private boolean sharpGenerated;
    private boolean failed;private String failureMessage;
    private int cachedInput;private boolean cachedRgba;private int cachedSw,cachedSh;
    private final float[] cachedMatrix=new float[16],cachedCrop=new float[16];
    private final int[] ids=new int[1];
    private int easuPasses,easuHits,rcasPasses,generatedPasses;
    private static final int QW=32,QH=18,QBYTES=QW*QH*4;
    private Program qualityProbe;private int qTex,qFbo,qPbo;private long qFence,nextQualityProbe;
    private int qSamples,qPixels,qDelta,qClipped,qChanged,qDrops,qOriginalSamples,qGeneratedSamples;private boolean qFailed,qLastGenerated;
    String takeStats(){
        String s=" sr_algorithm="+(gsrFailed?"fsr_fallback":"sgsr1")+" sr_sgsr_passes="+gsrPasses+" sr_sgsr_hits="+gsrHits+" sr_sgsr_generated="+gsrGenerated+" sr_sgsr_internal="+gsrWidth+"x"+gsrHeight+" sr_easu_passes="+easuPasses+" sr_easu_hits="+easuHits+" sr_rcas_passes="+rcasPasses+" sr_generated_passes="+generatedPasses+" sr_internal="+width+"x"+height
            +" quality_probe="+(qFailed?"unavailable":qualityProbe==null?"inactive":"async")+" quality_samples="+qSamples+" quality_probe_drops="+qDrops
            +" quality_original_samples="+qOriginalSamples+" quality_generated_samples="+qGeneratedSamples
            +" quality_filter="+(gsrProbe?"sgsr1":"rcas")+" quality_rcas_delta_permille="+(qPixels==0?-1:qDelta*1000L/(255L*qPixels))+" quality_rcas_clip_permille="+(qPixels==0?-1:qClipped*1000L/qPixels)+" quality_rcas_changed_permille="+(qPixels==0?-1:qChanged*1000L/qPixels);
        gsrPasses=gsrHits=gsrGenerated=0;easuPasses=easuHits=rcasPasses=generatedPasses=qSamples=qPixels=qDelta=qClipped=qChanged=qDrops=qOriginalSamples=qGeneratedSamples=0;return s;
    }
    SuperResolution(boolean rgba){
        quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
        output2D=new Program(RgbaCapture.sampler2D(AIQuality.OUTPUT));
        try{if(!rgba)outputOes=new Program(AIQuality.OUTPUT);}
        catch(RuntimeException e){release();throw e;}
    }
    private static final class Program {
        final int id,pos,uv,image,matrix,crop,step,outputStep,quality,sat,post,generated;
        Program(String f){id=GameRenderer.link(VERTEX,f);pos=GLES20.glGetAttribLocation(id,"aPos");uv=GLES20.glGetAttribLocation(id,"aUV");
            image=u("image");matrix=u("uMatrix");crop=u("uCrop");step=u("uStep");outputStep=u("uOutputStep");quality=u("uQuality");sat=u("uSat");post=u("uPost");generated=u("uGenerated");}
        private int u(String name){return GLES20.glGetUniformLocation(id,name);}
        void delete(){GLES20.glDeleteProgram(id);}
    }
    private boolean ensureTarget(int w,int h){
        if(texture!=0&&w==width&&h==height)return false;
        releaseTarget();
        GLES20.glGenTextures(1,ids,0);texture=ids[0];
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,w,h,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
        GLES20.glGenFramebuffers(1,ids,0);framebuffer=ids[0];
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,framebuffer);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,texture,0);
        int status=GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER),error=GLES20.glGetError();
        if(texture==0||framebuffer==0||status!=GLES20.GL_FRAMEBUFFER_COMPLETE||error!=GLES20.GL_NO_ERROR)throw new IllegalStateException("EASU target: "+status+" / "+error);
        width=w;height=h;return true;
    }
    private void ensureSharpTarget(){
        if(sharpTexture!=0)return;
        GLES20.glGenTextures(1,ids,0);sharpTexture=ids[0];GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,sharpTexture);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,width,height,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
        GLES20.glGenFramebuffers(1,ids,0);sharpFramebuffer=ids[0];GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,sharpFramebuffer);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,sharpTexture,0);
        if(sharpTexture==0||sharpFramebuffer==0||GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE||GLES20.glGetError()!=GLES20.GL_NO_ERROR)throw new IllegalStateException("RCAS target");
    }
    void render(int input,boolean rgba,float[] matrix,float[] crop,int sw,int sh,int level,float sat,int grade,int x,int y,int w,int h,boolean unchanged,boolean generated,boolean logging,boolean hot,GpuDiagnostics diagnostics){
        if(w<=0||h<=0){invalidate();return;}
        int target=rgba?GLES20.GL_TEXTURE_2D:GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
        float px=1f/Math.max(1,Math.round(sw*Math.abs(matrix[0]))),py=1f/Math.max(1,Math.round(sh*Math.abs(matrix[5])));
        float strength=AIQuality.strength(level);
        boolean upscale=AIQuality.needsEasu(level,w,h,crop[0]/px,crop[5]/py);
        if(!upscale){releaseTarget();gsrWidth=gsrHeight=0;}
        if(upscale&&!gsrFailed){
            try{
                renderGsr(input,rgba,matrix,crop,sw,sh,level,sat,grade,x,y,w,h,unchanged,generated,logging,hot,px,py,strength,diagnostics);
                return;
            }catch(RuntimeException failure){
                gsrFailed=true;releaseTarget();releaseQualityProbe();gsrWidth=gsrHeight=0;
                android.util.Log.w("AIScaler","SGSR unavailable; using FSR compatibility path",failure);
                GLES20.glGetError();
            }
        }
        if(level==0)failed=false;
        boolean reconstructed=false,internalRcas=false;
        if(upscale&&!failed){
            try{
                Program easu=rgba?easu2D:easuOes;
                if(easu==null){easu=new Program(rgba?RgbaCapture.sampler2D(AIQuality.EASU):AIQuality.EASU);if(rgba)easu2D=easu;else easuOes=easu;}
                float scale=AIQuality.sgsrScale(w,h,crop[0]/px,crop[5]/py,hot);
                int ew=Math.max(1,Math.round(w*scale)),eh=Math.max(1,Math.round(h*scale));
                boolean newTarget=ensureTarget(ew,eh);
                boolean reuse=unchanged&&!newTarget&&cachedInput!=0&&cachedRgba==rgba&&cachedSw==sw&&cachedSh==sh
                        &&java.util.Arrays.equals(cachedMatrix,matrix)&&java.util.Arrays.equals(cachedCrop,crop);
                if(!reuse){
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,framebuffer);
                    GLES20.glViewport(0,0,ew,eh);
                    draw(easu,target,input,matrix,crop,px,py,px,py,0f,1f,0,false,7,diagnostics);easuPasses++;
                    if(newTarget){int error=GLES20.glGetError();if(error!=GLES20.GL_NO_ERROR)throw new IllegalStateException("EASU draw: "+error);}
                    cachedInput=input;cachedRgba=rgba;cachedSw=sw;cachedSh=sh;sharpLevel=-1;
                    System.arraycopy(matrix,0,cachedMatrix,0,16);System.arraycopy(crop,0,cachedCrop,0,16);
                }else easuHits++;
                // Sharpen at the same bounded resolution; the final native draw only scales and grades.
                if(ew!=w||eh!=h){
                    ensureSharpTarget();
                    if(sharpLevel!=level||sharpGenerated!=generated){
                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,sharpFramebuffer);GLES20.glViewport(0,0,ew,eh);
                        draw(output2D,GLES20.GL_TEXTURE_2D,texture,IDENTITY,IDENTITY,1f/ew,1f/eh,1f/ew,1f/eh,strength,1f,0,generated,8,diagnostics);
                        sharpLevel=level;sharpGenerated=generated;rcasPasses++;if(generated)generatedPasses++;
                    }
                    internalRcas=true;
                }
                // Only change source after a successful pass.
                input=internalRcas?sharpTexture:texture;rgba=true;target=GLES20.GL_TEXTURE_2D;matrix=crop=IDENTITY;px=1f/ew;py=1f/eh;reconstructed=true;
            }catch(RuntimeException failure){
                failed=true;failureMessage=failure.toString();releaseTarget();
                android.util.Log.w("AIScaler","FSR EASU unavailable; using ordinary presentation",failure);
            }
        }
        if(failed)strength=0f;
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
        GLES20.glViewport(x,y,w,h);
        float ox=reconstructed?px:crop[0]/w,oy=reconstructed?py:crop[5]/h;
        Program output=rgba?output2D:outputOes;
        float outputStrength=internalRcas?0f:strength;
        if(outputStrength==0f){
            Program bypass=rgba?bypass2D:bypassOes;
            if(bypass==null){try{bypass=new Program(rgba?RgbaCapture.sampler2D(AIQuality.OUTPUT_BYPASS):AIQuality.OUTPUT_BYPASS);if(rgba)bypass2D=bypass;else bypassOes=bypass;}catch(RuntimeException failure){bypass=output;if(rgba)bypass2D=output;else bypassOes=output;}}
            output=bypass;
        }
        draw(output,target,input,matrix,crop,px,py,ox,oy,outputStrength,sat,grade,generated,outputStrength>0f?8:5,diagnostics);
        if(outputStrength>0f){rcasPasses++;if(generated)generatedPasses++;}
        if(logging)sampleQuality(internalRcas?texture:input,rgba,matrix,crop,px,py,ox,oy,strength,generated,false,diagnostics);else if(qualityProbe!=null)releaseQualityProbe();
    }
    private void renderGsr(int input,boolean rgba,float[] matrix,float[] crop,int sw,int sh,int level,float sat,int grade,int x,int y,int w,int h,boolean unchanged,boolean generated,boolean logging,boolean hot,float px,float py,float strength,GpuDiagnostics diagnostics){
        Program gsr=rgba?gsr2D:gsrOes;boolean newProgram=gsr==null;
        if(newProgram){gsr=new Program(rgba?RgbaCapture.sampler2D(AIQuality.SGSR):AIQuality.SGSR);if(rgba)gsr2D=gsr;else gsrOes=gsr;}
        int target=rgba?GLES20.GL_TEXTURE_2D:GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
        float scale=AIQuality.sgsrScale(w,h,crop[0]/px,crop[5]/py,hot);
        int ew=Math.max(1,Math.round(w*scale)),eh=Math.max(1,Math.round(h*scale));
        gsrWidth=ew;gsrHeight=eh;
        if(ew==w&&eh==h){
            releaseTarget();GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glViewport(x,y,w,h);
            draw(gsr,target,input,matrix,crop,px,py,px,py,strength,sat,grade,generated,10,diagnostics);
            gsrPasses++;if(generated)gsrGenerated++;
            if(newProgram&&GLES20.glGetError()!=GLES20.GL_NO_ERROR)throw new IllegalStateException("SGSR direct draw");
        }else{
            boolean newTarget=ensureTarget(ew,eh);
            boolean reuse=unchanged&&!newTarget&&cachedInput==input&&cachedRgba==rgba&&cachedSw==sw&&cachedSh==sh&&sharpLevel==level&&sharpGenerated==generated
                    &&java.util.Arrays.equals(cachedMatrix,matrix)&&java.util.Arrays.equals(cachedCrop,crop);
            if(!reuse){
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,framebuffer);GLES20.glViewport(0,0,ew,eh);
                draw(gsr,target,input,matrix,crop,px,py,px,py,strength,1f,0,generated,10,diagnostics);
                if((newTarget||newProgram)&&GLES20.glGetError()!=GLES20.GL_NO_ERROR)throw new IllegalStateException("SGSR target draw");
                cachedInput=input;cachedRgba=rgba;cachedSw=sw;cachedSh=sh;sharpLevel=level;sharpGenerated=generated;
                System.arraycopy(matrix,0,cachedMatrix,0,16);System.arraycopy(crop,0,cachedCrop,0,16);
                gsrPasses++;if(generated)gsrGenerated++;
            }else gsrHits++;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glViewport(x,y,w,h);
            if(bypass2D==null){try{bypass2D=new Program(RgbaCapture.sampler2D(AIQuality.OUTPUT_BYPASS));}catch(RuntimeException e){bypass2D=output2D;}}
            draw(bypass2D,GLES20.GL_TEXTURE_2D,texture,IDENTITY,IDENTITY,1f/ew,1f/eh,1f/ew,1f/eh,0f,sat,grade,generated,5,diagnostics);
        }
        if(logging)sampleQuality(input,rgba,matrix,crop,px,py,px,py,strength,generated,true,diagnostics);
        else if(qualityProbe!=null)releaseQualityProbe();
    }
    String takeFailure(){String message=failureMessage;failureMessage=null;return message;}
    private void draw(Program p,int target,int input,float[] matrix,float[] crop,float px,float py,float ox,float oy,float strength,float sat,int grade,boolean generated,int stage,GpuDiagnostics diagnostics){
        GLES20.glUseProgram(p.id);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(target,input);
        GLES20.glUniform1i(p.image,0);GLES20.glUniformMatrix4fv(p.matrix,1,false,matrix,0);GLES20.glUniformMatrix4fv(p.crop,1,false,crop,0);
        if(p.step>=0)GLES20.glUniform2f(p.step,px,py);if(p.outputStep>=0)GLES20.glUniform2f(p.outputStep,ox,oy);
        if(p.quality>=0)GLES20.glUniform1f(p.quality,strength);if(p.sat>=0)GLES20.glUniform1f(p.sat,sat);if(p.post>=0)GLES20.glUniform1f(p.post,grade);if(p.generated>=0)GLES20.glUniform1f(p.generated,generated?1f:0f);
        quad.position(0);GLES20.glEnableVertexAttribArray(p.pos);GLES20.glVertexAttribPointer(p.pos,2,GLES20.GL_FLOAT,false,16,quad);
        if(p.uv>=0){quad.position(2);GLES20.glEnableVertexAttribArray(p.uv);GLES20.glVertexAttribPointer(p.uv,2,GLES20.GL_FLOAT,false,16,quad);}
        int query=diagnostics.beginPass(stage);
        try{GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);}
        finally{if(query!=0)diagnostics.endPass();GLES20.glDisableVertexAttribArray(p.pos);if(p.uv>=0)GLES20.glDisableVertexAttribArray(p.uv);}
    }
    private void sampleQuality(int input,boolean rgba,float[] matrix,float[] crop,float px,float py,float ox,float oy,float strength,boolean generated,boolean useGsr,GpuDiagnostics diagnostics){
        if(qFailed)return;
        if(qualityProbe!=null&&gsrProbe!=useGsr)releaseQualityProbe();
        try{
            if(qFence!=0){
                int state=GLES30.glClientWaitSync(qFence,0,0);
                if(state==GLES30.GL_TIMEOUT_EXPIRED)return;
                if(state!=GLES30.GL_ALREADY_SIGNALED&&state!=GLES30.GL_CONDITION_SATISFIED)throw new IllegalStateException("quality probe fence");
                GLES30.glDeleteSync(qFence);qFence=0;GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,qPbo);
                java.nio.Buffer b=GLES30.glMapBufferRange(GLES30.GL_PIXEL_PACK_BUFFER,0,QBYTES,GLES30.GL_MAP_READ_BIT);
                if(!(b instanceof ByteBuffer))throw new IllegalStateException("quality probe map");
                try{ByteBuffer data=(ByteBuffer)b;for(int i=0;i<QBYTES;i+=4){qDelta+=data.get(i)&255;if((data.get(i+1)&255)>127)qClipped++;if((data.get(i+2)&255)>127)qChanged++;}qSamples++;if(qLastGenerated)qGeneratedSamples++;else qOriginalSamples++;qPixels+=QW*QH;}
                finally{if(!GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER))throw new IllegalStateException("quality probe unmap");}
            }
            long now=android.os.SystemClock.elapsedRealtime();if(!rgba||strength<=0f||now<nextQualityProbe)return;
            if(qualityProbe!=null&&generated==qLastGenerated&&now-nextQualityProbe<150)return;
            nextQualityProbe=now+2000;
            if(qualityProbe==null){
                gsrProbe=useGsr;qualityProbe=new Program(RgbaCapture.sampler2D(useGsr?AIQuality.SGSR_PROBE:AIQuality.QUALITY_PROBE));
                GLES20.glGenTextures(1,ids,0);qTex=ids[0];GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,qTex);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,QW,QH,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
                GLES20.glGenFramebuffers(1,ids,0);qFbo=ids[0];GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,qFbo);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,qTex,0);
                if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("quality probe FBO");
                GLES30.glGenBuffers(1,ids,0);qPbo=ids[0];GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,qPbo);GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER,QBYTES,null,GLES30.GL_STREAM_READ);
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,qFbo);GLES20.glViewport(0,0,QW,QH);
            draw(qualityProbe,GLES20.GL_TEXTURE_2D,input,matrix,crop,px,py,ox,oy,strength,1f,0,generated,9,diagnostics);
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,qPbo);GLES30.glReadPixels(0,0,QW,QH,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,0);
            qLastGenerated=generated;qFence=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
            if(qFence==0||GLES20.glGetError()!=GLES20.GL_NO_ERROR)throw new IllegalStateException("quality probe readback");
        }catch(RuntimeException|LinkageError failure){qFailed=true;qDrops++;releaseQualityProbe();GLES20.glGetError();}
        finally{GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    private void releaseQualityProbe(){
        if(qFence!=0){GLES30.glDeleteSync(qFence);qFence=0;}
        if(qPbo!=0){ids[0]=qPbo;GLES30.glDeleteBuffers(1,ids,0);qPbo=0;}
        if(qFbo!=0){ids[0]=qFbo;GLES20.glDeleteFramebuffers(1,ids,0);qFbo=0;}
        if(qTex!=0){ids[0]=qTex;GLES20.glDeleteTextures(1,ids,0);qTex=0;}
        if(qualityProbe!=null){qualityProbe.delete();qualityProbe=null;}
    }
    void invalidate(){cachedInput=0;sharpLevel=-1;}
    private void releaseTarget(){
        invalidate();
        if(framebuffer!=0){ids[0]=framebuffer;GLES20.glDeleteFramebuffers(1,ids,0);framebuffer=0;}
        if(texture!=0){ids[0]=texture;GLES20.glDeleteTextures(1,ids,0);texture=0;}
        if(sharpFramebuffer!=0){ids[0]=sharpFramebuffer;GLES20.glDeleteFramebuffers(1,ids,0);sharpFramebuffer=0;}
        if(sharpTexture!=0){ids[0]=sharpTexture;GLES20.glDeleteTextures(1,ids,0);sharpTexture=0;}
        width=height=0;
    }
    void release(){
        releaseQualityProbe();releaseTarget();
        for(Program p:new Program[]{gsr2D,gsrOes,output2D,outputOes,easu2D,easuOes,bypass2D==output2D?null:bypass2D,bypassOes==outputOes?null:bypassOes})if(p!=null)p.delete();
        gsr2D=gsrOes=output2D=outputOes=easu2D=easuOes=bypass2D=bypassOes=null;
    }
}
