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
    static final String EASU="""
        #extension GL_OES_EGL_image_external : require
        precision highp float;
        varying vec2 vUV;
        uniform highp samplerExternalOES image;
        uniform mat4 uMatrix,uCrop;
        uniform vec2 uSize;
        float lum(vec3 c){return .5*c.r+c.g+.5*c.b;}
        vec3 tap(vec2 p){
            vec2 uv=(clamp(p,vec2(0.),uSize-1.)+.5)/uSize;
            return texture2D(image,(uMatrix*vec4(uv,0.,1.)).xy).rgb;
        }
        void edge(inout vec2 dir,inout float len,float w,float a,float b,float c,float d,float e){
            vec2 delta=vec2(d-b,e-a);
            vec2 den=max(vec2(abs(d-c),abs(e-c)),vec2(abs(c-b),abs(c-a)));
            vec2 k=clamp(abs(delta)/max(den,vec2(1e-6)),0.,1.);
            dir+=delta*w;len+=dot(k,k)*w;
        }
        void accum(inout vec3 col,inout float total,vec2 off,vec2 dir,vec2 len,float lob,vec3 c){
            vec2 v=vec2(dot(off,dir),dot(off,vec2(-dir.y,dir.x)))*len;
            float d=min(dot(v,v),1./lob);
            float wb=.4*d-1.,wa=lob*d-1.;
            float w=(1.5625*wb*wb-.5625)*wa*wa;
            col+=c*w;total+=w;
        }
        void main(){
            vec2 pos=(uCrop*vec4(vUV,0.,1.)).xy*uSize-.5;
            vec2 fp=floor(pos),p=pos-fp;
            vec3 b=tap(fp+vec2(0.,-1.)),c=tap(fp+vec2(1.,-1.));
            vec3 e=tap(fp+vec2(-1.,0.)),f=tap(fp),g=tap(fp+vec2(1.,0.)),h=tap(fp+vec2(2.,0.));
            vec3 i=tap(fp+vec2(-1.,1.)),j=tap(fp+vec2(0.,1.)),k=tap(fp+vec2(1.,1.)),l=tap(fp+vec2(2.,1.));
            vec3 n=tap(fp+vec2(0.,2.)),o=tap(fp+vec2(1.,2.));
            vec2 dir=vec2(0.);float len=0.;
            edge(dir,len,(1.-p.x)*(1.-p.y),lum(b),lum(e),lum(f),lum(g),lum(j));
            edge(dir,len,p.x*(1.-p.y),lum(c),lum(f),lum(g),lum(h),lum(k));
            edge(dir,len,(1.-p.x)*p.y,lum(f),lum(i),lum(j),lum(k),lum(n));
            edge(dir,len,p.x*p.y,lum(g),lum(j),lum(k),lum(l),lum(o));
            float d2=dot(dir,dir);dir=d2<1./32768.?vec2(1.,0.):dir*inversesqrt(d2);
            len*=.5;len*=len;
            float stretch=1./max(abs(dir.x),abs(dir.y));
            vec2 aniso=vec2(1.+(stretch-1.)*len,1.-.5*len);
            float lob=.5-.29*len;
            vec3 col=vec3(0.);float total=0.;
            accum(col,total,vec2(0.,-1.)-p,dir,aniso,lob,b);
            accum(col,total,vec2(1.,-1.)-p,dir,aniso,lob,c);
            accum(col,total,vec2(-1.,0.)-p,dir,aniso,lob,e);
            accum(col,total,-p,dir,aniso,lob,f);
            accum(col,total,vec2(1.,0.)-p,dir,aniso,lob,g);
            accum(col,total,vec2(2.,0.)-p,dir,aniso,lob,h);
            accum(col,total,vec2(-1.,1.)-p,dir,aniso,lob,i);
            accum(col,total,vec2(0.,1.)-p,dir,aniso,lob,j);
            accum(col,total,vec2(1.,1.)-p,dir,aniso,lob,k);
            accum(col,total,vec2(2.,1.)-p,dir,aniso,lob,l);
            accum(col,total,vec2(0.,2.)-p,dir,aniso,lob,n);
            accum(col,total,vec2(1.,2.)-p,dir,aniso,lob,o);
            vec3 lo=min(min(f,g),min(j,k)),hi=max(max(f,g),max(j,k));
            gl_FragColor=vec4(clamp(col/max(total,1e-6),lo,hi),1.);
        }
        """;
    static final String RCAS="""
        precision highp float;
        varying vec2 vUV;
        uniform highp sampler2D image;
        uniform vec2 uStep;
        uniform float uSharp,uSat;
        float lum(vec3 c){return .5*c.r+c.g+.5*c.b;}
        void main(){
            vec3 e=texture2D(image,vUV).rgb;
            vec3 b=texture2D(image,vUV-vec2(0.,uStep.y)).rgb;
            vec3 h=texture2D(image,vUV+vec2(0.,uStep.y)).rgb;
            vec3 d=texture2D(image,vUV-vec2(uStep.x,0.)).rgb;
            vec3 f=texture2D(image,vUV+vec2(uStep.x,0.)).rgb;
            vec3 mn=min(min(b,d),min(f,h)),mx=max(max(b,d),max(f,h));
            vec3 hitMin=min(mn,e)/max(4.*mx,vec3(1e-6));
            vec3 hitMax=-(1.-max(mx,e))/max(4.*(1.-mn),vec3(1e-6));
            vec3 lobes=max(-hitMin,hitMax);
            float lobe=clamp(max(lobes.r,max(lobes.g,lobes.b)),-.1875,0.)*uSharp;
            float bl=lum(b),dl=lum(d),el=lum(e),fl=lum(f),hl=lum(h);
            float range=max(el,max(max(bl,dl),max(fl,hl)))-min(el,min(min(bl,dl),min(fl,hl)));
            lobe*=1.-.5*clamp(abs(.25*(bl+dl+fl+hl)-el)/max(range,1e-6),0.,1.);
            vec3 result=(e+lobe*(b+d+f+h))/(1.+4.*lobe);
            float gray=dot(result,vec3(.2126,.7152,.0722));
            gl_FragColor=vec4(clamp(mix(vec3(gray),result,uSat),0.,1.),1.);
        }
        """;
    private static final class Pass{
        final int id,pos,uv,image,matrix,crop,size,step,sharp,sat;
        Pass(String fragment){
            id=GameRenderer.link(V,fragment);
            pos=GLES20.glGetAttribLocation(id,"aPos");uv=GLES20.glGetAttribLocation(id,"aUV");
            image=u("image");matrix=u("uMatrix");crop=u("uCrop");size=u("uSize");step=u("uStep");sharp=u("uSharp");sat=u("uSat");
        }
        int u(String name){return GLES20.glGetUniformLocation(id,name);}
        void delete(){GLES20.glDeleteProgram(id);}
    }
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final float[] identity=new float[16];
    private Pass external,internal,rcas;
    private int tex,fbo,w,h,passes;
    private long maxSubmit;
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
        if(tex==0){int[] ids=new int[2];GLES20.glGenTextures(1,ids,0);GLES20.glGenFramebuffers(1,ids,1);tex=ids[0];fbo=ids[1];}
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,tex);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,width,height,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo);GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,tex,0);
        if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("FSR framebuffer");
        w=width;h=height;
    }
    // Same path for original OES/RGBA frames and interpolated GL_TEXTURE_2D frames.
    boolean render(int input,int target,int sw,int sh,float[] matrix,float[] crop,float sharp,float saturation,int x,int y,int width,int height){
        if(failure!=null||width<=0||height<=0)return false;
        long start=System.nanoTime();
        try{
            boolean oes=target==GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
            Pass easu;
            if(oes){if(external==null)external=new Pass(EASU);easu=external;}
            else{if(internal==null)internal=new Pass(RgbaCapture.sampler2D(EASU));easu=internal;}
            if(rcas==null)rcas=new Pass(RCAS);
            allocate(width,height);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo);GLES20.glViewport(0,0,width,height);
            GLES20.glUseProgram(easu.id);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(target,input);
            GLES20.glUniform1i(easu.image,0);GLES20.glUniformMatrix4fv(easu.matrix,1,false,matrix==null?identity:matrix,0);
            GLES20.glUniformMatrix4fv(easu.crop,1,false,crop,0);GLES20.glUniform2f(easu.size,sw,sh);
            draw(easu);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glViewport(x,y,width,height);
            GLES20.glUseProgram(rcas.id);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,tex);
            GLES20.glUniform1i(rcas.image,0);GLES20.glUniform2f(rcas.step,1f/width,1f/height);
            // Quality 0..5 maps to RCAS strength; do not stack the legacy quality filter.
            GLES20.glUniform1f(rcas.sharp,Math.max(0f,Math.min(1f,sharp)));
            GLES20.glUniform1f(rcas.sat,saturation);
            draw(rcas);
            int err=GLES20.glGetError();if(err!=GLES20.GL_NO_ERROR)throw new IllegalStateException("FSR GL "+err);
            passes++;maxSubmit=Math.max(maxSubmit,System.nanoTime()-start);return true;
        }catch(RuntimeException e){
            failure=e.toString();free();return false;
        }finally{
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glViewport(x,y,width,height);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        }
    }
    String takeFailure(){if(failure==null||failureReported)return null;failureReported=true;return failure;}
    String takeStats(){String s=" fsr_frames="+passes+" fsr_submit_max_us="+maxSubmit/1000;passes=0;maxSubmit=0;return s;}
    private void free(){
        if(external!=null)external.delete();if(internal!=null)internal.delete();if(rcas!=null)rcas.delete();
        external=internal=rcas=null;
        if(fbo!=0)GLES20.glDeleteFramebuffers(1,new int[]{fbo},0);if(tex!=0)GLES20.glDeleteTextures(1,new int[]{tex},0);
        tex=fbo=w=h=0;
    }
    void release(){free();failure=null;failureReported=false;}
}
