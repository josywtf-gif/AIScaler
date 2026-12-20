package com.josywtf.aiscaler;

// OpenGL ES adaptation of AMD FidelityFX FSR 1 EASU and RCAS.
// https://github.com/GPUOpen-Effects/FidelityFX-FSR/blob/master/ffx-fsr/ffx_fsr1.h
// Copyright (c) 2021 Advanced Micro Devices, Inc. All rights reserved.
// Permission is hereby granted, free of charge, to any person obtaining a copy
// of this software and associated documentation files (the "Software"), to deal
// in the Software without restriction, including without limitation the rights
// to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
// copies of the Software, and to permit persons to whom the Software is
// furnished to do so, subject to the following conditions:
// The above copyright notice and this permission notice shall be included in
// all copies or substantial portions of the Software.
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
// IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
// FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
// AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
// LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
// OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
// THE SOFTWARE.
import android.opengl.GLES20;
import android.opengl.GLES11Ext;
import java.nio.*;

final class AIUpscaler {
    private static final String V="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    static final String EASU=AIUpscaleConfig.EASU, RCAS=AIUpscaleConfig.RCAS;
    private static final class Pass{
        final int id,pos,uv,image,matrix,crop,size,step,sharp,sat,post;
        Pass(String fragment){
            id=GameRenderer.link(V,fragment);
            pos=GLES20.glGetAttribLocation(id,"aPos");uv=GLES20.glGetAttribLocation(id,"aUV");
            image=u("image");matrix=u("uMatrix");crop=u("uCrop");size=u("uSize");step=u("uStep");sharp=u("uSharp");sat=u("uSat");post=u("uPost");
        }
        int u(String name){return GLES20.glGetUniformLocation(id,name);}
        void delete(){GLES20.glDeleteProgram(id);}
    }
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final float[] identity=new float[16];
    private Pass external,internal,rcas,blit;
    private int tex,fbo,w,h,passes,cacheTex,cacheFbo,easuPasses,rcasPasses,cacheHits;
    private boolean easuValid,finalValid,cacheUnavailable,repeated;
    private int cachedSw,cachedSh,cachedTarget;
    private boolean cachedHasMatrix;
    private final float[] cachedCrop=new float[16],cachedMatrix=new float[16];
    private float cachedSharp,cachedSat;private int cachedGrade;
    private long maxSubmit;private GpuDiagnostics diagnostics;
    void diagnostics(GpuDiagnostics value){diagnostics=value;}
    private String failure;private boolean failureReported;
    AIUpscaler(){
        quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
        android.opengl.Matrix.setIdentityM(identity,0);
    }
    private void draw(Pass p){
        quad.position(0);GLES20.glEnableVertexAttribArray(p.pos);GLES20.glVertexAttribPointer(p.pos,2,GLES20.GL_FLOAT,false,16,quad);
        quad.position(2);GLES20.glEnableVertexAttribArray(p.uv);GLES20.glVertexAttribPointer(p.uv,2,GLES20.GL_FLOAT,false,16,quad);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);GLES20.glDisableVertexAttribArray(p.pos);GLES20.glDisableVertexAttribArray(p.uv);
    }
    private void allocate(int width,int height){
        if(w==width&&h==height&&tex!=0)return;
        invalidate();freeCache();cacheUnavailable=false;
        if(tex==0){int[] ids=new int[2];GLES20.glGenTextures(1,ids,0);GLES20.glGenFramebuffers(1,ids,1);tex=ids[0];fbo=ids[1];}
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,tex);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,width,height,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo);GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,tex,0);
        if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("FSR framebuffer");
        w=width;h=height;
    }
    void invalidate(){easuValid=finalValid=repeated=false;}
    private void freeCache(){
        if(cacheFbo!=0)GLES20.glDeleteFramebuffers(1,new int[]{cacheFbo},0);
        if(cacheTex!=0)GLES20.glDeleteTextures(1,new int[]{cacheTex},0);
        cacheFbo=cacheTex=0;finalValid=false;
    }
    private void allocateCache(){
        if(cacheTex!=0)return;
        if(blit==null)blit=new Pass(AIUpscaleConfig.BLIT);
        int[] ids=new int[2];GLES20.glGenTextures(1,ids,0);GLES20.glGenFramebuffers(1,ids,1);cacheTex=ids[0];cacheFbo=ids[1];
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,cacheTex);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,w,h,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,cacheFbo);GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,cacheTex,0);
        if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("FSR repeat cache framebuffer");
    }
    // Same path for original OES/RGBA frames and interpolated GL_TEXTURE_2D frames.
    boolean render(int input,int target,int sw,int sh,float[] matrix,float[] crop,float sharp,float saturation,int x,int y,int width,int height){
        return render(input,target,sw,sh,matrix,crop,sharp,saturation,0,x,y,width,height,false);
    }
    boolean render(int input,int target,int sw,int sh,float[] matrix,float[] crop,float sharp,float saturation,int grade,int x,int y,int width,int height,boolean held){
        if(failure!=null||width<=0||height<=0)return false;
        long start=System.nanoTime();
        try{
            boolean oes=target==GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
            Pass easu;
            if(oes){if(external==null)external=new Pass(PostProcess.easu(EASU));easu=external;}
            else{if(internal==null)internal=new Pass(PostProcess.easu(RgbaCapture.sampler2D(EASU)));easu=internal;}
            float strength=AIUpscaleConfig.RCAS_STRENGTH; // FSR owns sharpening, independent of Quality.
            // Neutral RCAS is an identity copy. Write moving frames straight to the viewport.
            boolean direct=strength==0f&&saturation==1f&&!held;
            if(direct)invalidate();
            else{
                if(rcas==null)rcas=new Pass(PostProcess.rcas(RCAS));
                allocate(width,height);
            }
            // The caller guarantees identical RGB content or a retained source.
            // Ring texture IDs alone are not identities. Transform changes always invalidate reuse.
            boolean reuse=held&&easuValid&&cachedSw==sw&&cachedSh==sh&&cachedTarget==target
                &&cachedHasMatrix==(matrix!=null)&&java.util.Arrays.equals(cachedCrop,crop)
                &&(matrix==null||java.util.Arrays.equals(cachedMatrix,matrix));
            if(!reuse){
                finalValid=false;
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,direct?0:fbo);
                GLES20.glViewport(direct?x:0,direct?y:0,width,height);
                GLES20.glUseProgram(easu.id);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(target,input);
                GLES20.glUniform1i(easu.image,0);GLES20.glUniformMatrix4fv(easu.matrix,1,false,matrix==null?identity:matrix,0);
                GLES20.glUniformMatrix4fv(easu.crop,1,false,crop,0);
                // An ImageReader crop is expressed in the producer transform. Use its
                // actual pixel grid for EASU, rather than sampling between source texels.
                int gridW=sw,gridH=sh;
                if(!oes&&matrix!=null){gridW=Math.max(1,Math.round(sw*Math.abs(matrix[0])));gridH=Math.max(1,Math.round(sh*Math.abs(matrix[5])));}
                GLES20.glUniform2f(easu.size,gridW,gridH);GLES20.glUniform1f(easu.post,direct?grade:0);
                int query=diagnostics==null?0:diagnostics.beginPass(7);try{draw(easu);}finally{if(query!=0)diagnostics.endPass();}
                easuPasses++;
                if(direct){
                    int error=GLES20.glGetError();if(error!=GLES20.GL_NO_ERROR)throw new IllegalStateException("FSR GL "+error);
                    passes++;maxSubmit=Math.max(maxSubmit,System.nanoTime()-start);return true;
                }
                easuValid=true;cachedSw=sw;cachedSh=sh;cachedTarget=target;cachedHasMatrix=matrix!=null;System.arraycopy(crop,0,cachedCrop,0,16);if(matrix!=null)System.arraycopy(matrix,0,cachedMatrix,0,16);
            }
            // Isolated holds reuse EASU but avoid an extra full-frame cache write + blit.
            boolean cacheFinal=reuse&&repeated&&strength>0f;
            repeated=held;
            // An optional cache must never disable the working FSR pipeline.
            if(cacheFinal&&!cacheUnavailable&&cacheTex==0){
                try{allocateCache();}
                catch(RuntimeException e){freeCache();cacheUnavailable=true;GLES20.glGetError();}
            }
            held=cacheFinal&&!cacheUnavailable;
            if(!held||!finalValid||cachedSharp!=strength||cachedSat!=saturation||cachedGrade!=grade){
                // Only consecutive identical presentations need the final image.
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,held?cacheFbo:0);
                GLES20.glViewport(held?0:x,held?0:y,width,height);
                GLES20.glUseProgram(rcas.id);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,tex);
                GLES20.glUniform1i(rcas.image,0);GLES20.glUniform2f(rcas.step,1f/width,1f/height);
                GLES20.glUniform1f(rcas.sharp,strength);GLES20.glUniform1f(rcas.sat,saturation);GLES20.glUniform1f(rcas.post,grade);
                int query=diagnostics==null?0:diagnostics.beginPass(8);try{draw(rcas);}finally{if(query!=0)diagnostics.endPass();}
                rcasPasses++;finalValid=held;cachedSharp=strength;cachedSat=saturation;cachedGrade=grade;
            }else cacheHits++;
            if(held){
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glViewport(x,y,width,height);
                GLES20.glUseProgram(blit.id);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,cacheTex);GLES20.glUniform1i(blit.image,0);
                int query=diagnostics==null?0:diagnostics.beginPass(5);try{draw(blit);}finally{if(query!=0)diagnostics.endPass();}
            }
            int err=GLES20.glGetError();if(err!=GLES20.GL_NO_ERROR)throw new IllegalStateException("FSR GL "+err);
            passes++;maxSubmit=Math.max(maxSubmit,System.nanoTime()-start);return true;
        }catch(RuntimeException e){
            failure=e.toString();free();return false;
        }finally{
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glViewport(x,y,width,height);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        }
    }
    String takeFailure(){if(failure==null||failureReported)return null;failureReported=true;return failure;}
    String takeStats(){String s=" fsr_frames="+passes+" fsr_easu_passes="+easuPasses+" fsr_rcas_passes="+rcasPasses+" fsr_cache_hits="+cacheHits+" fsr_cache_unavailable="+cacheUnavailable+" fsr_submit_max_us="+maxSubmit/1000;passes=easuPasses=rcasPasses=cacheHits=0;maxSubmit=0;return s;}
    private void free(){
        if(external!=null)external.delete();if(internal!=null)internal.delete();if(rcas!=null)rcas.delete();
        if(blit!=null)blit.delete();
        external=internal=rcas=blit=null;invalidate();freeCache();cacheUnavailable=false;
        if(fbo!=0)GLES20.glDeleteFramebuffers(1,new int[]{fbo},0);if(tex!=0)GLES20.glDeleteTextures(1,new int[]{tex},0);
        tex=fbo=w=h=0;
    }
    void release(){free();failure=null;failureReported=false;}
}
