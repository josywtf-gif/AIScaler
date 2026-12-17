package com.josywtf.aiscaler;
import android.opengl.GLES20;
import android.opengl.GLES11Ext;
import java.nio.*;
import java.util.concurrent.*;

// GL owns textures/FBOs, one independent worker owns all Vulkan operations.
// Never wait for vkDeviceWaitIdle, shader compilation, or teardown on the GL/UI threads.
final class LsfgInterpolator {
    private static final ExecutorService GPU=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"AIScaler-LSFG");t.setDaemon(true);return t;});
    private static final String V="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    private static final String COPY="#extension GL_OES_EGL_image_external : require\nprecision highp float;varying vec2 vUV;uniform samplerExternalOES image;uniform mat4 uMatrix;void main(){gl_FragColor=texture2D(image,(uMatrix*vec4(vUV,0.,1.)).xy);}";
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final float[] identity=new float[16];
    private final int[] heldTexture={0},heldFbo={0};
    private final Runnable wake;
    private long handle;private int copy,output,w,h,extra,current=-1,pairs;
    private int[] batchTextures,batchFbos; private boolean held;private volatile boolean retired;
    // 0 initializing, 1 idle, 2 computing, 3 complete, -1 failed
    private volatile int phase;private volatile String error;private volatile long started;
    LsfgInterpolator(Runnable wake){this.wake=wake;quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);android.opengl.Matrix.setIdentityM(identity,0);}
    int phase(){return phase;}
    int multiplier(){return extra+1;}
    long deadline(){return started+(phase==0?12_000_000_000L:2_000_000_000L);}
    boolean ready(){return pairs>=2;}
    void check(long now){
        if(phase<0)throw new IllegalStateException(error);
        if((phase==0||phase==2)&&now>deadline())throw new IllegalStateException(phase==0?"Тайм-аут запуска Vulkan":"Тайм-аут генерации Vulkan");
    }
    void ensure(String path,int width,int height,int mult){
        if(handle!=0)return;
        w=width;h=height;extra=mult-1;
        try{
            copy=GameRenderer.link(V,COPY);
            output=GameRenderer.link(V,GameRenderer.FRAGMENT.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
            GLES20.glGenTextures(1,heldTexture,0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,heldTexture[0]);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,w,h,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
            GLES20.glGenFramebuffers(1,heldFbo,0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,heldFbo[0]);
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,heldTexture[0],0);
            if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("Frame hold FBO");
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
            batchTextures=new int[extra+1];batchFbos=new int[extra+1];
            GLES20.glGenTextures(extra+1,batchTextures,0);GLES20.glGenFramebuffers(extra+1,batchFbos,0);
            for(int i=0;i<=extra;i++){
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,batchTextures[i]);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,w,h,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,batchFbos[i]);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,batchTextures[i],0);
                if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("Batch FBO");
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
            handle=LsfgNative.create(w,h,extra);
            if(handle==0)throw new IllegalStateException("LSFG buffers not created");
            final long hnd=handle;started=System.nanoTime();phase=0;
            GPU.execute(()->{try{if(!retired){LsfgNative.init(hnd,path);phase=1;}}catch(RuntimeException|LinkageError e){error=e.toString();phase=-1;}finally{if(!retired)wake.run();}});
        }catch(RuntimeException|LinkageError e){release();throw new IllegalStateException("LSFG: "+e.getMessage(),e);}
    }
    private void copyExternal(int fbo,int external,float[] matrix){
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo);GLES20.glViewport(0,0,w,h);GLES20.glUseProgram(copy);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,external);
        GLES20.glUniform1i(loc(copy,"image"),0);GLES20.glUniformMatrix4fv(loc(copy,"uMatrix"),1,false,matrix,0);draw(copy);
    }
    void remember(int external,float[] matrix){
        try{copyExternal(heldFbo[0],external,matrix);held=true;}finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    boolean hasHold(){return held;}
    void capture(int external,float[] matrix){
        if(phase!=1)throw new IllegalStateException("LSFG not idle");
        current=pairs&1;
        long fence;
        try{
            if(pairs==0)copyExternal(LsfgNative.inputFbo(handle,1),external,matrix);
            copyExternal(LsfgNative.inputFbo(handle,current),external,matrix);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
            fence=LsfgNative.fence(handle);
            if(fence==0)throw new IllegalStateException("LSFG input fence");
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
        final long hnd=handle;started=System.nanoTime();phase=2;
        GPU.execute(()->{try{LsfgNative.generate(hnd,fence);phase=3;}catch(RuntimeException|LinkageError e){error=e.toString();phase=-1;}finally{if(!retired)wake.run();}});
        pairs++;
    }
    void snapshot(){
        try{
            for(int i=0;i<=extra;i++){
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,batchFbos[i]);GLES20.glViewport(0,0,w,h);
                drawTexture(LsfgNative.texture(handle,i==extra?current:2+i),identity,0f,1f);
            }
            // Complete reads before Vulkan can overwrite its shared output buffers.
            GLES20.glFinish();
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    void renderBatch(int slot,int slots,float[] crop,float q,float s){
        int index=slot>=slots?extra:Math.max(0,Math.min(extra-1,Math.round(slot*(extra+1f)/slots)-1));
        drawTexture(batchTextures[index],crop,q,s);
    }
    void consume(){if(phase==3)phase=1;}
    void rememberCurrent(){
        try{
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,heldFbo[0]);GLES20.glViewport(0,0,w,h);
            drawTexture(LsfgNative.texture(handle,current),identity,0f,1f);held=true;
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    void renderHold(float[] crop,float quality,float saturation){drawTexture(heldTexture[0],crop,quality,saturation);}
    void render(int slot,int slots,float[] crop,float quality,float saturation){
        int index=slot>=slots||!ready()?current:2+Math.max(0,Math.min(extra-1,Math.round(slot*(extra+1f)/slots)-1));
        drawTexture(LsfgNative.texture(handle,index),crop,quality,saturation);
    }
    private void drawTexture(int texture,float[] transform,float quality,float saturation){
        GLES20.glUseProgram(output);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture);
        GLES20.glUniform1i(loc(output,"image"),0);GLES20.glUniformMatrix4fv(loc(output,"uMatrix"),1,false,transform,0);
        GLES20.glUniform2f(loc(output,"uStep"),1f/w,1f/h);GLES20.glUniform1f(loc(output,"uQuality"),quality);GLES20.glUniform1f(loc(output,"uSat"),saturation);draw(output);
    }
    private static int loc(int program,String key){return GLES20.glGetUniformLocation(program,key);}
    private void draw(int program){
        int pos=GLES20.glGetAttribLocation(program,"aPos"),uv=GLES20.glGetAttribLocation(program,"aUV");
        quad.position(0);GLES20.glEnableVertexAttribArray(pos);GLES20.glVertexAttribPointer(pos,2,GLES20.GL_FLOAT,false,16,quad);
        quad.position(2);GLES20.glEnableVertexAttribArray(uv);GLES20.glVertexAttribPointer(uv,2,GLES20.GL_FLOAT,false,16,quad);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);GLES20.glDisableVertexAttribArray(pos);GLES20.glDisableVertexAttribArray(uv);
    }
    void release(){
        if(retired)return;retired=true;
        if(handle!=0){
            final long hnd=handle;handle=0;
            LsfgNative.releaseGl(hnd);GPU.execute(()->LsfgNative.destroy(hnd));
        }
        if(copy!=0)GLES20.glDeleteProgram(copy);if(output!=0)GLES20.glDeleteProgram(output);
        GLES20.glDeleteFramebuffers(1,heldFbo,0);GLES20.glDeleteTextures(1,heldTexture,0);
        if(batchTextures!=null)GLES20.glDeleteTextures(batchTextures.length,batchTextures,0);
        if(batchFbos!=null)GLES20.glDeleteFramebuffers(batchFbos.length,batchFbos,0);
        copy=output=0;current=-1;pairs=0;held=false;
    }
}
