package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES30;
import java.nio.*;

/** Sparse asynchronous diagnostic fingerprints, not a full-image corruption detector. */
final class FrameIntegrity {
    private static final int W=16,H=12,BYTES=W*H*4,STAGES=4;
    private static final String V="attribute vec2 aPos;varying vec2 uv;void main(){gl_Position=vec4(aPos,0.,1.);uv=aPos*.5+.5;}";
    private static final String F="precision highp float;varying vec2 uv;uniform sampler2D image;uniform mat4 transform;void main(){gl_FragColor=vec4(texture2D(image,(transform*vec4(uv,0.,1.)).xy).rgb,1.);}";
    private final FloatBuffer quad=ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final int[] tex=new int[1],fbo=new int[1],pbo=new int[STAGES];
    private final long[] fence=new long[STAGES];
    private final byte[][] data=new byte[STAGES][BYTES];
    private int program,pos,sampler,transform,submitted,received,serial;private long next,deadline;
    private boolean active,failed,generated;private String latest="";
    FrameIntegrity(){quad.put(new float[]{-1,-1,1,-1,-1,1,1,1}).position(0);}
    void begin(boolean enabled,long now,boolean fresh){
        active=false;
        if(!enabled){if(program!=0)release();return;}
        if(failed)return;
        try{
            poll();
            if(submitted!=0){
                if((submitted&12)==12||now>=deadline){
                    if(received!=submitted)return;
                    publish();submitted=received=0;
                }else{active=true;return;}
            }
            if(!fresh||now<next)return;
            if(program==0)init();
            next=now+3_000_000_000L;deadline=now+150_000_000L;serial++;active=true;generated=false;
        }catch(RuntimeException|LinkageError e){fail();}
    }
    private void init(){
        program=GameRenderer.link(V,F);pos=GLES20.glGetAttribLocation(program,"aPos");sampler=GLES20.glGetUniformLocation(program,"image");transform=GLES20.glGetUniformLocation(program,"transform");
        GLES20.glGenTextures(1,tex,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,tex[0]);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES30.GL_RGBA8,W,H,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
        GLES20.glGenFramebuffers(1,fbo,0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0]);GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,tex[0],0);
        if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("integrity FBO");
        GLES30.glGenBuffers(STAGES,pbo,0);
        for(int p:pbo){GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,p);GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER,BYTES,null,GLES30.GL_STREAM_READ);}
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);check();
    }
    void capture(int source,float[] matrix,int ring){if(active&&(submitted&1)==0){sample(0,source,matrix);sample(1,ring,SuperResolution.IDENTITY);}}
    void selected(int texture,boolean synth){
        if(active&&(submitted&4)==0&&(synth||System.nanoTime()>=deadline-60_000_000L)){generated=synth;sample(2,texture,SuperResolution.IDENTITY);}
    }
    void output(int x,int y,int w,int h){
        if(!active||(submitted&4)==0||(submitted&8)!=0||w<W||h<H)return;
        try{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);read(3,x+(w-W)/2,y+(h-H)/2);}
        catch(RuntimeException|LinkageError e){fail();}
    }
    private void sample(int stage,int input,float[] matrix){
        if(!active||input<=0)return;
        try{
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0]);GLES20.glViewport(0,0,W,H);
            GLES20.glUseProgram(program);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,input);
            GLES20.glUniform1i(sampler,0);GLES20.glUniformMatrix4fv(transform,1,false,matrix,0);
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,0);quad.position(0);GLES20.glEnableVertexAttribArray(pos);
            try{GLES20.glVertexAttribPointer(pos,2,GLES20.GL_FLOAT,false,0,quad);GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);}
            finally{GLES20.glDisableVertexAttribArray(pos);}
            read(stage,0,0);
        }catch(RuntimeException|LinkageError e){fail();}
        finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);}
    }
    private void read(int stage,int x,int y){
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,pbo[stage]);
        try{GLES30.glReadPixels(x,y,W,H,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,0);check();fence[stage]=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);if(fence[stage]==0)throw new IllegalStateException("integrity fence");submitted|=1<<stage;}
        finally{GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,0);}
    }
    private void poll(){
        for(int i=0;i<STAGES;i++){
            if(fence[i]==0)continue;
            int status=GLES30.glClientWaitSync(fence[i],0,0);
            if(status==GLES30.GL_TIMEOUT_EXPIRED)continue;
            if(status==GLES30.GL_WAIT_FAILED)throw new IllegalStateException("integrity wait");
            GLES30.glDeleteSync(fence[i]);fence[i]=0;GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,pbo[i]);
            try{Buffer mapped=GLES30.glMapBufferRange(GLES30.GL_PIXEL_PACK_BUFFER,0,BYTES,GLES30.GL_MAP_READ_BIT);
                if(mapped==null)throw new IllegalStateException("integrity map");
                try{if(!(mapped instanceof ByteBuffer))throw new IllegalStateException("integrity map type");((ByteBuffer)mapped).get(data[i]);}
                finally{GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER);}
                received|=1<<i;
            }finally{GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,0);}
        }
    }
    private String hash(int i){if((received&(1<<i))==0)return "na";int h=0x811c9dc5;for(int p=0;p<BYTES;p++)if((p&3)!=3)h=(h^(data[i][p]&255))*0x01000193;return Integer.toHexString(h);}
    private void publish(){
        int max=0,sum=0;if((received&3)==3)for(int p=0;p<BYTES;p++)if((p&3)!=3){int d=Math.abs((data[0][p]&255)-(data[1][p]&255));max=Math.max(max,d);sum+=d;}
        latest=" integrity_seq="+serial+" integrity_capture="+hash(0)+" integrity_ring="+hash(1)+" integrity_selected="+hash(2)+" integrity_selected_kind="+((received&4)==0?"na":generated?"synth":"original")+" integrity_output_center="+hash(3)+" integrity_copy_max="+((received&3)==3?max:-1)+" integrity_copy_mean_x100="+((received&3)==3?sum*100/(W*H*3):-1);
    }
    String stats(){String s=failed?" integrity=unavailable":latest.isEmpty()?" integrity=idle":latest;latest="";return s;}
    private static void check(){if(GLES20.glGetError()!=GLES20.GL_NO_ERROR)throw new IllegalStateException("integrity GL");}
    private void fail(){release();failed=true;}
    void release(){
        for(int i=0;i<STAGES;i++)if(fence[i]!=0){GLES30.glDeleteSync(fence[i]);fence[i]=0;}
        if(program!=0){GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES30.glDeleteBuffers(STAGES,pbo,0);GLES20.glDeleteFramebuffers(1,fbo,0);GLES20.glDeleteTextures(1,tex,0);GLES20.glDeleteProgram(program);}
        program=0;submitted=received=0;next=deadline=0;active=failed=false;latest="";
        java.util.Arrays.fill(pbo,0);tex[0]=fbo[0]=0;
    }
}
