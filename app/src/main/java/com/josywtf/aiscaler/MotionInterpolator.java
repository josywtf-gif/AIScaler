package com.josywtf.aiscaler;
import android.opengl.GLES20;
import android.opengl.GLES11Ext;
import java.nio.*;

// Two source textures and a reduced-resolution midpoint motion field; GL thread only.
final class MotionInterpolator {
    private static final String VERTEX="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    private static final String COPY="#extension GL_OES_EGL_image_external : require\n"+
        "precision highp float;varying vec2 vUV;uniform samplerExternalOES image;uniform mat4 uMatrix;void main(){gl_FragColor=texture2D(image,(uMatrix*vec4(vUV,0.,1.)).xy);}";
    private static final String FLOW="precision highp float;varying vec2 vUV;uniform sampler2D older,newer;uniform vec2 pixel;"+
        "float lum(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}"+
        "float diff(vec2 p,vec2 d){return abs(lum(texture2D(older,p-d).rgb)-lum(texture2D(newer,p+d).rgb));}"+
        "float cost(vec2 p,vec2 d){vec2 s=4.*pixel;return (diff(p,d)*2.+diff(p+vec2(s.x,0.),d)+diff(p-vec2(s.x,0.),d)+diff(p+vec2(0.,s.y),d)+diff(p-vec2(0.,s.y),d))/6.;}"+
        "void main(){vec2 best=vec2(0.);float score=cost(vUV,best);"+
        "for(int j=-1;j<=1;j++){for(int i=-1;i<=1;i++){vec2 d=vec2(float(i),float(j))*12.*pixel;float s=cost(vUV,d)+.003*length(d/pixel)/6.;if(s<score){score=s;best=d;}}}"+
        "vec2 center=best;for(int j=-1;j<=1;j++){for(int i=-1;i<=1;i++){vec2 d=center+vec2(float(i),float(j))*4.*pixel;float s=cost(vUV,d)+.003*length(d/pixel)/6.;if(s<score){score=s;best=d;}}}"+
        "center=best;for(int j=-1;j<=1;j++){for(int i=-1;i<=1;i++){vec2 d=center+vec2(float(i),float(j))*pixel;float s=cost(vUV,d)+.003*length(d/pixel)/6.;if(s<score){score=s;best=d;}}}"+
        "float confidence=1.-smoothstep(.035,.16,score);gl_FragColor=vec4(best/pixel/34.+.5,confidence,1.);}";
    private static final String OUTPUT="precision highp float;varying vec2 vUV;uniform sampler2D older,newer,flow;uniform vec2 pixel;uniform float alpha,quality,sat;"+
        "vec3 sampleFrame(vec2 p){p=clamp(p,pixel*.5,vec2(1.)-pixel*.5);if(alpha<=0.)return texture2D(older,p).rgb;if(alpha>=1.)return texture2D(newer,p).rgb;vec3 m=texture2D(flow,p).rgb;vec2 d=(m.rg-.5)*34.*pixel;"+
        "vec3 a=texture2D(older,p-2.*alpha*d).rgb;vec3 b=texture2D(newer,p+2.*(1.-alpha)*d).rgb;float good=m.b*(1.-smoothstep(.12,.38,length(a-b)));"+
        "vec3 nearest=alpha<.5?texture2D(older,p).rgb:texture2D(newer,p).rgb;return mix(nearest,mix(a,b,alpha),good);}"+
        "float lum(vec3 c){return dot(c,vec3(.2126,.7152,.0722));}"+
        "void main(){vec3 c=sampleFrame(vUV);float y=lum(c);float q=quality;float boost=0.;if(q>0.){"+
        "float yl=lum(sampleFrame(vUV-vec2(pixel.x,0.))),yr=lum(sampleFrame(vUV+vec2(pixel.x,0.))),yt=lum(sampleFrame(vUV+vec2(0.,pixel.y))),yb=lum(sampleFrame(vUV-vec2(0.,pixel.y)));"+
        "float gx=abs(yl-yr),gy=abs(yt-yb);float span=max(y,max(max(yl,yr),max(yt,yb)))-min(y,min(min(yl,yr),min(yt,yb)));float wx=(gy+.025)/(gx+gy+.05);float local=mix((yt+yb)*.5,(yl+yr)*.5,wx);float limit=min(.20,.012+span*(.25+.40*q));boost=clamp((y-local)*2.30*q,-limit,limit);}"+
        "vec3 c2=c+vec3(boost);gl_FragColor=vec4(clamp(mix(vec3(lum(c2)),c2,sat),0.,1.),1.);}";
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final int[] textures=new int[3],fbo=new int[1];
    private int copy,flow,output,w,h,mw,mh,current=-1,previous=-1;
    MotionInterpolator(){quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);}
    void ensure(int width,int height){
        if(w==width&&h==height&&output!=0)return;
        release();
        try{
            w=width;h=height;mw=Math.max(1,(w+15)/16);mh=Math.max(1,(h+15)/16);
            copy=GameRenderer.link(VERTEX,COPY);flow=GameRenderer.link(VERTEX,FLOW);output=GameRenderer.link(VERTEX,OUTPUT);
            GLES20.glGenTextures(3,textures,0);GLES20.glGenFramebuffers(1,fbo,0);
            for(int i=0;i<3;i++){GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,textures[i]);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,i==2?mw:w,i==2?mh:h,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);target(i);}
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
        }catch(RuntimeException e){release();throw e;}
    }
    private void target(int index){GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,fbo[0]);GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,GLES20.GL_TEXTURE_2D,textures[index],0);if(GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)!=GLES20.GL_FRAMEBUFFER_COMPLETE)throw new IllegalStateException("Frame generation FBO incomplete");}
    boolean ready(){return previous>=0&&current>=0;}
    boolean hasFrame(){return current>=0;}
    void resetPair(){current=-1;previous=-1;}
    void capture(int external,float[] matrix,boolean estimate){
        previous=current;current=current==0?1:0;target(current);GLES20.glViewport(0,0,w,h);GLES20.glUseProgram(copy);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,external);GLES20.glUniform1i(loc(copy,"image"),0);GLES20.glUniformMatrix4fv(loc(copy,"uMatrix"),1,false,matrix,0);draw(copy);
        if(estimate&&ready()){target(2);GLES20.glViewport(0,0,mw,mh);GLES20.glUseProgram(flow);bind(flow,"older",0,textures[previous]);bind(flow,"newer",1,textures[current]);GLES20.glUniform2f(loc(flow,"pixel"),1f/w,1f/h);draw(flow);}
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
        int error=GLES20.glGetError();if(error!=GLES20.GL_NO_ERROR)throw new IllegalStateException("Frame generation GL error "+error);
    }
    void render(float alpha,float quality,float saturation){
        GLES20.glUseProgram(output);bind(output,"older",0,textures[previous<0?current:previous]);bind(output,"newer",1,textures[current]);bind(output,"flow",2,textures[2]);GLES20.glUniform2f(loc(output,"pixel"),1f/w,1f/h);GLES20.glUniform1f(loc(output,"alpha"),alpha);GLES20.glUniform1f(loc(output,"quality"),quality);GLES20.glUniform1f(loc(output,"sat"),saturation);draw(output);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
    }
    private static int loc(int program,String key){return GLES20.glGetUniformLocation(program,key);}
    private static void bind(int program,String name,int unit,int texture){GLES20.glActiveTexture(GLES20.GL_TEXTURE0+unit);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture);GLES20.glUniform1i(loc(program,name),unit);}
    private void draw(int program){int pos=GLES20.glGetAttribLocation(program,"aPos"),uv=GLES20.glGetAttribLocation(program,"aUV");quad.position(0);GLES20.glEnableVertexAttribArray(pos);GLES20.glVertexAttribPointer(pos,2,GLES20.GL_FLOAT,false,16,quad);quad.position(2);GLES20.glEnableVertexAttribArray(uv);GLES20.glVertexAttribPointer(uv,2,GLES20.GL_FLOAT,false,16,quad);GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);GLES20.glDisableVertexAttribArray(pos);GLES20.glDisableVertexAttribArray(uv);}
    void release(){GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);if(copy!=0)GLES20.glDeleteProgram(copy);if(flow!=0)GLES20.glDeleteProgram(flow);if(output!=0)GLES20.glDeleteProgram(output);GLES20.glDeleteTextures(3,textures,0);GLES20.glDeleteFramebuffers(1,fbo,0);java.util.Arrays.fill(textures,0);fbo[0]=0;copy=flow=output=0;w=h=0;resetPair();}
}
