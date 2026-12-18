package com.josywtf.aiscaler;

import android.opengl.GLES20;
import android.opengl.GLES11Ext;
import java.nio.*;

// Original mobile frame interpolation. All resources and commands are owned by
// the existing GL thread. No JNI, DLL, cross-API copy, readback or GPU-wide wait.
final class LiteInterpolator {
    private static final String V="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    private static final String COPY="#extension GL_OES_EGL_image_external : require\nprecision highp float;varying vec2 vUV;uniform samplerExternalOES image;uniform mat4 uMatrix;void main(){gl_FragColor=texture2D(image,(uMatrix*vec4(vUV,0.,1.)).xy);}";
    private static final String LUMA="precision mediump float;varying vec2 vUV;uniform sampler2D image;uniform vec2 uStep;"+
        "float y(vec2 p){return dot(texture2D(image,p).rgb,vec3(.2126,.7152,.0722));}"+
        "void main(){vec2 s=uStep;float l=.25*(y(vUV+vec2(-s.x,-s.y))+y(vUV+vec2(s.x,-s.y))+y(vUV+vec2(-s.x,s.y))+y(vUV+s));gl_FragColor=vec4(l,l,l,1.);}";
    // Midpoint-symmetric block matching on quarter-resolution luminance.
    // One vector per ~24x24 source pixels; static blocks skip the search.
    private static final String MOTION="precision highp float;varying vec2 vUV;uniform sampler2D a,b;uniform vec2 uStep;"+
        "float e(vec2 p,vec2 d){vec2 h=d*uStep*.5;return abs(texture2D(a,p-h).r-texture2D(b,p+h).r);}"+
        "float cost(vec2 d){vec2 s=uStep*2.;return .2*(e(vUV,d)+e(vUV+vec2(s.x,0.),d)+e(vUV-vec2(s.x,0.),d)+e(vUV+vec2(0.,s.y),d)+e(vUV-vec2(0.,s.y),d));}"+
        "float score(vec2 d){return cost(d)+.0012*(abs(d.x)+abs(d.y));}"+
        "void main(){vec2 best=vec2(0.);float zero=cost(best),v=zero;"+
        "if(zero>.018){for(int level=0;level<4;level++){float stepSize=level==0?8.:(level==1?4.:(level==2?2.:1.));vec2 center=best;"+
        "for(int y=-1;y<=1;y++){for(int x=-1;x<=1;x++){vec2 d=clamp(center+vec2(float(x),float(y))*stepSize,vec2(-15.),vec2(15.));float c=score(d);if(c<v){v=c;best=d;}}}}}"+
        "float err=cost(best);float good=1.-smoothstep(.045,.15,err);"+
        "if(length(best)>.5){good*=smoothstep(.002,.035,zero-err);}"+
        "gl_FragColor=vec4((best+128.)/255.,good,1.);}";
    // Reproject both frames only once per output pixel. The sharpening taps use
    // the nearest trustworthy source rather than repeating the expensive warp.
    private static final String OUTPUT="precision highp float;varying vec2 vUV;uniform sampler2D image,prevImage,uMotion;uniform mat4 uMatrix;uniform vec2 uStep,uFlowStep;uniform float uQuality,uSat,uPhase;"+
        "float lum(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}"+
        "vec3 ref(vec2 p){return uPhase<.5?texture2D(prevImage,p).rgb:texture2D(image,p).rgb;}"+
        "void main(){vec2 z=(uMatrix*vec4(vUV,0.,1.)).xy;vec2 rp=z;vec3 c;"+
        "if(uPhase>=.999){c=texture2D(image,z).rgb;}else{vec3 m=texture2D(uMotion,z).rgb;vec2 d=(m.rg*255.-128.)*uFlowStep;"+
        "vec2 za=z-d*uPhase,zb=z+d*(1.-uPhase);vec3 a=texture2D(prevImage,za).rgb,b=texture2D(image,zb).rgb;"+
        "float diff=max(max(abs(a.r-b.r),abs(a.g-b.g)),abs(a.b-b.b));float trust=m.b*(1.-smoothstep(.10,.30,diff));"+
        "rp=mix(z,uPhase<.5?za:zb,trust);c=mix(ref(z),mix(a,b,uPhase),trust);}"+
        "float q=clamp(uQuality,0.,1.),boost=0.;if(q>0.){float y=lum(ref(rp));"+
        "float yl=lum(ref(rp-vec2(uStep.x,0.))),yr=lum(ref(rp+vec2(uStep.x,0.))),yt=lum(ref(rp+vec2(0.,uStep.y))),yb=lum(ref(rp-vec2(0.,uStep.y)));"+
        "float gx=abs(yl-yr),gy=abs(yt-yb);float span=max(y,max(max(yl,yr),max(yt,yb)))-min(y,min(min(yl,yr),min(yt,yb)));"+
        "float wx=(gy+.025)/(gx+gy+.05);float local=mix((yt+yb)*.5,(yl+yr)*.5,wx);"+
        "float limit=min(.34,.020+span*(.40+.65*q));boost=clamp((y-local)*(4.2*q+1.6*q*q),-limit,limit);}"+
        "vec3 result=c+vec3(boost);result=mix(result,clamp((result-.5)*(1.+.10*q)+.5,0.,1.),q);float gray=lum(result);result=mix(vec3(gray),result,uSat);gl_FragColor=vec4(clamp(result,0.,1.),1.);}";
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final int[] textures=new int[5],fbos=new int[5];
    private Program copy,luma,motion,output;
    private final int w,h,lw,lh,mw,mh;
    private int current=1,frames;
    private boolean flowReady;
    private static final class Program {
        final int id,pos,uv;
        final java.util.HashMap<String,Integer> uniforms=new java.util.HashMap<>();
        Program(String f){id=GameRenderer.link(V,f);pos=GLES20.glGetAttribLocation(id,"aPos");uv=GLES20.glGetAttribLocation(id,"aUV");}
        int u(String key){Integer v=uniforms.get(key);if(v==null){v=GLES20.glGetUniformLocation(id,key);uniforms.put(key,v);}return v;}
        void delete(){GLES20.glDeleteProgram(id);}
    }
    LiteInterpolator(int width,int height){
        w=width;h=height;lw=Math.max(1,(w+3)/4);lh=Math.max(1,(h+3)/4);mw=Math.max(1,(w+23)/24);mh=Math.max(1,(h+23)/24);
        quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);
        try{
            copy=new Program(COPY);luma=new Program(LUMA);motion=new Program(MOTION);output=new Program(OUTPUT);
            GLES20.glGenTextures(5,textures,0);GLES20.glGenFramebuffers(5,fbos,0);
            for(int i=0;i<5;i++){
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,textures[i]);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
                GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,i<2?w:i<4?lw:mw,i<2?h:i<4?lh:mh,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbos[i]);
                GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,textures[i],0);
                if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("Lite FG framebuffer");
            }
        }catch(RuntimeException e){release();throw e;}finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    void reset(){frames=0;flowReady=false;}
    boolean ready(){return flowReady;}
    void capture(int external,float[] matrix,boolean generate){
        current=1-current;flowReady=false;
        try{
            target(current,w,h,copy);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,external);
            GLES20.glUniform1i(copy.u("image"),0);GLES20.glUniformMatrix4fv(copy.u("uMatrix"),1,false,matrix,0);draw(copy);
            target(2+current,lw,lh,luma);bind(luma,"image",0,textures[current]);GLES20.glUniform2f(luma.u("uStep"),1f/w,1f/h);draw(luma);
            if(frames>0&&generate){
                target(4,mw,mh,motion);bind(motion,"a",0,textures[2+1-current]);bind(motion,"b",1,textures[2+current]);GLES20.glUniform2f(motion.u("uStep"),1f/lw,1f/lh);draw(motion);flowReady=true;
            }
            frames=Math.min(2,frames+1);
            int err=GLES20.glGetError();if(err!=GLES20.GL_NO_ERROR)throw new IllegalStateException("Lite FG GL "+err);
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);}
    }
    void render(float phase,float[] crop,float q,float s){
        GLES20.glUseProgram(output.id);bind(output,"image",0,textures[current]);bind(output,"prevImage",1,textures[1-current]);bind(output,"uMotion",2,textures[4]);
        GLES20.glUniform1f(output.u("uPhase"),flowReady?phase:1f);GLES20.glUniform2f(output.u("uFlowStep"),1f/lw,1f/lh);
        GLES20.glUniformMatrix4fv(output.u("uMatrix"),1,false,crop,0);GLES20.glUniform2f(output.u("uStep"),1f/w,1f/h);GLES20.glUniform1f(output.u("uQuality"),q);GLES20.glUniform1f(output.u("uSat"),s);
        draw(output);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
    }
    private void target(int i,int w,int h,Program p){GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbos[i]);GLES20.glViewport(0,0,w,h);GLES20.glUseProgram(p.id);}
    private static void bind(Program p,String name,int unit,int texture){GLES20.glActiveTexture(GLES20.GL_TEXTURE0+unit);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture);GLES20.glUniform1i(p.u(name),unit);}
    private void draw(Program p){
        quad.position(0);GLES20.glEnableVertexAttribArray(p.pos);GLES20.glVertexAttribPointer(p.pos,2,GLES20.GL_FLOAT,false,16,quad);
        quad.position(2);GLES20.glEnableVertexAttribArray(p.uv);GLES20.glVertexAttribPointer(p.uv,2,GLES20.GL_FLOAT,false,16,quad);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);GLES20.glDisableVertexAttribArray(p.pos);GLES20.glDisableVertexAttribArray(p.uv);
    }
    void release(){
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
        for(Program p:new Program[]{copy,luma,motion,output})if(p!=null)p.delete();
        GLES20.glDeleteTextures(5,textures,0);GLES20.glDeleteFramebuffers(5,fbos,0);reset();
    }
}
