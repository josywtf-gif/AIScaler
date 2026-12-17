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
    interface Listener {void surface(Surface surface);void frame(int fps);void error(String message);}
    private final GLSurfaceView view;private final SharedPreferences prefs;private final Listener listener;
    private final AtomicBoolean pending=new AtomicBoolean();
    private final FloatBuffer quad=ByteBuffer.allocateDirect(16*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final float[] matrix=new float[16];
    private SurfaceTexture texture;private Surface surface;
    private int program,tex,position,uv,transform,mode,quality,sat,step;
    private int outW=1,outH=1,count;private long since,lastTimestamp;private boolean valid,first;
    private static final String VERTEX="attribute vec2 aPos; attribute vec2 aUV; varying vec2 vUV; void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    private static final String FRAGMENT=
        "#extension GL_OES_EGL_image_external : require\n"+
        "precision highp float; varying vec2 vUV; uniform samplerExternalOES image; uniform mat4 uMatrix; uniform vec2 uStep; uniform int uMode; uniform float uQuality,uSat;"+
        "vec3 fetch(vec2 p){vec2 q=clamp(p,uStep*0.5,vec2(1.)-uStep*0.5);return texture2D(image,(uMatrix*vec4(q,0.,1.)).xy).rgb;}"+
        "float weight(float x){x=abs(x);if(x<1.)return 1.5*x*x*x-2.5*x*x+1.;if(x<2.)return -0.5*x*x*x+2.5*x*x-4.*x+2.;return 0.;}"+
        "vec3 cubic(vec2 p){vec2 pos=p/uStep-0.5;vec2 base=floor(pos);vec2 f=fract(pos);vec3 c=vec3(0.);"+
        "for(int j=-1;j<=2;j++){for(int i=-1;i<=2;i++){vec2 off=vec2(float(i),float(j));c+=fetch((base+off+0.5)*uStep)*weight(float(i)-f.x)*weight(float(j)-f.y);}}return c;}"+
        "float lum(vec3 c){return dot(c,vec3(0.2126,0.7152,0.0722));}"+
        "void main(){vec3 c=fetch(vUV);float y=lum(c);float q=clamp(uQuality,0.,1.);vec3 base=c;float detail;float gain;float span;"+
        "if(uMode==0){float a=lum(fetch(vUV+uStep));float b=lum(fetch(vUV-uStep));detail=y-(a+b)*0.5;span=max(y,max(a,b))-min(y,min(a,b));gain=0.18+1.65*q;}"+
        "else{vec3 l=fetch(vUV-vec2(uStep.x,0.));vec3 r=fetch(vUV+vec2(uStep.x,0.));vec3 t=fetch(vUV+vec2(0.,uStep.y));vec3 b=fetch(vUV-vec2(0.,uStep.y));"+
        "float yl=lum(l),yr=lum(r),yt=lum(t),yb=lum(b);float gx=abs(yl-yr),gy=abs(yt-yb);"+
        "span=max(y,max(max(yl,yr),max(yt,yb)))-min(y,min(min(yl,yr),min(yt,yb)));"+
        "if(uMode==1){float wx=(gy+0.025)/(gx+gy+0.05);float local=mix((yt+yb)*0.5,(yl+yr)*0.5,wx);detail=y-local;gain=0.45+1.85*q;}"+
        "else{vec3 bicubic=cubic(vUV);vec3 lo=min(c,min(min(l,r),min(t,b)));vec3 hi=max(c,max(max(l,r),max(t,b)));base=clamp(bicubic,lo-0.025,hi+0.025);detail=lum(base)-(yl+yr+yt+yb)*0.25;gain=0.55+1.95*q;}}"+
        "float limit=min(0.20,0.012+span*(0.25+0.40*q));float boost=clamp(detail*gain,-limit,limit);"+
        "vec3 result=base+vec3(boost);float gray=lum(result);result=mix(vec3(gray),result,uSat);gl_FragColor=vec4(clamp(result,0.,1.),1.);}";
    GameRenderer(GLSurfaceView v,SharedPreferences p,int width,int height,Listener l){sourceWidth=width;sourceHeight=height;view=v;prefs=p;listener=l;quad.put(new float[]{-1,-1,0,0, 1,-1,1,0, -1,1,0,1, 1,1,1,1}).position(0);}
    @Override public void onSurfaceCreated(GL10 unused,EGLConfig config){
        try{
            release();resizing=false;valid=false;first=false;count=0;lastTimestamp=Long.MIN_VALUE;since=SystemClock.elapsedRealtime();
            program=link(VERTEX,FRAGMENT);
            position=GLES20.glGetAttribLocation(program,"aPos");uv=GLES20.glGetAttribLocation(program,"aUV");transform=uniform("uMatrix");mode=uniform("uMode");quality=uniform("uQuality");sat=uniform("uSat");step=uniform("uStep");
            int[] ids=new int[1];GLES20.glGenTextures(1,ids,0);tex=ids[0];GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,tex);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
            texture=new SurfaceTexture(tex);texture.setDefaultBufferSize(sourceWidth,sourceHeight);texture.setOnFrameAvailableListener(t->{if(t==texture){pending.set(true);view.requestRender();}});
            surface=new Surface(texture);valid=true;listener.surface(surface);
        }catch(RuntimeException e){listener.error("OpenGL: "+e.getMessage());}
    }
    @Override public void onSurfaceChanged(GL10 gl,int width,int height){outW=width;outH=height;}
    @Override public void onDrawFrame(GL10 gl){
        GLES20.glViewport(0,0,outW,outH);GLES20.glClearColor(0,0,0,1);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        if(!valid||texture==null||resizing)return;
        try{
            if(pending.getAndSet(false)){texture.updateTexImage();texture.getTransformMatrix(matrix);long ts=texture.getTimestamp();if(ts!=lastTimestamp){lastTimestamp=ts;count++;long now=SystemClock.elapsedRealtime();if(!first){first=true;listener.frame(0);}else if(now-since>=1000){listener.frame(Math.round(count*1000f/(now-since)));since=now;count=0;}}}
            if(!first)return;
            android.graphics.Rect r=fit(outW,outH,sourceWidth,sourceHeight,prefs.getBoolean("stretch",false));
            GLES20.glViewport(r.left,outH-r.bottom,r.width(),r.height());GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,tex);GLES20.glUniform1i(uniform("image"),0);
            GLES20.glUniformMatrix4fv(transform,1,false,matrix,0);GLES20.glUniform2f(step,1f/sourceWidth,1f/sourceHeight);
            GLES20.glUniform1i(mode,Math.max(0,Math.min(2,prefs.getInt("scaleMode",1))));
            GLES20.glUniform1f(quality,ImageQuality.amount(prefs));GLES20.glUniform1f(sat,ImageQuality.saturation(prefs));
            quad.position(0);GLES20.glEnableVertexAttribArray(position);GLES20.glVertexAttribPointer(position,2,GLES20.GL_FLOAT,false,16,quad);
            quad.position(2);GLES20.glEnableVertexAttribArray(uv);GLES20.glVertexAttribPointer(uv,2,GLES20.GL_FLOAT,false,16,quad);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);GLES20.glDisableVertexAttribArray(position);GLES20.glDisableVertexAttribArray(uv);
        }catch(RuntimeException e){valid=false;listener.error("GPU: "+e.getMessage());}
    }
    // GL-thread only. Keep the same SurfaceTexture and EGL context on normal rotation.
    void prepareResize(int w,int h){
        resizing=true;sourceWidth=w;sourceHeight=h;first=false;pending.set(false);
        lastTimestamp=Long.MIN_VALUE;count=0;since=SystemClock.elapsedRealtime();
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
    private static int link(String v,String f){int a=shader(GLES20.GL_VERTEX_SHADER,v),b=shader(GLES20.GL_FRAGMENT_SHADER,f),p=GLES20.glCreateProgram();GLES20.glAttachShader(p,a);GLES20.glAttachShader(p,b);GLES20.glLinkProgram(p);GLES20.glDeleteShader(a);GLES20.glDeleteShader(b);int[] ok=new int[1];GLES20.glGetProgramiv(p,GLES20.GL_LINK_STATUS,ok,0);if(ok[0]==0)throw new IllegalStateException(GLES20.glGetProgramInfoLog(p));return p;}
    void release(){valid=false;pending.set(false);if(surface!=null){surface.release();surface=null;}if(texture!=null){texture.setOnFrameAvailableListener(null);texture.release();texture=null;}program=0;tex=0;}
}
