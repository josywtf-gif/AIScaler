package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES30;
import java.nio.Buffer;
import java.nio.ByteBuffer;

// GL-thread only. Independent FBO/PBOs, no writes into live textures, no GPU wait.
// Atlas tiles, bottom-up: A, B, selected / window buffer, forward flow, reverse flow.
final class EvidenceCapture {
    private static final int SLOTS=3;
    private final int[] fbo=new int[2],tex=new int[1],pbo=new int[SLOTS];
    private final long[] fences=new long[SLOTS];
    private final String[] metadata=new String[SLOTS];
    private SessionLog session;
    private int w,h,bytes;
    private long next,interval=EvidenceCodec.INTERVAL;
    private boolean failed;
    private int requested,submitted,completed,budgetDrops,busyDrops,readDrops;
    private long maxCpuNs;

    void begin(SessionLog log,long minimumInterval){
        if(log!=session){
            release();session=log;failed=false;next=0;interval=EvidenceCodec.INTERVAL;
            requested=submitted=completed=budgetDrops=busyDrops=readDrops=0;maxCpuNs=0;
        }
        interval=Math.max(interval,minimumInterval);
        if(session==null||failed||fbo[0]==0)return;
        // Avoid touching GL state when no diagnostic readback is pending.
        boolean pending=false;for(long fence:fences)if(fence!=0){pending=true;break;}
        if(!pending)return;
        try{
            for(int i=0;i<SLOTS;i++){
                if(fences[i]==0)continue;
                int state=GLES30.glClientWaitSync(fences[i],0,0);
                if(state==GLES30.GL_TIMEOUT_EXPIRED)continue;
                GLES30.glDeleteSync(fences[i]);fences[i]=0;
                if(state==GLES30.GL_WAIT_FAILED){readDrops++;session.event("EVIDENCE_DROP reason=fence "+metadata[i]);metadata[i]=null;continue;}
                GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,pbo[i]);
                Buffer mapped=GLES30.glMapBufferRange(GLES30.GL_PIXEL_PACK_BUFFER,0,bytes,GLES30.GL_MAP_READ_BIT);
                if(mapped instanceof ByteBuffer){
                    byte[] data=new byte[bytes];boolean ok;
                    try{((ByteBuffer)mapped).get(data);}finally{ok=GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER);}
                    if(ok){completed++;session.evidence("ATLAS",metadata[i],data);}
                    else{readDrops++;session.event("EVIDENCE_DROP reason=unmap "+metadata[i]);}
                }else{if(mapped!=null)GLES30.glUnmapBuffer(GLES30.GL_PIXEL_PACK_BUFFER);readDrops++;session.event("EVIDENCE_DROP reason=map "+metadata[i]);}
                metadata[i]=null;
            }
        }catch(RuntimeException|LinkageError e){fail(e);}
        finally{GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,0);}
    }
    private void init(int width,int height){
        w=EvidenceCodec.width(width,height);h=EvidenceCodec.height(width,height);
        int aw=w*EvidenceCodec.COLS,ah=h*EvidenceCodec.ROWS;bytes=aw*ah*4;
        GLES20.glGenTextures(1,tex,0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,tex[0]);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES30.GL_RGBA8,aw,ah,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
        GLES20.glGenFramebuffers(2,fbo,0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0]);
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,tex[0],0);
        if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("atlas FBO");
        GLES30.glGenBuffers(SLOTS,pbo,0);
        for(int p:pbo){GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,p);GLES30.glBufferData(GLES30.GL_PIXEL_PACK_BUFFER,bytes,null,GLES30.GL_STREAM_READ);}
        GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,0);
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);check();
    }
    boolean due(long now){return due(now,false);}
    boolean due(long now,boolean sameProbe){return session!=null&&!failed&&EvidenceCodec.due(now,next,interval,sameProbe);}
    void backoff(long id){if(session!=null&&!failed)session.event("EVIDENCE_DROP reason=backoff submission_id="+id);}
    void skipped(long id,boolean sameProbe){
        if(session==null||failed)return;
        requested++;budgetDrops++;
        if(sameProbe)session.event("EVIDENCE_DROP reason=budget submission_id="+id);
        next=System.nanoTime()+interval;
    }
    void capture(long id,long sampleNs,int sourceW,int sourceH,int a,int b,int selected,
                 int forward,int backward,int fw,int fh,int vx,int vy,int vw,int vh,String info){
        if(session==null||failed||sourceW<=0||sourceH<=0||vw<=0||vh<=0)return;
        requested++;long started=System.nanoTime();next=started+interval;
        try{
            if(fbo[0]==0)init(sourceW,sourceH);
            int i=-1;for(int j=0;j<SLOTS;j++)if(fences[j]==0){i=j;break;}
            if(i<0){busyDrops++;session.event("EVIDENCE_DROP reason=busy submission_id="+id);return;}
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER,fbo[0]);
            GLES20.glClearColor(0,0,0,0);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            int mask=0;
            if(a>0){texture(a,sourceW,sourceH,0);mask|=1;}
            if(b>0){texture(b,sourceW,sourceH,1);mask|=2;}
            if(selected>0){texture(selected,sourceW,sourceH,2);mask|=4;}
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER,0);
            blit(vx,vy,vw,vh,3);mask|=8;
            if(forward>0&&fw>0&&fh>0){texture(forward,fw,fh,4);mask|=16;}
            if(backward>0&&fw>0&&fh>0){texture(backward,fw,fh,5);mask|=32;}
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0]);
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,pbo[i]);
            GLES30.glReadPixels(0,0,w*EvidenceCodec.COLS,h*EvidenceCodec.ROWS,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,0);
            check();
            fences[i]=GLES30.glFenceSync(GLES30.GL_SYNC_GPU_COMMANDS_COMPLETE,0);
            if(fences[i]==0)throw new IllegalStateException("atlas fence");
            metadata[i]="submission_id="+id+" sample_ns="+sampleNs+" atlas="+(w*EvidenceCodec.COLS)+"x"+(h*EvidenceCodec.ROWS)+
                " panel="+w+"x"+h+" origin=bottom_left layout=A,B,selected;window,forward,backward available_mask="+mask+
                " source="+sourceW+"x"+sourceH+" field="+fw+"x"+fh+" viewport="+vx+","+vy+","+vw+","+vh+" "+info;
            submitted++;
        }catch(RuntimeException|LinkageError e){fail(e);}
        finally{
            GLES30.glBindBuffer(GLES30.GL_PIXEL_PACK_BUFFER,0);
            if(fbo[1]!=0){
                GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER,fbo[1]);
                GLES30.glFramebufferTexture2D(GLES30.GL_READ_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,0,0);
            }
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
            GLES20.glClearColor(0,0,0,1);
            long cost=System.nanoTime()-started;maxCpuNs=Math.max(maxCpuNs,cost);
            if(cost>2_000_000L){interval=EvidenceCodec.backoff(interval);next=started+interval;}
        }
    }
    private void texture(int id,int sw,int sh,int stage){
        GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER,fbo[1]);
        GLES30.glFramebufferTexture2D(GLES30.GL_READ_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,id,0);
        if(GLES30.glCheckFramebufferStatus(GLES30.GL_READ_FRAMEBUFFER)!=GLES30.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("atlas read FBO stage="+stage);
        blit(0,0,sw,sh,stage);
    }
    private void blit(int sx,int sy,int sw,int sh,int stage){
        int x=EvidenceCodec.x(stage,w),y=EvidenceCodec.y(stage,h);
        GLES30.glBlitFramebuffer(sx,sy,sx+sw,sy+sh,x,y,x+w,y+h,GLES20.GL_COLOR_BUFFER_BIT,GLES20.GL_NEAREST);
    }
    private static void check(){int e=GLES20.glGetError();if(e!=GLES20.GL_NO_ERROR)throw new IllegalStateException("atlas GL "+e);}
    private void fail(Throwable e){if(session!=null)session.event("EVIDENCE_UNAVAILABLE error="+e);release();failed=true;}
    String stats(){
        String s=" evidence_requested="+requested+" evidence_submitted="+submitted+" evidence_completed="+completed+
            " evidence_budget_drops="+budgetDrops+" evidence_busy_drops="+busyDrops+" evidence_read_drops="+readDrops+
            " evidence_cpu_max_us="+maxCpuNs/1000+" evidence_interval_ms="+interval/1_000_000+" evidence_failed="+failed;
        requested=submitted=completed=budgetDrops=busyDrops=readDrops=0;maxCpuNs=0;return s;
    }
    void release(){
        for(int i=0;i<SLOTS;i++){
            if(fences[i]!=0){GLES30.glDeleteSync(fences[i]);fences[i]=0;readDrops++;if(session!=null)session.event("EVIDENCE_DROP reason=release "+metadata[i]);}
            metadata[i]=null;
        }
        if(fbo[0]!=0||fbo[1]!=0)GLES20.glDeleteFramebuffers(2,fbo,0);
        if(tex[0]!=0)GLES20.glDeleteTextures(1,tex,0);
        if(pbo[0]!=0||pbo[1]!=0||pbo[2]!=0)GLES30.glDeleteBuffers(SLOTS,pbo,0);
        java.util.Arrays.fill(fbo,0);java.util.Arrays.fill(tex,0);java.util.Arrays.fill(pbo,0);
        next=0;
    }
}
