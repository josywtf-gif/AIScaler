package com.josywtf.aiscaler;

import android.hardware.HardwareBuffer;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLES30;
import java.util.Locale;

/** One-shot renderer-side compatibility test. Does not acquire or display frames. */
final class GpuBufferProbe {
    private GpuBufferProbe(){}
    static String run(HardwareBuffer buffer){
        if(!GpuNative.AVAILABLE)return "GPU: native import unavailable";
        if(buffer==null||buffer.isClosed()||buffer.getFormat()!=HardwareBuffer.RGBA_8888||
                buffer.getLayers()!=1||(buffer.getUsage()&HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE)==0||
                (buffer.getUsage()&HardwareBuffer.USAGE_PROTECTED_CONTENT)!=0)return "GPU: unsupported buffer";
        if(!EGL14.eglGetCurrentContext().equals(EGL14.EGL_NO_CONTEXT))return "GPU: dedicated worker required";
        int w=buffer.getWidth(),h=buffer.getHeight();
        if(w<256||h<256||w>2560||h>2560)return "GPU: LSFG geometry unsupported";
        EGLDisplay display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        EGLContext context=EGL14.EGL_NO_CONTEXT;
        EGLSurface surface=EGL14.EGL_NO_SURFACE;
        boolean initialized=false,current=false;
        int[] texture={0},fbo={0};
        long handle=0;
        String result;
        String cleanupError=null;
        try{
            require(!display.equals(EGL14.EGL_NO_DISPLAY),"display");
            int[] version=new int[2];
            require(EGL14.eglInitialize(display,version,0,version,1),"initialize");
            initialized=true;
            EGLConfig[] configs=new EGLConfig[1];int[] count=new int[1];
            int[] attributes={EGL14.EGL_SURFACE_TYPE,EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RENDERABLE_TYPE,0x40,EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,
                EGL14.EGL_BLUE_SIZE,8,EGL14.EGL_ALPHA_SIZE,8,EGL14.EGL_NONE};
            require(EGL14.eglChooseConfig(display,attributes,0,configs,0,1,count,0)&&count[0]>0,"config");
            context=EGL14.eglCreateContext(display,configs[0],EGL14.EGL_NO_CONTEXT,
                new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,3,EGL14.EGL_NONE},0);
            require(!context.equals(EGL14.EGL_NO_CONTEXT),"context");
            surface=EGL14.eglCreatePbufferSurface(display,configs[0],
                new int[]{EGL14.EGL_WIDTH,1,EGL14.EGL_HEIGHT,1,EGL14.EGL_NONE},0);
            require(!surface.equals(EGL14.EGL_NO_SURFACE),"pbuffer");
            require(EGL14.eglMakeCurrent(display,surface,surface,context),"make current");
            current=true;

            GLES20.glGenTextures(1,texture,0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture[0]);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES30.GL_RGBA8,w,h,0,
                GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
            checkGl("texture");
            long started=System.nanoTime();
            int imported=GpuNative.copyBuffer(buffer,buffer.getId(),texture[0],w,h,true);
            require(imported!=0,"AHB import");
            require(GpuNative.retireImport(true),"AHB copy fence");
            long importTime=System.nanoTime()-started;

            // Allocate the same native input AHBs as the renderer, without initializing
            // the Vulkan model or submitting any generation work.
            handle=LsfgNative.create(w,h);
            require(handle!=0,"LSFG allocation");
            int input=LsfgNative.inputFbo(handle,0);
            require(input!=0,"LSFG input");
            GLES20.glGenFramebuffers(1,fbo,0);
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER,fbo[0]);
            GLES30.glFramebufferTexture2D(GLES30.GL_READ_FRAMEBUFFER,GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_2D,texture[0],0);
            require(GLES30.glCheckFramebufferStatus(GLES30.GL_READ_FRAMEBUFFER)==GLES20.GL_FRAMEBUFFER_COMPLETE,"source FBO");
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER,input);
            require(GLES30.glCheckFramebufferStatus(GLES30.GL_DRAW_FRAMEBUFFER)==GLES20.GL_FRAMEBUFFER_COMPLETE,"input FBO");
            GLES20.glDisable(GLES20.GL_SCISSOR_TEST);GLES20.glDisable(GLES20.GL_DITHER);
            started=System.nanoTime();
            GLES30.glBlitFramebuffer(0,0,w,h,0,0,w,h,GLES20.GL_COLOR_BUFFER_BIT,GLES20.GL_NEAREST);
            checkGl("LSFG input blit");
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER,0);
            // This is a finite diagnostic on a worker, not a per-frame stall.
            require(LsfgNative.awaitProbe(handle,LsfgNative.fence(handle)),"LSFG input fence");
            long inputTime=System.nanoTime()-started;
            result=String.format(Locale.US,"GPU: %s OK (%.2f ms)\nLSFG input AHB: OK (%.2f ms)",
                imported==2?"EGLImage external":"EGLImage blit",importTime/1e6,inputTime/1e6);
        }catch(RuntimeException|LinkageError failure){
            result="GPU/LSFG input: "+failure.getClass().getSimpleName()+": "+failure.getMessage();
        }finally{
            if(current){
                try{
                    GLES20.glFinish();
                    GpuNative.releaseImports();
                }catch(RuntimeException|LinkageError e){cleanupError="GPU cleanup: "+e;}
                try{
                    if(handle!=0){
                        long fence=LsfgNative.fence(handle);
                        LsfgNative.releaseGl(handle,true);
                        if(!LsfgNative.retire(handle,fence))cleanupError="LSFG retirement unconfirmed";
                    }
                }catch(RuntimeException|LinkageError e){cleanupError="LSFG cleanup: "+e;}
                GLES20.glDeleteFramebuffers(1,fbo,0);
                GLES20.glDeleteTextures(1,texture,0);
                EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT);
            }
            if(!surface.equals(EGL14.EGL_NO_SURFACE))EGL14.eglDestroySurface(display,surface);
            if(!context.equals(EGL14.EGL_NO_CONTEXT))EGL14.eglDestroyContext(display,context);
            if(initialized)EGL14.eglTerminate(display);
            EGL14.eglReleaseThread();
        }
        return cleanupError==null?result:result+"\n"+cleanupError;
    }
    private static void require(boolean valid,String stage){
        if(!valid)throw new IllegalStateException(stage);
    }
    private static void checkGl(String stage){
        int error=GLES20.glGetError();
        if(error!=GLES20.GL_NO_ERROR)throw new IllegalStateException(stage+" GL "+error);
    }
}
