package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES11Ext;
import java.nio.*;
import java.util.Arrays;

/** Normal: existing one draw. FSR1: isolated EASU target only when upscaling, then RCAS. */
final class SuperResolution {
    private static final String VERTEX="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    static final float[] IDENTITY={1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private Program output2D,outputOes,bypass2D,bypassOes,easu2D,easuOes,rcas2D,rcasOes;
    private int framebuffer,texture,width,height;
    private final int[] ids=new int[1];
    private boolean fsrFailed;private String failureMessage;
    private final FsrReuse easuReuse=new FsrReuse();
    void invalidateReuse(){easuReuse.invalidate();}
    SuperResolution(boolean rgba){
        quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
        try{
            output2D=new Program(RgbaCapture.sampler2D(AIQuality.OUTPUT));
            bypass2D=new Program(RgbaCapture.sampler2D(AIQuality.OUTPUT_BYPASS));
            if(!rgba){outputOes=new Program(AIQuality.OUTPUT);bypassOes=new Program(AIQuality.OUTPUT_BYPASS);}
        }
        catch(RuntimeException e){release();throw e;}
    }
    private static final class Program {
        final int id,pos,uv,image,matrix,crop,step,outputStep,quality,sat,post;
        // Uniform values belong to this private GL program and survive glUseProgram.
        // Cache by value, not array identity (the producer reuses its matrices).
        final float[] lastMatrix=new float[16],lastCrop=new float[16];
        boolean uniformsSet;
        float lastPx,lastPy,lastOutputX,lastOutputY,lastQuality,lastSat,lastPost;
        Program(String f){id=GameRenderer.link(VERTEX,f);pos=GLES20.glGetAttribLocation(id,"aPos");uv=GLES20.glGetAttribLocation(id,"aUV");
            image=u("image");matrix=u("uMatrix");crop=u("uCrop");step=u("uStep");outputStep=u("uOutputStep");quality=u("uQuality");sat=u("uSat");post=u("uPost");}
        private int u(String name){return GLES20.glGetUniformLocation(id,name);}
        void delete(){GLES20.glDeleteProgram(id);}
    }
    void render(int input,boolean rgba,float[] matrix,float[] crop,int sw,int sh,int level,int qualityMode,float sat,int grade,int x,int y,int w,int h,GpuDiagnostics diagnostics,long heldOriginal){
        if(w<=0||h<=0)return;
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glViewport(x,y,w,h);
        GLES20.glDisable(GLES20.GL_BLEND);GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glDisable(GLES20.GL_DEPTH_TEST);GLES20.glDisable(GLES20.GL_STENCIL_TEST);GLES20.glDisable(GLES20.GL_CULL_FACE);GLES20.glDisable(GLES20.GL_DITHER);GLES20.glColorMask(true,true,true,true);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,0);
        int target=rgba?GLES20.GL_TEXTURE_2D:GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
        float px=1f/Math.max(1,Math.round(sw*Math.abs(matrix[0]))),py=1f/Math.max(1,Math.round(sh*Math.abs(matrix[5])));
        boolean fsr=AIQuality.fsrActive(qualityMode,level);
        if(!fsr){if(texture!=0||framebuffer!=0)releaseTarget();fsrFailed=false;float strength=AIQuality.mode(qualityMode)==AIQuality.NORMAL?AIQuality.strength(level):0f;
            Program output=strength>0f?(rgba?output2D:outputOes):(rgba?bypass2D:bypassOes);
            draw(output,target,input,matrix,crop,px,py,w,h,strength,sat,grade,diagnostics);return;}
        if(!fsrFailed){
            try{
                float strength=AIQuality.fsrStrength(level);
                boolean upscale=AIQuality.needsEasu(w,h,crop[0]/px,crop[5]/py);
                Program finalProgram=fsrProgram(false,rgba||upscale);
                if(upscale){
                    Program easu=fsrProgram(true,rgba);
                    boolean newTarget=ensureTarget(w,h);
                    // Only renderer-owned immutable LSFG real slots are eligible.
                    // Never reuse a synthetic AHB or mutable direct capture texture.
                    if(!easuReuse.matches(heldOriginal,input,w,h,px,py,strength,matrix,crop)){
                        easuReuse.invalidate();
                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,framebuffer);GLES20.glViewport(0,0,w,h);
                        draw(easu,target,input,matrix,crop,px,py,w,h,strength,1f,0,diagnostics);
                        if(newTarget){int error=GLES20.glGetError();if(error!=GLES20.GL_NO_ERROR)throw new IllegalStateException("FSR EASU draw: "+error);}
                        easuReuse.record(heldOriginal,input,w,h,px,py,strength,matrix,crop);
                    }
                }else releaseTarget();
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glViewport(x,y,w,h);
                draw(finalProgram,upscale?GLES20.GL_TEXTURE_2D:target,upscale?texture:input,upscale?IDENTITY:matrix,upscale?IDENTITY:crop,upscale?1f/w:px,upscale?1f/h:py,w,h,strength,sat,grade,diagnostics);
                return;
            }catch(RuntimeException failure){
                fsrFailed=true;failureMessage=failure.toString();releaseTarget();
                android.util.Log.w("AIScaler","FSR1 unavailable; neutral presentation",failure);
            }
        }
        // Never substitute the other quality algorithm on failure.
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glViewport(x,y,w,h);
        draw(rgba?bypass2D:bypassOes,target,input,matrix,crop,px,py,w,h,0f,sat,grade,diagnostics);
    }
    private Program fsrProgram(boolean easu,boolean rgba){
        Program p=easu?(rgba?easu2D:easuOes):(rgba?rcas2D:rcasOes);
        if(p==null){
            String shader=easu?Fsr1Quality.EASU:Fsr1Quality.OUTPUT;
            p=new Program(rgba?RgbaCapture.sampler2D(shader):shader);
            if(easu){if(rgba)easu2D=p;else easuOes=p;}else{if(rgba)rcas2D=p;else rcasOes=p;}
        }
        return p;
    }
    private boolean ensureTarget(int w,int h){
        if(texture!=0&&w==width&&h==height)return false;
        releaseTarget();
        GLES20.glGenTextures(1,ids,0);texture=ids[0];
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,w,h,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
        GLES20.glGenFramebuffers(1,ids,0);framebuffer=ids[0];
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,framebuffer);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,texture,0);
        int status=GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER),error=GLES20.glGetError();
        if(texture==0||framebuffer==0||status!=GLES20.GL_FRAMEBUFFER_COMPLETE||error!=GLES20.GL_NO_ERROR)throw new IllegalStateException("FSR EASU target: "+status+" / "+error);
        width=w;height=h;return true;
    }
    private void releaseTarget(){
        easuReuse.invalidate();
        if(framebuffer!=0){ids[0]=framebuffer;GLES20.glDeleteFramebuffers(1,ids,0);framebuffer=0;}
        if(texture!=0){ids[0]=texture;GLES20.glDeleteTextures(1,ids,0);texture=0;}
        width=height=0;
    }
    String takeFailure(){String message=failureMessage;failureMessage=null;return message;}
    private void draw(Program p,int target,int input,float[] matrix,float[] crop,float px,float py,int w,int h,float strength,float sat,int grade,GpuDiagnostics diagnostics){
        GLES20.glUseProgram(p.id);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(target,input);
        boolean first=!p.uniformsSet;
        if(first)GLES20.glUniform1i(p.image,0);
        if(first||!Arrays.equals(p.lastMatrix,matrix)){GLES20.glUniformMatrix4fv(p.matrix,1,false,matrix,0);System.arraycopy(matrix,0,p.lastMatrix,0,16);}
        if(first||!Arrays.equals(p.lastCrop,crop)){GLES20.glUniformMatrix4fv(p.crop,1,false,crop,0);System.arraycopy(crop,0,p.lastCrop,0,16);}
        if(first||p.lastPx!=px||p.lastPy!=py){GLES20.glUniform2f(p.step,px,py);p.lastPx=px;p.lastPy=py;}
        float ox=crop[0]/w,oy=crop[5]/h;
        if(p.outputStep>=0&&(first||p.lastOutputX!=ox||p.lastOutputY!=oy)){GLES20.glUniform2f(p.outputStep,ox,oy);p.lastOutputX=ox;p.lastOutputY=oy;}
        if(first||p.lastQuality!=strength){GLES20.glUniform1f(p.quality,strength);p.lastQuality=strength;}
        if(first||p.lastSat!=sat){GLES20.glUniform1f(p.sat,sat);p.lastSat=sat;}
        if(first||p.lastPost!=grade){GLES20.glUniform1f(p.post,grade);p.lastPost=grade;}
        p.uniformsSet=true;
        quad.position(0);GLES20.glEnableVertexAttribArray(p.pos);GLES20.glVertexAttribPointer(p.pos,2,GLES20.GL_FLOAT,false,16,quad);
        if(p.uv>=0){quad.position(2);GLES20.glEnableVertexAttribArray(p.uv);GLES20.glVertexAttribPointer(p.uv,2,GLES20.GL_FLOAT,false,16,quad);}
        int query=diagnostics.beginPass(5);
        try{GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);}
        finally{if(query!=0)diagnostics.endPass();GLES20.glDisableVertexAttribArray(p.pos);if(p.uv>=0)GLES20.glDisableVertexAttribArray(p.uv);}
    }
    void release(){
        releaseTarget();
        for(Program p:new Program[]{output2D,outputOes,bypass2D,bypassOes,easu2D,easuOes,rcas2D,rcasOes})if(p!=null)p.delete();
        output2D=outputOes=bypass2D=bypassOes=easu2D=easuOes=rcas2D=rcasOes=null;
    }
}
