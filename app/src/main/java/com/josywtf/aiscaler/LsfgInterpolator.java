package com.josywtf.aiscaler;
import android.opengl.GLES20;
import android.opengl.GLES11Ext;
import java.nio.*;
// Genuine LSFG 3.1 interpolation; GL thread only.
final class LsfgInterpolator {
    private static final String V="attribute vec2 aPos;attribute vec2 aUV;varying vec2 vUV;void main(){gl_Position=vec4(aPos,0.,1.);vUV=aUV;}";
    private static final String COPY="#extension GL_OES_EGL_image_external : require\nprecision highp float;varying vec2 vUV;uniform samplerExternalOES image;uniform mat4 uMatrix;void main(){gl_FragColor=texture2D(image,(uMatrix*vec4(vUV,0.,1.)).xy);}";
    private final FloatBuffer quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final float[] identity=new float[16];
    private long handle;private int copy,output,w,h,extra,current=-1,pairs;
    LsfgInterpolator(){quad.put(new float[]{-1,-1,0,0,1,-1,1,0,-1,1,0,1,1,1,1,1}).position(0);android.opengl.Matrix.setIdentityM(identity,0);}
    boolean ready(){return pairs>=2;}
    boolean hasFrame(){return current>=0;}
    int multiplier(){return extra+1;}
    void ensure(String path,int width,int height,int mult){
        if(handle!=0)return;
        w=width;h=height;extra=mult-1;
        try{
            copy=GameRenderer.link(V,COPY);
            output=GameRenderer.link(V,GameRenderer.FRAGMENT.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
            handle=LsfgNative.create(path,w,h,extra);
            if(handle==0)throw new IllegalStateException("LSFG context not created");
        }catch(RuntimeException|LinkageError e){release();throw new IllegalStateException("LSFG: "+e.getMessage(),e);}
    }
    private void copyTo(int i,int external,float[] matrix){
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,LsfgNative.inputFbo(handle,i));GLES20.glViewport(0,0,w,h);GLES20.glUseProgram(copy);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,external);
        GLES20.glUniform1i(loc(copy,"image"),0);GLES20.glUniformMatrix4fv(loc(copy,"uMatrix"),1,false,matrix,0);draw(copy);
    }
    void capture(int external,float[] matrix){
        try{
            current=pairs&1;
            if(pairs==0)copyTo(1,external,matrix);
            copyTo(current,external,matrix);GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
            LsfgNative.generate(handle);pairs++;
        }finally{GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);}
    }
    void render(int slot,int slots,float quality,float saturation){
        int index=slot>=slots||!ready()?current:2+Math.max(0,Math.min(extra-1,Math.round(slot*(extra+1f)/slots)-1));
        GLES20.glUseProgram(output);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,LsfgNative.texture(handle,index));
        GLES20.glUniform1i(loc(output,"image"),0);GLES20.glUniformMatrix4fv(loc(output,"uMatrix"),1,false,identity,0);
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
        if(handle!=0){LsfgNative.destroy(handle);handle=0;}
        if(copy!=0)GLES20.glDeleteProgram(copy);if(output!=0)GLES20.glDeleteProgram(output);
        copy=output=0;current=-1;pairs=0;
    }
}
