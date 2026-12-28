package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES11Ext;
import java.nio.*;
import java.util.Arrays;

/** Standard quality: one final draw at the session resolution. */
final class SuperResolution {
    private static final String VERTEX="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    static final float[] IDENTITY={1,0,0,0,0,1,0,0,0,0,1,0,0,0,0,1};
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private Program output2D,outputOes,bypass2D,bypassOes;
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
    void render(int input,boolean rgba,float[] matrix,float[] crop,int sw,int sh,int level,float sat,int grade,int x,int y,int w,int h,GpuDiagnostics diagnostics){
        if(w<=0||h<=0)return;
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glViewport(x,y,w,h);
        GLES20.glDisable(GLES20.GL_BLEND);GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glDisable(GLES20.GL_DEPTH_TEST);GLES20.glDisable(GLES20.GL_STENCIL_TEST);GLES20.glDisable(GLES20.GL_CULL_FACE);GLES20.glDisable(GLES20.GL_DITHER);GLES20.glColorMask(true,true,true,true);
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,0);
        int target=rgba?GLES20.GL_TEXTURE_2D:GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
        float px=1f/Math.max(1,Math.round(sw*Math.abs(matrix[0]))),py=1f/Math.max(1,Math.round(sh*Math.abs(matrix[5])));
        float strength=AIQuality.strength(level);
        Program output=strength>0f?(rgba?output2D:outputOes):(rgba?bypass2D:bypassOes);
        draw(output,target,input,matrix,crop,px,py,w,h,strength,sat,grade,diagnostics);
    }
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
        for(Program p:new Program[]{output2D,outputOes,bypass2D,bypassOes})if(p!=null)p.delete();
        output2D=outputOes=bypass2D=bypassOes=null;
    }
}
