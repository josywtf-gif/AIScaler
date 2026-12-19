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
    private static final int W=512,H=256;
    private static final String V="attribute vec2 p;attribute vec2 uv;varying vec2 v;void main(){gl_Position=vec4(p,0.,1.);v=uv;}";
    private static final String F="#extension GL_OES_EGL_image_external : require\nprecision mediump float;varying vec2 v;uniform samplerExternalOES image;uniform mat4 m;void main(){gl_FragColor=texture2D(image,(m*vec4(v,0.,1.)).xy);}";
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final ByteBuffer pixels=ByteBuffer.allocateDirect(W*H*4);
    private final int[] fbo={0},texture={0};
    private int program;private boolean failed;
    private int packBuffer;private long readFence;
    boolean pending(){return readFence!=0;}
    private void discardReadback(){if(readFence!=0){GLES30.glDeleteSync(readFence);readFence=0;}if(packBuffer!=0){GLES30.glDeleteBuffers(1,new int[]{packBuffer},0);packBuffer=0;}}
    private final int[] current={0,0,0,0},candidate={0,0,0,0};
    private int confirmations;
    ContentCrop(){quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);}
    void reset(){discardReadback();java.util.Arrays.fill(current,0);java.util.Arrays.fill(candidate,0);confirmations=0;}
    boolean confirming(){return confirmations==1;}
    private RectF rect(){return new RectF(current[0]/(float)W,current[3]/(float)H,1f-current[1]/(float)W,1f-current[2]/(float)H);}
    private void init(boolean rgbaInput){
        if(program!=0)return;
        program=GameRenderer.link(V,rgbaInput?RgbaCapture.sampler2D(F):F);GLES20.glGenTextures(1,texture,0);GLES20.glGenFramebuffers(1,fbo,0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture[0]);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,W,H,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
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
                java.nio.Buffer mapped=GLES30.glMapBufferRange(GLES30.GL_PIXEL_PACK_BUFFER,0,W*H*4,GLES30.GL_MAP_READ_BIT);
                if(!(mapped instanceof ByteBuffer))throw new IllegalStateException("Crop map");
                try{pixels.clear();pixels.put((ByteBuffer)mapped);pixels.flip();}
                finally{if(!GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER))throw new IllegalStateException("Crop unmap");}
            }else{
            init(rgbaInput);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0]);GLES20.glViewport(0,0,W,H);GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(rgbaInput?GLES20.GL_TEXTURE_2D:GLES11Ext.GL_TEXTURE_EXTERNAL_OES,external);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program,"image"),0);GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program,"m"),1,false,matrix,0);
            int p=GLES20.glGetAttribLocation(program,"p"),u=GLES20.glGetAttribLocation(program,"uv");
            quad.position(0);GLES20.glEnableVertexAttribArray(p);GLES20.glVertexAttribPointer(p,2,GLES20.GL_FLOAT,false,16,quad);
            quad.position(2);GLES20.glEnableVertexAttribArray(u);GLES20.glVertexAttribPointer(u,2,GLES20.GL_FLOAT,false,16,quad);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);GLES20.glDisableVertexAttribArray(p);GLES20.glDisableVertexAttribArray(u);
            if(es3){
                if(packBuffer==0){
                    int[] ids=new int[1];GLES30.glGenBuffers(1,ids,0);packBuffer=ids[0];
                    if(packBuffer==0)throw new IllegalStateException("Crop PBO");
                    GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,packBuffer);
                    GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER,W*H*4,null,GLES30.GL_STREAM_READ);
                }else GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,packBuffer);
                GLES30.glReadPixels(0,0,W,H,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,0);
                readFence=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
                if(readFence==0||GLES20.glGetError()!=GLES20.GL_NO_ERROR)throw new IllegalStateException("Crop asynchronous readback");
                GLES20.glFlush();return rect();
            }
            pixels.position(0);GLES20.glReadPixels(0,0,W,H,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,pixels);
            }
            if(GLES20.glGetError()!=GLES20.GL_NO_ERROR)throw new IllegalStateException("Crop readback");
            int[] found={edge(true,false),edge(true,true),edge(false,false),edge(false,true)};
            // A stable centered inset can have a top-aligned picture and a larger
            // bottom margin. Only accept that asymmetry with strong bilateral bars.
            boolean inset=found[0]>=W/16&&found[1]>=W/16&&Math.abs(found[0]-found[1])<=W/32;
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
    private int edge(boolean vertical,boolean reverse){
        int length=vertical?W:H,cross=vertical?H:W,limit=length/3;
        int n=0;
        for(;n<=limit;n++){
            int coord=reverse?length-1-n:n;
            int dark=0,total=0;
            for(int i=cross/8;i<cross-cross/8;i++){
                int x=vertical?coord:i,y=vertical?i:coord,k=(y*W+x)*4;
                int value=Math.max(pixels.get(k)&255,Math.max(pixels.get(k+1)&255,pixels.get(k+2)&255));
                if(value<=8)dark++;total++;
            }
            if(dark*100<total*96)break;
        }
        if(n>limit)return -1;
        // A resampled boundary can contain several intermediate dark pixels.
        // Look a few columns inside the picture rather than testing only the edge.
        for(int d=0;d<6&&n+d<length;d++){
            int coord=reverse?length-1-n-d:n+d,bright=0,total=0;
            for(int i=cross/8;i<cross-cross/8;i++){
                int x=vertical?coord:i,y=vertical?i:coord,k=(y*W+x)*4;
                int value=Math.max(pixels.get(k)&255,Math.max(pixels.get(k+1)&255,pixels.get(k+2)&255));
                if(value>=14)bright++;total++;
            }
            if(bright*100>=total*15)return n>=2?Math.min(limit,n+1):0;
        }
        return -1;
    }
    void release(){if(program!=0)GLES20.glDeleteProgram(program);GLES20.glDeleteTextures(1,texture,0);GLES20.glDeleteFramebuffers(1,fbo,0);program=texture[0]=fbo[0]=0;failed=false;reset();}
}
