package com.josywtf.aiscaler;

import android.content.SharedPreferences;
import android.graphics.SurfaceTexture;
import android.opengl.*;
import android.os.SystemClock;
import android.view.Surface;
import java.nio.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

// GPU-only external texture pipeline. The latest producer buffer wins.
final class GameRenderer implements GLSurfaceView.Renderer {
    private int sourceWidth,sourceHeight;private boolean resizing;
    interface Listener {void surface(Surface surface);void frame(int source,int output,int generated);void generationError(String message);void error(String message);}
    private final GLSurfaceView view;private final SharedPreferences prefs;private final Listener listener;
    private final AtomicBoolean pending=new AtomicBoolean();
    private final FloatBuffer quad=ByteBuffer.allocateDirect(16*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final float[] matrix=new float[16],drawMatrix=new float[16],cropTransform=new float[16];
    private final ContentCrop crop=new ContentCrop();private volatile android.graphics.RectF activeCrop=new android.graphics.RectF(0,0,1,1);private long nextCropProbe;private boolean lastStretch;
    android.graphics.RectF sourceCrop(){return new android.graphics.RectF(activeCrop);}
    private SurfaceTexture texture;private Surface surface;
    private int program,tex,position,uv,transform,quality,sat,step;
    private int outW=1,outH=1,count,outputCount,generatedCount;private long since,lastTimestamp;private boolean valid,first;
    private LsfgInterpolator interpolation;private int lastMode,lastTarget,slots=1,lastSlot=-1;private long pairStart,sourceId,lastOriginal=-1,submittedId=-1,previousSubmitted=-1,desiredSince;private int pendingMultiplier;private boolean pairValid;private int batchSlots,batchSlot;private long batchId,clockDue;private double period=33_333_333.;private final FrameGeneration.Cadence cadence=new FrameGeneration.Cadence();
    private volatile long nextDue=Long.MAX_VALUE,nextAllowed;private volatile int displayCap=60;private volatile boolean generationFault;
    private final AtomicBoolean workerWake=new AtomicBoolean();
    private boolean generationPaused,bypass;private int bypassSamples;
    boolean needsPulse(long now){
        return now+2_000_000L>=nextAllowed&&(pending.get()||workerWake.get()||now+2_000_000L>=nextDue);
    }
    // These are GL-thread events, before pausing and after resuming GLSurfaceView.
    void pauseGeneration(){generationPaused=true;resetGeneration();}
    void resumeGeneration(){generationPaused=false;nextAllowed=0;view.requestRender();}
    private void resetGeneration(){
        if(interpolation!=null){interpolation.release();interpolation=null;}
        batchSlots=batchSlot=0;clockDue=0;submittedId=previousSubmitted=-1;pairValid=false;
        cadence.reset();nextDue=Long.MAX_VALUE;nextAllowed=0;lastSlot=-1;workerWake.set(false);
        bypass=false;bypassSamples=0;
    }
    void displayCap(int cap){displayCap=Math.max(1,cap);}
    private static final String VERTEX="attribute vec2 aPos; attribute vec2 aUV; varying vec2 vUV; void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    static final String FRAGMENT=
        "#extension GL_OES_EGL_image_external : require\n"+
        "precision highp float; varying vec2 vUV; uniform samplerExternalOES image; uniform mat4 uMatrix; uniform vec2 uStep; uniform float uQuality,uSat;"+
        "vec3 fetch(vec2 p){vec2 q=clamp(p,uStep*0.5,vec2(1.)-uStep*0.5);return texture2D(image,(uMatrix*vec4(q,0.,1.)).xy).rgb;}"+
        "float lum(vec3 c){return dot(c,vec3(0.2126,0.7152,0.0722));}"+
        "void main(){vec3 c=fetch(vUV);float y=lum(c);float q=clamp(uQuality,0.,1.);float boost=0.;"+
        "if(q>0.){float yl=lum(fetch(vUV-vec2(uStep.x,0.)));float yr=lum(fetch(vUV+vec2(uStep.x,0.)));float yt=lum(fetch(vUV+vec2(0.,uStep.y)));float yb=lum(fetch(vUV-vec2(0.,uStep.y)));"+
        "float gx=abs(yl-yr),gy=abs(yt-yb);float span=max(y,max(max(yl,yr),max(yt,yb)))-min(y,min(min(yl,yr),min(yt,yb)));"+
        "float wx=(gy+0.025)/(gx+gy+0.05);float local=mix((yt+yb)*0.5,(yl+yr)*0.5,wx);"+
        "float limit=min(0.34,0.020+span*(0.40+0.65*q));boost=clamp((y-local)*(4.2*q+1.6*q*q),-limit,limit);}"+
        "vec3 result=c+vec3(boost);result=mix(result,clamp((result-0.5)*(1.+0.10*q)+0.5,0.,1.),q);float gray=lum(result);result=mix(vec3(gray),result,uSat);gl_FragColor=vec4(clamp(result,0.,1.),1.);}";
    GameRenderer(GLSurfaceView v,SharedPreferences p,int width,int height,Listener l){sourceWidth=width;sourceHeight=height;view=v;prefs=p;listener=l;quad.put(new float[]{-1,-1,0,0, 1,-1,1,0, -1,1,0,1, 1,1,1,1}).position(0);}
    @Override public void onSurfaceCreated(GL10 unused,EGLConfig config){
        try{
            release();resizing=false;valid=false;first=false;generationFault=false;resetTiming();
            program=link(VERTEX,FRAGMENT);
            position=GLES20.glGetAttribLocation(program,"aPos");uv=GLES20.glGetAttribLocation(program,"aUV");transform=uniform("uMatrix");quality=uniform("uQuality");sat=uniform("uSat");step=uniform("uStep");
            int[] ids=new int[1];GLES20.glGenTextures(1,ids,0);tex=ids[0];GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,tex);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
            texture=new SurfaceTexture(tex);texture.setDefaultBufferSize(sourceWidth,sourceHeight);texture.setOnFrameAvailableListener(t->{if(t==texture){pending.set(true);if(FrameGeneration.mode(prefs)==0||generationFault)view.requestRender();}});
            surface=new Surface(texture);valid=true;listener.surface(surface);
        }catch(RuntimeException e){listener.error("OpenGL: "+e.getMessage());}
    }
    @Override public void onSurfaceChanged(GL10 gl,int width,int height){outW=width;outH=height;}
    @Override public void onDrawFrame(GL10 gl){
        GLES20.glViewport(0,0,outW,outH);GLES20.glClearColor(0,0,0,1);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        if(!valid||texture==null||resizing)return;
        try{
            long now=System.nanoTime();boolean fresh=false;long oldTimestamp=lastTimestamp;
            int requested=FrameGeneration.mode(prefs);if(requested==0)generationFault=false;
            int mode=generationFault||generationPaused?0:requested;
            int cap=FrameGeneration.cap(mode,displayCap);
            if(mode!=lastMode||cap!=lastTarget){
                resetGeneration();lastMode=mode;lastTarget=cap;
            }
            workerWake.set(false);nextDue=Long.MAX_VALUE;
            nextAllowed=mode>0?now+1_000_000_000L/cap:0;
            if(pending.getAndSet(false)){texture.updateTexImage();texture.getTransformMatrix(matrix);long ts=texture.getTimestamp();if(ts!=lastTimestamp){
                lastTimestamp=ts;sourceId++;count++;fresh=true;
                if(first){long delta=ts-oldTimestamp;if(delta>=6_000_000L&&delta<=150_000_000L){period=period*.65+delta*.35;}else if(delta>150_000_000L||delta<=0){pairValid=false;previousSubmitted=-1;period=33_333_333.;cadence.reset();}}
                else{first=true;listener.frame(0,0,0);}
            }}
            if(!first)return;
            boolean stretch=prefs.getBoolean("stretch",true);
            android.graphics.RectF oldCrop=activeCrop;
            if(!stretch){if(lastStretch)crop.reset();activeCrop=new android.graphics.RectF(0,0,1,1);nextCropProbe=0;}
            else if(now>=nextCropProbe){
                nextCropProbe=now+750_000_000L;
                activeCrop=crop.sample(tex,matrix);
                if(crop.confirming())view.postDelayed(view::requestRender,800);
            }
            boolean geometryChanged=lastStretch!=stretch||!oldCrop.equals(activeCrop);
            lastStretch=stretch;
            // Crop is applied only at presentation; never recreate a Vulkan context for a border change.
            android.graphics.RectF c=activeCrop;
            android.opengl.Matrix.setIdentityM(cropTransform,0);
            cropTransform[0]=c.width();cropTransform[5]=c.height();cropTransform[12]=c.left;cropTransform[13]=1f-c.bottom;
            android.opengl.Matrix.multiplyMM(drawMatrix,0,matrix,0,cropTransform,0);
            android.graphics.Rect r=fit(outW,outH,sourceWidth,sourceHeight,stretch);
            // When the source already reaches the output cap, interpolation cannot
            // add useful frames. Hysteresis avoids repeatedly rebuilding Vulkan.
            if(mode>0&&fresh){
                double ratio=period*cap/1_000_000_000.0;
                boolean change=bypass?ratio>1.18:ratio<1.08;
                bypassSamples=change?bypassSamples+1:0;
                if(bypassSamples>=(bypass?6:12)){
                    boolean next=!bypass;resetGeneration();bypass=next;
                    nextAllowed=now+1_000_000_000L/cap;
                }
            }
            if(mode>0&&!bypass){
                try{
                    if(!LosslessFile.present(view.getContext()))throw new IllegalStateException("Добавьте Lossless.dll в настройках");
                    int desired=FrameGeneration.nativeMultiplier(mode,period,cap);
                    if(desired!=pendingMultiplier){pendingMultiplier=desired;desiredSince=now;}
                    if(fresh&&interpolation!=null&&interpolation.phase()==1&&desired!=interpolation.multiplier()&&now-desiredSince>3_000_000_000L){
                        interpolation.release();interpolation=null;previousSubmitted=-1;batchSlots=batchSlot=0;clockDue=0;
                    }
                    if(interpolation==null){
                        LsfgInterpolator candidate=new LsfgInterpolator(()->workerWake.set(true));
                        if(candidate.ensure(LosslessFile.file(view.getContext()).getAbsolutePath(),sourceWidth,sourceHeight,desired)){
                            interpolation=candidate;submittedId=previousSubmitted=-1;pairValid=false;lastSlot=-1;
                        }else nextDue=now+33_000_000L; // old context is still retiring; show original
                    }
                    if(interpolation!=null){
                    interpolation.check(System.nanoTime());
                    int state=interpolation.phase();
                    float q=ImageQuality.amount(prefs),s=ImageQuality.saturation(prefs);
                    if(state==3&&batchSlot>=batchSlots&&(batchSlots==0||now+2_000_000L>=clockDue)){
                        batchSlots=interpolation.ready()&&slots>1?slots:1;
                        interpolation.snapshot(batchSlots);batchSlot=0;batchId=submittedId;
                        interpolation.consume();state=1;
                    }
                    if(state==1&&sourceId!=submittedId){
                        slots=Math.min(interpolation.multiplier(),cadence.slots(mode,period,cap));
                        interpolation.capture(tex,matrix);submittedId=sourceId;state=2;
                    }
                    if(state==0||state==2)nextDue=interpolation.deadline();
                    if(batchSlots>0){
                        long interval=Math.max(1_000_000_000L/cap,(long)(period/batchSlots));
                        if(clockDue==0||now-clockDue>interval*2)clockDue=now;
                        if(batchSlot<batchSlots&&now+2_000_000L>=clockDue){
                            batchSlot++;clockDue+=interval;outputCount++;
                            if(batchSlot<batchSlots)generatedCount++;else lastOriginal=batchId;
                        }
                        if(batchSlot<batchSlots)nextDue=Math.min(nextDue,clockDue);
                        else if(interpolation.phase()==3)nextDue=Math.max(now,clockDue);
                        GLES20.glViewport(r.left,outH-r.bottom,r.width(),r.height());
                        interpolation.renderBatch(Math.max(1,batchSlot),batchSlots,cropTransform,q,s);
                        report();return;
                    }
                    }
                }catch(RuntimeException|LinkageError e){
                    generationFault=true;if(interpolation!=null){interpolation.release();interpolation=null;}
                    GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);nextDue=Long.MAX_VALUE;nextAllowed=0;listener.generationError(e.toString());
                }
            }
            if(sourceId!=lastOriginal){lastOriginal=sourceId;outputCount++;}
            report();
            GLES20.glViewport(r.left,outH-r.bottom,r.width(),r.height());GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,tex);GLES20.glUniform1i(uniform("image"),0);
            GLES20.glUniformMatrix4fv(transform,1,false,drawMatrix,0);GLES20.glUniform2f(step,1f/sourceWidth,1f/sourceHeight);
            GLES20.glUniform1f(quality,ImageQuality.amount(prefs));GLES20.glUniform1f(sat,ImageQuality.saturation(prefs));
            quad.position(0);GLES20.glEnableVertexAttribArray(position);GLES20.glVertexAttribPointer(position,2,GLES20.GL_FLOAT,false,16,quad);
            quad.position(2);GLES20.glEnableVertexAttribArray(uv);GLES20.glVertexAttribPointer(uv,2,GLES20.GL_FLOAT,false,16,quad);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);GLES20.glDisableVertexAttribArray(position);GLES20.glDisableVertexAttribArray(uv);
        }catch(RuntimeException e){valid=false;listener.error("GPU: "+e.getMessage());}
    }
    private void report(){long now=SystemClock.elapsedRealtime();long elapsed=now-since;if(elapsed>=1000){listener.frame(Math.round(count*1000f/elapsed),Math.round(outputCount*1000f/elapsed),Math.round(generatedCount*1000f/elapsed));count=outputCount=generatedCount=0;since=now;}}
    private void resetTiming(){batchSlots=batchSlot=0;clockDue=0;count=outputCount=generatedCount=0;lastTimestamp=Long.MIN_VALUE;since=SystemClock.elapsedRealtime();lastOriginal=submittedId=previousSubmitted=-1;pairValid=false;sourceId=0;lastSlot=-1;nextDue=Long.MAX_VALUE;nextAllowed=0;period=33_333_333.;lastMode=lastTarget=pendingMultiplier=0;desiredSince=0;cadence.reset();}
    // GL-thread only. Keep the same SurfaceTexture and EGL context on normal rotation.
    void prepareResize(int w,int h){
        resizing=true;sourceWidth=w;sourceHeight=h;first=false;pending.set(false);crop.reset();activeCrop=new android.graphics.RectF(0,0,1,1);nextCropProbe=0;
        if(interpolation!=null){interpolation.release();interpolation=null;}resetTiming();
        if(texture!=null)texture.setDefaultBufferSize(w,h);
    }
    void completeResize(){resizing=false;view.requestRender();}
    static android.graphics.Rect fit(int width,int height,int sourceWidth,int sourceHeight,boolean stretch){
        if(stretch||width<=0||height<=0)return new android.graphics.Rect(0,0,width,height);
        float s=Math.min(width/(float)sourceWidth,height/(float)sourceHeight);int w=Math.round(sourceWidth*s),h=Math.round(sourceHeight*s);
        return new android.graphics.Rect((width-w)/2,(height-h)/2,(width-w)/2+w,(height-h)/2+h);
    }
    private int uniform(String name){return GLES20.glGetUniformLocation(program,name);}
    private static int shader(int type,String src){int id=GLES20.glCreateShader(type);GLES20.glShaderSource(id,src);GLES20.glCompileShader(id);int[] ok=new int[1];GLES20.glGetShaderiv(id,GLES20.GL_COMPILE_STATUS,ok,0);if(ok[0]==0){String msg=GLES20.glGetShaderInfoLog(id);GLES20.glDeleteShader(id);throw new IllegalStateException(msg);}return id;}
    static int link(String v,String f){int a=shader(GLES20.GL_VERTEX_SHADER,v),b=shader(GLES20.GL_FRAGMENT_SHADER,f),p=GLES20.glCreateProgram();GLES20.glAttachShader(p,a);GLES20.glAttachShader(p,b);GLES20.glLinkProgram(p);GLES20.glDeleteShader(a);GLES20.glDeleteShader(b);int[] ok=new int[1];GLES20.glGetProgramiv(p,GLES20.GL_LINK_STATUS,ok,0);if(ok[0]==0)throw new IllegalStateException(GLES20.glGetProgramInfoLog(p));return p;}
    void release(){crop.release();activeCrop=new android.graphics.RectF(0,0,1,1);nextCropProbe=0;lastStretch=false;valid=false;pending.set(false);nextDue=Long.MAX_VALUE;nextAllowed=0;if(interpolation!=null){interpolation.release();interpolation=null;}if(surface!=null){surface.release();surface=null;}if(texture!=null){texture.setOnFrameAvailableListener(null);texture.release();texture=null;}program=0;tex=0;}
}
