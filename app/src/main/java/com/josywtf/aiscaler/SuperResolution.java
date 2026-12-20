package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES11Ext;
import java.nio.*;

/** Shared final presentation for captured and generated frames. One lazy EASU target. */
final class SuperResolution {
    private static final String VERTEX="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    static final float[] IDENTITY={1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private Program output2D,outputOes,easu2D,easuOes;
    private int framebuffer,texture,width,height;
    private boolean failed;private String failureMessage;
    private int cachedInput;private boolean cachedRgba;private int cachedSw,cachedSh;
    private final float[] cachedMatrix=new float[16],cachedCrop=new float[16];
    private final int[] ids=new int[1];
    SuperResolution(boolean rgba){
        quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
        output2D=new Program(RgbaCapture.sampler2D(AIQuality.OUTPUT));
        try{if(!rgba)outputOes=new Program(AIQuality.OUTPUT);}
        catch(RuntimeException e){release();throw e;}
    }
    private static final class Program {
        final int id,pos,uv,image,matrix,crop,step,outputStep,quality,sat,post;
        Program(String f){id=GameRenderer.link(VERTEX,f);pos=GLES20.glGetAttribLocation(id,"aPos");uv=GLES20.glGetAttribLocation(id,"aUV");
            image=u("image");matrix=u("uMatrix");crop=u("uCrop");step=u("uStep");outputStep=u("uOutputStep");quality=u("uQuality");sat=u("uSat");post=u("uPost");}
        private int u(String name){return GLES20.glGetUniformLocation(id,name);}
        void delete(){GLES20.glDeleteProgram(id);}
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
        if(texture==0||framebuffer==0||status!=GLES20.GL_FRAMEBUFFER_COMPLETE||error!=GLES20.GL_NO_ERROR)throw new IllegalStateException("EASU target: "+status+" / "+error);
        width=w;height=h;return true;
    }
    void render(int input,boolean rgba,float[] matrix,float[] crop,int sw,int sh,int level,float sat,int grade,int x,int y,int w,int h,boolean held,GpuDiagnostics diagnostics){
        if(w<=0||h<=0){invalidate();return;}
        int target=rgba?GLES20.GL_TEXTURE_2D:GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
        float px=1f/Math.max(1,Math.round(sw*Math.abs(matrix[0]))),py=1f/Math.max(1,Math.round(sh*Math.abs(matrix[5])));
        float strength=AIQuality.strength(level);
        boolean upscale=AIQuality.needsEasu(level,w,h,crop[0]/px,crop[5]/py);
        if(!upscale)releaseTarget();
        if(level==0)failed=false;
        if(upscale&&!failed){
            try{
                Program easu=rgba?easu2D:easuOes;
                if(easu==null){easu=new Program(rgba?RgbaCapture.sampler2D(AIQuality.EASU):AIQuality.EASU);if(rgba)easu2D=easu;else easuOes=easu;}
                boolean newTarget=ensureTarget(w,h);
                boolean reuse=held&&!newTarget&&cachedInput==input&&cachedRgba==rgba&&cachedSw==sw&&cachedSh==sh
                        &&java.util.Arrays.equals(cachedMatrix,matrix)&&java.util.Arrays.equals(cachedCrop,crop);
                if(!reuse){
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,framebuffer);
                    GLES20.glViewport(0,0,w,h);
                    draw(easu,target,input,matrix,crop,px,py,w,h,0f,1f,0,diagnostics);
                    if(newTarget){int error=GLES20.glGetError();if(error!=GLES20.GL_NO_ERROR)throw new IllegalStateException("EASU draw: "+error);}
                    cachedInput=input;cachedRgba=rgba;cachedSw=sw;cachedSh=sh;
                    System.arraycopy(matrix,0,cachedMatrix,0,16);System.arraycopy(crop,0,cachedCrop,0,16);
                }
                // Only change source after a successful pass.
                input=texture;rgba=true;target=GLES20.GL_TEXTURE_2D;matrix=crop=IDENTITY;px=1f/w;py=1f/h;
            }catch(RuntimeException failure){
                failed=true;failureMessage=failure.toString();releaseTarget();
                android.util.Log.w("AIScaler","FSR EASU unavailable; using ordinary presentation",failure);
            }
        }
        if(failed)strength=0f;
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
        GLES20.glViewport(x,y,w,h);
        draw(rgba?output2D:outputOes,target,input,matrix,crop,px,py,w,h,strength,sat,grade,diagnostics);
    }
    String takeFailure(){String message=failureMessage;failureMessage=null;return message;}
    private void draw(Program p,int target,int input,float[] matrix,float[] crop,float px,float py,int w,int h,float strength,float sat,int grade,GpuDiagnostics diagnostics){
        GLES20.glUseProgram(p.id);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(target,input);
        GLES20.glUniform1i(p.image,0);GLES20.glUniformMatrix4fv(p.matrix,1,false,matrix,0);GLES20.glUniformMatrix4fv(p.crop,1,false,crop,0);
        GLES20.glUniform2f(p.step,px,py);GLES20.glUniform2f(p.outputStep,crop[0]/w,crop[5]/h);
        GLES20.glUniform1f(p.quality,strength);GLES20.glUniform1f(p.sat,sat);GLES20.glUniform1f(p.post,grade);
        quad.position(0);GLES20.glEnableVertexAttribArray(p.pos);GLES20.glVertexAttribPointer(p.pos,2,GLES20.GL_FLOAT,false,16,quad);
        if(p.uv>=0){quad.position(2);GLES20.glEnableVertexAttribArray(p.uv);GLES20.glVertexAttribPointer(p.uv,2,GLES20.GL_FLOAT,false,16,quad);}
        int query=diagnostics.beginPass(5);
        try{GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);}
        finally{if(query!=0)diagnostics.endPass();GLES20.glDisableVertexAttribArray(p.pos);if(p.uv>=0)GLES20.glDisableVertexAttribArray(p.uv);}
    }
    void invalidate(){cachedInput=0;}
    private void releaseTarget(){
        invalidate();
        if(framebuffer!=0){ids[0]=framebuffer;GLES20.glDeleteFramebuffers(1,ids,0);framebuffer=0;}
        if(texture!=0){ids[0]=texture;GLES20.glDeleteTextures(1,ids,0);texture=0;}
        width=height=0;
    }
    void release(){
        releaseTarget();
        for(Program p:new Program[]{output2D,outputOes,easu2D,easuOes})if(p!=null)p.delete();
        output2D=outputOes=easu2D=easuOes=null;
    }
}
