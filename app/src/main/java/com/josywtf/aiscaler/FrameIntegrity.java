package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES30;
import java.nio.*;

/** Asynchronous center fingerprints and GPU reductions over the full texture. */
final class FrameIntegrity {
    private static final int W=FrameStrip.W,H=FrameStrip.H,BYTES=W*H*4,STAGES=13;
    static final String TILE_TRACE="#version 300 es\nprecision highp float;precision highp int;"+
        "uniform highp sampler2D image,a,b;uniform mat4 uMatrix;uniform float kind,ratio;out vec4 result;"+
        "float lum(vec3 c){return dot(c,vec3(.25,.5,.25));}"+
        "void main(){ivec2 n=textureSize(image,0),tile=ivec2(gl_FragCoord.xy),grid=ivec2(64,8);"+
        "ivec2 lo=tile*n/grid,hi=(tile+1)*n/grid;vec4 peak=vec4(0.);"+
        "for(int j=lo.y;j<hi.y;j++)for(int i=lo.x;i<hi.x;i++){ivec2 p=ivec2(i,j);"+
        "vec3 c=texelFetch(image,p,0).rgb,x=texelFetch(image,min(p+ivec2(1,0),n-1),0).rgb,y=texelFetch(image,min(p+ivec2(0,1),n-1),0).rgb;"+
        "vec2 uv=(vec2(p)+.5)/vec2(n);if(kind>1.5){vec2 d=c.rg-128./255.;"+
        "vec2 prev=textureLod(a,uv,0.).rg-128./255.;float drift=ratio>0.?length(d+prev*ratio):0.;"+
        "peak=max(peak,vec4(max(length(c.rg-x.rg),length(c.rg-y.rg)),drift,1.-c.b,length(d)));}else{"+
        "vec3 left=textureLod(a,(uMatrix*vec4(uv,0.,1.)).xy,0.).rgb,right=textureLod(b,uv,0.).rgb;"+
        "float low=min(lum(left),lum(right)),high=max(lum(left),lum(right)),l=lum(c);"+
        "vec3 delta=abs(c-left);float err=kind<.5?max(delta.r,max(delta.g,delta.b)):max(0.,l-high);"+
        "peak=max(peak,vec4(low-l,max(abs(l-lum(x)),abs(l-lum(y))),err,1.-l));}}result=peak;}";
    private static final String V="attribute vec2 aPos;varying vec2 uv;void main(){gl_Position=vec4(aPos,0.,1.);uv=aPos*.5+.5;}";
    private static final String F="precision highp float;varying vec2 uv;uniform highp sampler2D image;uniform mat4 transform;void main(){gl_FragColor=vec4(texture2D(image,(transform*vec4(uv,0.,1.)).xy).rgb,1.);}";
    private final FloatBuffer quad=ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final int[] tex=new int[1],fbo=new int[1],pbo=new int[STAGES];
    private final long[] fence=new long[STAGES];
    private final byte[][] data=new byte[STAGES][BYTES];
    private int tiles,tilePos;
    private int program,pos,sampler,transform,submitted,received,serial;private long next,deadline;
    private final float[] strip=new float[16],mappedStrip=new float[16];
    private int width,height,phase,unmatched,outputWidth,outputHeight;
    private long a,b,outputId;
    private String cpuA,cpuB;
    private boolean active,failed,generated;private String latest="";
    FrameIntegrity(){quad.put(new float[]{-1,-1,1,-1,-1,1,1,1}).position(0);}
    private SessionLog log;
    private long started;
    // A suspect sample may advance the next full-texture check, never the active pair.
    void request(long now){if(!failed)next=Math.min(next,Math.max(now,started+AutoArtifact.MIN_TILE_INTERVAL));}
    void begin(boolean enabled,long now,boolean fresh,int w,int h,SessionLog log){
        if(this.log!=log){release();this.log=log;}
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
            if(!fresh||now<next||w<W||h<H)return;
            width=w;height=h;
            android.opengl.Matrix.setIdentityM(strip,0);
            strip[0]=W/(float)w;strip[5]=H/(float)h;
            strip[12]=((w-W)/2)/(float)w;strip[13]=((h-H)/2)/(float)h;
            a=b=Long.MIN_VALUE;cpuA=cpuB="na";phase=-1;outputId=-1;outputWidth=outputHeight=0;
            if(program==0)init();
            started=now;next=now+8_800_000_000L;deadline=now+150_000_000L;serial++;active=true;generated=false;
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
    void capture(int source,float[] matrix,int ring,long stamp,RgbaCapture capture){
        if(!active||capture==null||(submitted&4)!=0)return;
        if((submitted&1)==0){
            a=stamp;cpuA=capture.strips.lookup(stamp);
            sample(0,source,matrix);
            if(ring!=0){sample(1,ring,SuperResolution.IDENTITY);reduce(6,ring,source,source,matrix,0,0);}
        }else if((submitted&16)==0&&stamp!=a){
            b=stamp;cpuB=capture.strips.lookup(stamp);
            sample(4,source,matrix);sample(5,ring,SuperResolution.IDENTITY);if(ring!=0)reduce(7,ring,source,source,matrix,0,0);
        }
    }
    void flow(long left,long right,int coarse,int mid,int fine,int history,float ratio){
        if(!active||left!=a||right!=b||(submitted&256)!=0)return;
        reduce(8,coarse,coarse,coarse,SuperResolution.IDENTITY,2,0);
        reduce(9,mid,mid,mid,SuperResolution.IDENTITY,2,0);
        reduce(10,fine,ratio>0?history:fine,fine,SuperResolution.IDENTITY,2,ratio);
    }
    void synthesis(long left,long right,int output,int first,int second){
        if(active&&left==a&&right==b&&(submitted&2048)==0)
            reduce(11,output,first,second,SuperResolution.IDENTITY,1,0);
    }
    private void reduce(int stage,int image,int first,int second,float[] matrix,int kind,float ratio){
        if(!active)return;
        try{
            // Legacy full-texture reduction is only needed if a caller actually
            // submits a reduction. LSFG strip/viewport diagnostics do not use it.
            if(tiles==0){tiles=GameRenderer.link("#version 300 es\nin vec2 aPos;void main(){gl_Position=vec4(aPos,0.,1.);}",TILE_TRACE);tilePos=GLES20.glGetAttribLocation(tiles,"aPos");}
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0]);GLES20.glViewport(0,0,W,H);
            GLES20.glUseProgram(tiles);
            for(int i=0;i<3;i++){
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0+i);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,i==0?image:i==1?first:second);
                GLES20.glUniform1i(GLES20.glGetUniformLocation(tiles,i==0?"image":i==1?"a":"b"),i);
            }
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(tiles,"uMatrix"),1,false,matrix,0);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(tiles,"kind"),kind);
            GLES20.glUniform1f(GLES20.glGetUniformLocation(tiles,"ratio"),ratio);
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,0);quad.position(0);GLES20.glEnableVertexAttribArray(tilePos);
            try{GLES20.glVertexAttribPointer(tilePos,2,GLES20.GL_FLOAT,false,0,quad);GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);}
            finally{GLES20.glDisableVertexAttribArray(tilePos);}
            read(stage,0,0);
        }catch(RuntimeException|LinkageError e){fail();}
        finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);}
    }
    void selected(int texture,float[] matrix,boolean synth,long left,long right,float t,long id){
        if(!active||(submitted&4)!=0||left!=a||right!=(synth?b:a))return;
        // An original displayed before its midpoint must not consume the pair.
        if(!synth&&(submitted&2)!=0&&System.nanoTime()<deadline-60_000_000L)return;
        generated=synth;phase=Math.round(t*1000);outputId=id;
        sample(2,texture,matrix);
    }
    void output(int x,int y,int w,int h,long id){
        if(!active||id!=outputId||(submitted&4)==0||(submitted&8)!=0||w<W||h<H)return;
        // The output may be letterboxed or rounded differently from the
        // capture. Read the actual viewport centre, not the capture size.
        outputWidth=w;outputHeight=h;
        try{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);read(3,x+(w-W)/2,y+(h-H)/2);
            // The window surface is not a sampler. Keep a separate viewport thumbnail.
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER,fbo[0]);
            GLES30.glBlitFramebuffer(x,y,x+w,y+h,0,0,W,H,GLES20.GL_COLOR_BUFFER_BIT,GLES20.GL_NEAREST);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0]);read(12,0,0);
        }
        catch(RuntimeException|LinkageError e){fail();}
        finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    private void sample(int stage,int input,float[] matrix){
        if(!active||input<=0)return;
        try{
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0]);GLES20.glViewport(0,0,W,H);
            GLES20.glUseProgram(program);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,input);
            GLES20.glUniform1i(sampler,0);android.opengl.Matrix.multiplyMM(mappedStrip,0,matrix,0,strip,0);
            GLES20.glUniformMatrix4fv(transform,1,false,mappedStrip,0);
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
    private String hash(int i){return (received&(1<<i))==0?"na":FrameStrip.summary(ByteBuffer.wrap(data[i]),0,W*4);}
    private String peaks(int stage){
        if((received&(1<<stage))==0)return "na";
        int a=0,b=0,c=0,d=0,index=-1;
        for(int i=0;i<BYTES;i+=4){
            int value=data[stage][i]&255;
            if(value>a){a=value;index=i/4;}
            b=Math.max(b,data[stage][i+1]&255);c=Math.max(c,data[stage][i+2]&255);d=Math.max(d,data[stage][i+3]&255);
        }
        return a+"/"+b+"/"+c+"/"+d+"@"+index;
    }
    // Hex-encoded diagnostic metric maps, not source RGB. Four bytes per tile, bottom-up.
    private String metricMap(int stage){
        if((received&(1<<stage))==0)return "na";
        final char[] hex="0123456789abcdef".toCharArray();char[] out=new char[BYTES*2];
        for(int i=0;i<BYTES;i++){int v=data[stage][i]&255;out[2*i]=hex[v>>>4];out[2*i+1]=hex[v&15];}
        return new String(out);
    }
    private void publish(){
        int max=0,sum=0;if((received&3)==3)for(int p=0;p<BYTES;p++)if((p&3)!=3){int d=Math.abs((data[0][p]&255)-(data[1][p]&255));max=Math.max(max,d);sum+=d;}
        int maxB=0,sumB=0;if((received&48)==48)for(int p=0;p<BYTES;p++)if((p&3)!=3){int d=Math.abs((data[4][p]&255)-(data[5][p]&255));maxB=Math.max(maxB,d);sumB+=d;}
        if((received&12)!=12)unmatched++;
        latest=" tiles_copy_a="+peaks(6)+" tiles_copy_b="+peaks(7)+" tiles_motion="+peaks(8)+
            " tiles_mid="+peaks(9)+" tiles_refine="+peaks(10)+" tiles_synth="+peaks(11)+" viewport_grid="+hash(12)+
            " integrity_seq="+serial+" strip_rgb_tint_bright=64x8 integrity_a_ns="+a+
            " integrity_b_ns="+(b==Long.MIN_VALUE?-1:b)+" integrity_phase="+phase+" integrity_output_id="+outputId+
            " integrity_cpu="+cpuA+" integrity_cpu_b="+cpuB+" integrity_upload_b="+hash(4)+" integrity_ring_b="+hash(5)+" integrity_capture="+hash(0)+" integrity_ring="+hash(1)+" integrity_selected="+hash(2)+" integrity_selected_kind="+((received&4)==0?"na":generated?"synth":"original")+" integrity_output_center="+hash(3)+" integrity_output_viewport="+outputWidth+"x"+outputHeight+" integrity_copy_max="+((received&3)==3?max:-1)+" integrity_copy_mean_x100="+((received&3)==3?sum*100/(W*H*3):-1)+" integrity_copy_b_max="+((received&48)==48?maxB:-1)+" integrity_copy_b_mean_x100="+((received&48)==48?sumB*100/(W*H*3):-1);
        if(log!=null){
            log.event("INTEGRITY"+latest+" sample_start_ns="+started+" sample_end_ns="+System.nanoTime()+" submitted_mask="+Integer.toHexString(submitted)+" received_mask="+Integer.toHexString(received));
            for(int stage=0;stage<STAGES;stage++)if((received&(1<<stage))!=0&&(stage<6||stage==12)){
                log.evidence("INTEGRITY_RGB","integrity_seq="+serial+" output_id="+outputId+" stage="+stage+
                    " a_ns="+a+" b_ns="+b+" sample_ns="+started+" grid="+W+"x"+H+" format=RGBA8 origin=bottom_left",data[stage].clone());
            }
            for(int stage=6;stage<=11;stage++)if((received&(1<<stage))!=0){
                log.event("TILE_MAP integrity_seq="+serial+" output_id="+outputId+" stage="+stage+" rgba_metric_hex="+metricMap(stage));
                if(stage==6||stage==7||stage==11){
                    int flags=AutoArtifact.tiles(data[stage],stage!=11);
                    if(flags!=0)log.event("AUTO_ARTIFACT confidence=suspected stage="+(stage==11?"synth_tiles":stage==6?"capture_ring_a":"capture_ring_b")+
                        " candidates="+AutoArtifact.label(flags)+" integrity_seq="+serial+" output_id="+outputId+
                        " a_ns="+a+" b_ns="+b+" sample_ns="+started+" phase_permille="+phase+" peaks="+peaks(stage));
                }
            }
        }
    }
    String stats(){String s=failed?" integrity=unavailable":latest.isEmpty()?" integrity=idle":latest;latest="";return s+" integrity_unmatched="+unmatched;}
    private static void check(){if(GLES20.glGetError()!=GLES20.GL_NO_ERROR)throw new IllegalStateException("integrity GL");}
    private void fail(){if(log!=null)log.event("INTEGRITY_FAILED seq="+serial+" submitted_mask="+Integer.toHexString(submitted)+" received_mask="+Integer.toHexString(received));release();failed=true;GLES20.glGetError();}
    void release(){
        for(int i=0;i<STAGES;i++)if(fence[i]!=0){GLES30.glDeleteSync(fence[i]);fence[i]=0;}
        if(program!=0){GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,0);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES30.glDeleteBuffers(STAGES,pbo,0);GLES20.glDeleteFramebuffers(1,fbo,0);GLES20.glDeleteTextures(1,tex,0);GLES20.glDeleteProgram(program);}
        if(tiles!=0){GLES20.glDeleteProgram(tiles);tiles=0;}
        program=0;submitted=received=0;next=deadline=0;active=failed=false;latest="";
        java.util.Arrays.fill(pbo,0);tex[0]=fbo[0]=0;
    }
}
