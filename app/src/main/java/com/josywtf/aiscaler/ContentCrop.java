package com.josywtf.aiscaler;

import android.graphics.RectF;
import android.opengl.GLES20;
import android.opengl.GLES30;
import android.opengl.GLES11Ext;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

// Detect stable, nearly black borders inside the producer texture, not the output viewport.
// Runs only with stretch enabled, on a small GPU probe. Ambiguous dark scenes retain the last crop.
final class ContentCrop {
    private static final int W=512,H=256,PACK_W=W/4,BYTES=W*H;
    private static final String V="attribute vec2 p;attribute vec2 uv;varying vec2 vUV;void main(){gl_Position=vec4(p,0.,1.);vUV=uv;}";
    private static final String F=ContentCropPolicy.PACKED_FRAGMENT;
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private ByteBuffer pixels; // Only ES2 needs a separate CPU readback buffer.
    private final int[] fbo={0},texture={0};
    private int program,imageUniform,matrixUniform,pos,uv;private boolean failed;
    private int packBuffer;private long readFence;
    boolean pending(){return readFence!=0;}
    private void discardReadback(){if(readFence!=0){GLES30.glDeleteSync(readFence);readFence=0;}if(packBuffer!=0){GLES30.glDeleteBuffers(1,new int[]{packBuffer},0);packBuffer=0;}}
    private final int[] found=new int[4],current={0,0,0,0},candidate={0,0,0,0};
    private int confirmations;
    ContentCrop(){quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);}
    void reset(){discardReadback();java.util.Arrays.fill(current,0);java.util.Arrays.fill(candidate,0);confirmations=0;}
    boolean confirming(){return confirmations==1;}
    private RectF rect(){return new RectF(current[0]/(float)W,current[3]/(float)H,1f-current[1]/(float)W,1f-current[2]/(float)H);}
    private void init(boolean rgbaInput){
        if(program!=0)return;
        program=GameRenderer.link(V,rgbaInput?RgbaCapture.sampler2D(F):F);
        imageUniform=GLES20.glGetUniformLocation(program,"image");matrixUniform=GLES20.glGetUniformLocation(program,"m");pos=GLES20.glGetAttribLocation(program,"p");uv=GLES20.glGetAttribLocation(program,"uv");
        GLES20.glGenTextures(1,texture,0);GLES20.glGenFramebuffers(1,fbo,0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture[0]);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,PACK_W,H,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0]);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,texture[0],0);
        if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("Crop FBO");
    }
    RectF sample(int external,float[] matrix,boolean rgbaInput,boolean es3){
        if(failed)return rect();
        try{
            if(readFence!=0){
                int status=GLES30.glClientWaitSync(readFence,0,0);
                if(status==GLES30.GL_TIMEOUT_EXPIRED)return rect();
                if(status!=GLES30.GL_ALREADY_SIGNALED&&status!=GLES30.GL_CONDITION_SATISFIED)throw new IllegalStateException("Crop fence");
                GLES30.glDeleteSync(readFence);readFence=0;
                GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,packBuffer);
                java.nio.Buffer mapped=GLES30.glMapBufferRange(GLES30.GL_PIXEL_PACK_BUFFER,0,BYTES,GLES30.GL_MAP_READ_BIT);
                if(!(mapped instanceof ByteBuffer))throw new IllegalStateException("Crop map");
                try{scan((ByteBuffer)mapped);}
                finally{if(!GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER))throw new IllegalStateException("Crop unmap");}
            }else{
            init(rgbaInput);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0]);GLES20.glViewport(0,0,PACK_W,H);GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(rgbaInput?GLES20.GL_TEXTURE_2D:GLES11Ext.GL_TEXTURE_EXTERNAL_OES,external);
            GLES20.glUniform1i(imageUniform,0);GLES20.glUniformMatrix4fv(matrixUniform,1,false,matrix,0);
            int p=pos,u=uv;
            quad.position(0);GLES20.glEnableVertexAttribArray(p);GLES20.glVertexAttribPointer(p,2,GLES20.GL_FLOAT,false,16,quad);
            quad.position(2);GLES20.glEnableVertexAttribArray(u);GLES20.glVertexAttribPointer(u,2,GLES20.GL_FLOAT,false,16,quad);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);GLES20.glDisableVertexAttribArray(p);GLES20.glDisableVertexAttribArray(u);
            if(es3){
                if(packBuffer==0){
                    int[] ids=new int[1];GLES30.glGenBuffers(1,ids,0);packBuffer=ids[0];
                    if(packBuffer==0)throw new IllegalStateException("Crop PBO");
                    GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,packBuffer);
                    GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER,BYTES,null,GLES30.GL_STREAM_READ);
                }else GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,packBuffer);
                GLES30.glReadPixels(0,0,PACK_W,H,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,0);
                readFence=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
                if(readFence==0||GLES20.glGetError()!=GLES20.GL_NO_ERROR)throw new IllegalStateException("Crop asynchronous readback");
                GLES20.glFlush();return rect();
            }
            if(pixels==null)pixels=ByteBuffer.allocateDirect(BYTES);
            pixels.position(0);GLES20.glReadPixels(0,0,PACK_W,H,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,pixels);
            scan(pixels);
            }
            if(GLES20.glGetError()!=GLES20.GL_NO_ERROR)throw new IllegalStateException("Crop readback");
            // A stable centered inset can have a top-aligned picture and a larger
            // bottom margin. Also allow a large, unambiguous bottom-only inset.
            boolean inset=ContentCropPolicy.centeredInset(found,W,H)||ContentCropPolicy.singleBottomInset(found,H);
            if(found[2]<0||found[3]<0||(!inset&&Math.abs(found[2]-found[3])>2)){found[2]=current[2];found[3]=current[3];}
            for(int i=0;i<4;i++)if(found[i]<0)found[i]=current[i];
            if(found[0]+found[1]>W/2||found[2]+found[3]>H/2){confirmations=0;return rect();}
            if(java.util.Arrays.equals(found,current)){confirmations=0;return rect();}
            boolean same=true;for(int i=0;i<4;i++)if(Math.abs(found[i]-candidate[i])>1)same=false;
            if(!same||confirmations==0){System.arraycopy(found,0,candidate,0,4);confirmations=1;}
            else if(++confirmations>=2){System.arraycopy(found,0,current,0,4);confirmations=0;}
        }catch(RuntimeException e){failed=true;reset();}
        finally{if(es3)GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
        return rect();
    }
    private void scan(ByteBuffer data){
        found[0]=ContentCropPolicy.edge(data,W,H,true,false);found[1]=ContentCropPolicy.edge(data,W,H,true,true);
        found[2]=ContentCropPolicy.edge(data,W,H,false,false);found[3]=ContentCropPolicy.edge(data,W,H,false,true);
    }
    void release(){if(program!=0)GLES20.glDeleteProgram(program);GLES20.glDeleteTextures(1,texture,0);GLES20.glDeleteFramebuffers(1,fbo,0);program=texture[0]=fbo[0]=0;failed=false;reset();}
}
