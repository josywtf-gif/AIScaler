#include <jni.h>
#include <android/hardware_buffer_jni.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <cstring>
static bool ext(const char* list,const char* name){
    if(!list)return false;size_t n=strlen(name);const char* p=list;
    while((p=strstr(p,name))){if((p==list||p[-1]==' ')&&(p[n]==' '||p[n]==0))return true;p+=n;}return false;
}
template<class T> static T proc(const char* name){return reinterpret_cast<T>(eglGetProcAddress(name));}
#define JNI(name) Java_com_josywtf_aiscaler_GpuNative_##name
// GPU import and the render pipeline use the same EGL context. Each acquire
// creates a fresh EGLImage; its producer Image remains retained through the copy fence.
static thread_local EGLDisplay display=EGL_NO_DISPLAY;
static thread_local EGLContext importContext=EGL_NO_CONTEXT;
static thread_local EGLImageKHR pendingImage=EGL_NO_IMAGE_KHR;
static thread_local EGLSyncKHR copyFence=EGL_NO_SYNC_KHR;
static thread_local PFNEGLCREATESYNCKHRPROC createSync;
static thread_local PFNEGLCLIENTWAITSYNCKHRPROC waitSync;
static thread_local PFNEGLDESTROYSYNCKHRPROC destroySync;
static thread_local GLuint src,externalSrc,externalProgram,fb[2];
static thread_local GLint externalImageUniform=-1,externalFlipUniform=-1;
static thread_local PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC client;
static thread_local PFNEGLCREATEIMAGEKHRPROC createImage;
static thread_local PFNEGLDESTROYIMAGEKHRPROC destroyImage;
static thread_local PFNGLEGLIMAGETARGETTEXTURE2DOESPROC bindImage;

static bool retireFrame(bool wait){
    if(pendingImage==EGL_NO_IMAGE_KHR)return true;
    if(copyFence!=EGL_NO_SYNC_KHR){
        // An EGL fence can be retired even if GLSurfaceView recreated its context.
        EGLint status=waitSync(display,copyFence,0,wait?EGL_FOREVER_KHR:0);
        if(status==EGL_TIMEOUT_EXPIRED_KHR)return false;
        if(status!=EGL_CONDITION_SATISFIED_KHR){
            if(eglGetCurrentContext()!=importContext)return false;
            glFinish(); // exceptional wait failure only
        }
        destroySync(display,copyFence);copyFence=EGL_NO_SYNC_KHR;
    }
    destroyImage(display,pendingImage);pendingImage=EGL_NO_IMAGE_KHR;
    return true;
}
extern "C" JNIEXPORT jboolean JNICALL JNI(retireImport)(JNIEnv*,jclass,jboolean wait){
    return retireFrame(wait)?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL JNI(releaseImports)(JNIEnv*,jclass){
    if(display==EGL_NO_DISPLAY)return;
    if(!retireFrame(true))return;
    if(eglGetCurrentDisplay()==display&&eglGetCurrentContext()==importContext){
        glDeleteFramebuffers(2,fb);glDeleteTextures(1,&src);glDeleteTextures(1,&externalSrc);if(externalProgram)glDeleteProgram(externalProgram);
    }
    src=externalSrc=externalProgram=fb[0]=fb[1]=0;display=EGL_NO_DISPLAY;importContext=EGL_NO_CONTEXT;
}
static jint sealCopy(jint result){
    copyFence=createSync(display,EGL_SYNC_FENCE_KHR,nullptr);
    if(copyFence==EGL_NO_SYNC_KHR){
        // Never hand the producer image back while a submitted copy may read it.
        glFinish();retireFrame(true);return 0;
    }
    glFlush();return result;
}
static GLuint importShader(GLenum type,const char* text){
    GLuint shader=glCreateShader(type);if(!shader)return 0;
    glShaderSource(shader,1,&text,nullptr);glCompileShader(shader);GLint ok=0;
    glGetShaderiv(shader,GL_COMPILE_STATUS,&ok);if(!ok){glDeleteShader(shader);return 0;}
    return shader;
}
static void initExternal(){
    if(!ext(reinterpret_cast<const char*>(glGetString(GL_EXTENSIONS)),"GL_OES_EGL_image_external_essl3"))return;
    const char* vertex="#version 300 es\n"
        "uniform bool flipY;out highp vec2 uv;void main(){"
        "vec2 p=vec2(float((gl_VertexID<<1)&2),float(gl_VertexID&2));"
        "uv=vec2(p.x,flipY?1.-p.y:p.y);gl_Position=vec4(p*2.-1.,0.,1.);}";
    const char* fragment="#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\n"
        "precision highp float;in highp vec2 uv;uniform highp samplerExternalOES image;out vec4 color;"
        "void main(){color=texture(image,uv);}";
    GLuint v=importShader(GL_VERTEX_SHADER,vertex),f=importShader(GL_FRAGMENT_SHADER,fragment);
    if(v&&f){externalProgram=glCreateProgram();if(externalProgram){glAttachShader(externalProgram,v);glAttachShader(externalProgram,f);glLinkProgram(externalProgram);GLint ok=0;glGetProgramiv(externalProgram,GL_LINK_STATUS,&ok);if(!ok){glDeleteProgram(externalProgram);externalProgram=0;}}}
    if(v)glDeleteShader(v);if(f)glDeleteShader(f);
    if(externalProgram){
        externalImageUniform=glGetUniformLocation(externalProgram,"image");externalFlipUniform=glGetUniformLocation(externalProgram,"flipY");
        glGenTextures(1,&externalSrc);glBindTexture(GL_TEXTURE_EXTERNAL_OES,externalSrc);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES,GL_TEXTURE_MIN_FILTER,GL_NEAREST);glTexParameteri(GL_TEXTURE_EXTERNAL_OES,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_EXTERNAL_OES,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(GL_TEXTURE_EXTERNAL_OES,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        glBindTexture(GL_TEXTURE_EXTERNAL_OES,0);
    }
    if(glGetError()!=GL_NO_ERROR){if(externalSrc)glDeleteTextures(1,&externalSrc);if(externalProgram)glDeleteProgram(externalProgram);externalSrc=externalProgram=0;while(glGetError()!=GL_NO_ERROR){}}
}
static bool initImports(){
    EGLDisplay d=eglGetCurrentDisplay();if(d==EGL_NO_DISPLAY)return false;
    const char* e=eglQueryString(d,EGL_EXTENSIONS);
    if(!ext(e,"EGL_ANDROID_get_native_client_buffer")||!ext(e,"EGL_ANDROID_image_native_buffer")||!ext(e,"EGL_KHR_fence_sync"))return false;
    client=proc<PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC>("eglGetNativeClientBufferANDROID");
    createImage=proc<PFNEGLCREATEIMAGEKHRPROC>("eglCreateImageKHR");
    destroyImage=proc<PFNEGLDESTROYIMAGEKHRPROC>("eglDestroyImageKHR");
    bindImage=proc<PFNGLEGLIMAGETARGETTEXTURE2DOESPROC>("glEGLImageTargetTexture2DOES");
    createSync=proc<PFNEGLCREATESYNCKHRPROC>("eglCreateSyncKHR");
    waitSync=proc<PFNEGLCLIENTWAITSYNCKHRPROC>("eglClientWaitSyncKHR");
    destroySync=proc<PFNEGLDESTROYSYNCKHRPROC>("eglDestroySyncKHR");
    if(!client||!createImage||!destroyImage||!bindImage||!createSync||!waitSync||!destroySync)return false;
    display=d;importContext=eglGetCurrentContext();
    glGenFramebuffers(2,fb);glGenTextures(1,&src);glBindTexture(GL_TEXTURE_2D,src);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
    glBindTexture(GL_TEXTURE_2D,0);
    bool ok=src&&fb[0]&&fb[1]&&glGetError()==GL_NO_ERROR;if(ok)initExternal();return ok;
}
extern "C" JNIEXPORT jint JNICALL JNI(copyBuffer)(JNIEnv* env,jclass,jobject object,jlong /*id*/,jint target,jint w,jint h,jboolean flip){
    if(!object||target<=0||w<=0||h<=0||pendingImage!=EGL_NO_IMAGE_KHR)return JNI_FALSE;
    if(display!=EGL_NO_DISPLAY&&eglGetCurrentContext()!=importContext)JNI(releaseImports)(env,nullptr);
    if(display==EGL_NO_DISPLAY&&!initImports())return JNI_FALSE;
    AHardwareBuffer* buffer=AHardwareBuffer_fromHardwareBuffer(env,object);if(!buffer)return JNI_FALSE;
    AHardwareBuffer_Desc desc{};AHardwareBuffer_describe(buffer,&desc);
    if(desc.width!=(uint32_t)w||desc.height!=(uint32_t)h||desc.layers!=1||desc.format!=AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM)return JNI_FALSE;
    if(!(desc.usage&AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE))return JNI_FALSE;
    EGLClientBuffer cb=client(buffer);if(!cb)return JNI_FALSE;
    const EGLint attrs[]={EGL_IMAGE_PRESERVED_KHR,EGL_TRUE,EGL_NONE};
    EGLImageKHR image=createImage(display,EGL_NO_CONTEXT,EGL_NATIVE_BUFFER_ANDROID,cb,attrs);
    if(!image)return JNI_FALSE;
    pendingImage=image;
    // Prefer hardware sampling of the producer EGLImage. The GPU-only blit
    // remains a compatibility route; neither maps the buffer on CPU.
    if(externalSrc&&externalProgram){
        glActiveTexture(GL_TEXTURE0);glBindTexture(GL_TEXTURE_EXTERNAL_OES,externalSrc);bindImage(GL_TEXTURE_EXTERNAL_OES,image);
        bool externalOk=glGetError()==GL_NO_ERROR;
        if(externalOk){
            glBindFramebuffer(GL_FRAMEBUFFER,fb[1]);glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,(GLuint)target,0);
            externalOk=glCheckFramebufferStatus(GL_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE;
            if(externalOk){
                glViewport(0,0,w,h);glDisable(GL_BLEND);glDisable(GL_DITHER);glDisable(GL_SCISSOR_TEST);glDisable(GL_DEPTH_TEST);glDisable(GL_STENCIL_TEST);glDisable(GL_CULL_FACE);glColorMask(GL_TRUE,GL_TRUE,GL_TRUE,GL_TRUE);
                glUseProgram(externalProgram);glUniform1i(externalImageUniform,0);glUniform1i(externalFlipUniform,flip?1:0);
                glDrawArrays(GL_TRIANGLES,0,3);externalOk=glGetError()==GL_NO_ERROR;glUseProgram(0);
            }
        }
        glBindFramebuffer(GL_FRAMEBUFFER,0);glBindTexture(GL_TEXTURE_EXTERNAL_OES,0);
        if(externalOk)return sealCopy(2);
        glFinish();glDeleteTextures(1,&externalSrc);glDeleteProgram(externalProgram);externalSrc=externalProgram=0;while(glGetError()!=GL_NO_ERROR){}
    }
    // Rebind after every acquire fence. The blit keeps playout independent
    // of the producer queue; Image.close still waits for the upload fence.
    glBindTexture(GL_TEXTURE_2D,src);bindImage(GL_TEXTURE_2D,image);
    bool ok=glGetError()==GL_NO_ERROR;
    if(ok){
        glBindFramebuffer(GL_READ_FRAMEBUFFER,fb[0]);glFramebufferTexture2D(GL_READ_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,src,0);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,fb[1]);glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,(GLuint)target,0);
        ok=glCheckFramebufferStatus(GL_READ_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE&&glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE;
        if(ok){glBlitFramebuffer(0,0,w,h,0,flip?h:0,w,flip?0:h,GL_COLOR_BUFFER_BIT,GL_NEAREST);ok=glGetError()==GL_NO_ERROR;}
    }
    glBindFramebuffer(GL_FRAMEBUFFER,0);glBindTexture(GL_TEXTURE_2D,0);
    if(!ok){glFinish();retireFrame(true);while(glGetError()!=GL_NO_ERROR){}return 0;}
    return sealCopy(1);
}

extern "C" JNIEXPORT jboolean JNICALL JNI(uploadRgba)(JNIEnv* env,jclass,jobject pixels,
        jint offset,jint stride,jint texture,jint unpackBuffer,jint width,jint height){
    auto* source=static_cast<const unsigned char*>(env->GetDirectBufferAddress(pixels));
    if(!source)return JNI_FALSE;
    const size_t row=static_cast<size_t>(width)*4;
    const size_t size=row*height;

    // The slot owns this storage through the upload fence. Copy only visible
    // pixels while the ImageReader plane is still acquired.
    glBindBuffer(GL_PIXEL_UNPACK_BUFFER,static_cast<GLuint>(unpackBuffer));
    auto* destination=static_cast<unsigned char*>(
        glMapBufferRange(GL_PIXEL_UNPACK_BUFFER,0,size,GL_MAP_WRITE_BIT));
    bool ok=destination!=nullptr;
    if(ok){
        source+=offset;
        if(static_cast<size_t>(stride)==row)std::memcpy(destination,source,size);
        else{
            for(int y=0;y<height;y++)
                std::memcpy(destination+row*y,source+static_cast<size_t>(stride)*y,row);
        }
        ok=glUnmapBuffer(GL_PIXEL_UNPACK_BUFFER)==GL_TRUE;
    }
    if(ok){
        // A tight RGBA8 row is already aligned to four bytes. The upload
        // context has no row-length override and GL reads from PBO offset 0.
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D,static_cast<GLuint>(texture));
        glPixelStorei(GL_UNPACK_ALIGNMENT,4);
        glPixelStorei(GL_UNPACK_ROW_LENGTH,0);
        glPixelStorei(GL_UNPACK_SKIP_ROWS,0);
        glPixelStorei(GL_UNPACK_SKIP_PIXELS,0);
        glTexSubImage2D(GL_TEXTURE_2D,0,0,0,width,height,GL_RGBA,GL_UNSIGNED_BYTE,nullptr);
    }
    glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
    return glGetError()==GL_NO_ERROR&&ok?JNI_TRUE:JNI_FALSE;
}
static constexpr GLenum TIME_ELAPSED=0x88BF,DISJOINT=0x8FBB,RESULT=0x8866,AVAILABLE=0x8867;
using GenQueries=void(*)(GLsizei,GLuint*);
using DeleteQueries=void(*)(GLsizei,const GLuint*);
using BeginQuery=void(*)(GLenum,GLuint);
using EndQuery=void(*)(GLenum);
using QueryUiv=void(*)(GLuint,GLenum,GLuint*);
using QueryUi64=void(*)(GLuint,GLenum,GLuint64*);
extern "C" JNIEXPORT jboolean JNICALL JNI(timerSupported)(JNIEnv*,jclass){
    return ext(reinterpret_cast<const char*>(glGetString(GL_EXTENSIONS)),"GL_EXT_disjoint_timer_query")&&proc<GenQueries>("glGenQueriesEXT")&&proc<DeleteQueries>("glDeleteQueriesEXT")&&proc<BeginQuery>("glBeginQueryEXT")&&proc<EndQuery>("glEndQueryEXT")&&proc<QueryUiv>("glGetQueryObjectuivEXT")&&proc<QueryUi64>("glGetQueryObjectui64vEXT");
}
extern "C" JNIEXPORT jint JNICALL JNI(beginTimer)(JNIEnv*,jclass){
    auto gen=proc<GenQueries>("glGenQueriesEXT");auto begin=proc<BeginQuery>("glBeginQueryEXT");if(!gen||!begin)return 0;GLuint id=0;gen(1,&id);if(id)begin(TIME_ELAPSED,id);return (jint)id;
}
extern "C" JNIEXPORT void JNICALL JNI(endTimer)(JNIEnv*,jclass){auto f=proc<EndQuery>("glEndQueryEXT");if(f)f(TIME_ELAPSED);}
extern "C" JNIEXPORT void JNICALL JNI(deleteTimer)(JNIEnv*,jclass,jint id){auto f=proc<DeleteQueries>("glDeleteQueriesEXT");GLuint q=id;if(f&&q)f(1,&q);}
extern "C" JNIEXPORT jlong JNICALL JNI(pollTimer)(JNIEnv*,jclass,jint id){
    auto get=proc<QueryUiv>("glGetQueryObjectuivEXT");auto result=proc<QueryUi64>("glGetQueryObjectui64vEXT");auto del=proc<DeleteQueries>("glDeleteQueriesEXT");if(!get||!result||!del)return -2;
    GLuint q=id;GLint disjoint=0;glGetIntegerv(DISJOINT,&disjoint);if(disjoint){del(1,&q);return -2;}
    GLuint ready=0;get(q,AVAILABLE,&ready);if(!ready)return -1;
    GLuint64 ns=0;result(q,RESULT,&ns);del(1,&q);return (jlong)ns;
}
extern "C" JNIEXPORT jboolean JNICALL JNI(presentSupported)(JNIEnv*,jclass){
    EGLDisplay d=eglGetCurrentDisplay();EGLSurface s=eglGetCurrentSurface(EGL_DRAW);if(d==EGL_NO_DISPLAY||s==EGL_NO_SURFACE||!ext(eglQueryString(d,EGL_EXTENSIONS),"EGL_ANDROID_get_frame_timestamps"))return JNI_FALSE;
    auto supported=proc<PFNEGLGETFRAMETIMESTAMPSUPPORTEDANDROIDPROC>("eglGetFrameTimestampSupportedANDROID");
    if(!supported||!proc<PFNEGLGETNEXTFRAMEIDANDROIDPROC>("eglGetNextFrameIdANDROID")||
       !proc<PFNEGLGETFRAMETIMESTAMPSANDROIDPROC>("eglGetFrameTimestampsANDROID")||
       !eglSurfaceAttrib(d,s,EGL_TIMESTAMPS_ANDROID,EGL_TRUE))return JNI_FALSE;
    if(supported(d,s,EGL_DISPLAY_PRESENT_TIME_ANDROID))return JNI_TRUE;
    eglSurfaceAttrib(d,s,EGL_TIMESTAMPS_ANDROID,EGL_FALSE);
    return JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL JNI(stopPresent)(JNIEnv*,jclass){
    EGLDisplay d=eglGetCurrentDisplay();EGLSurface s=eglGetCurrentSurface(EGL_DRAW);
    if(d!=EGL_NO_DISPLAY&&s!=EGL_NO_SURFACE)eglSurfaceAttrib(d,s,EGL_TIMESTAMPS_ANDROID,EGL_FALSE);
}
extern "C" JNIEXPORT jlong JNICALL JNI(nextFrameId)(JNIEnv*,jclass){
    auto next=proc<PFNEGLGETNEXTFRAMEIDANDROIDPROC>("eglGetNextFrameIdANDROID");EGLuint64KHR id=0;return next&&next(eglGetCurrentDisplay(),eglGetCurrentSurface(EGL_DRAW),&id)?(jlong)id:-1;
}
extern "C" JNIEXPORT jlong JNICALL JNI(pollPresent)(JNIEnv*,jclass,jlong id){
    auto get=proc<PFNEGLGETFRAMETIMESTAMPSANDROIDPROC>("eglGetFrameTimestampsANDROID");if(!get)return -2;
    EGLint name=EGL_DISPLAY_PRESENT_TIME_ANDROID;EGLnsecsANDROID value=0;
    if(!get(eglGetCurrentDisplay(),eglGetCurrentSurface(EGL_DRAW),(EGLuint64KHR)id,1,&name,&value))return -2;
    if(value==EGL_TIMESTAMP_PENDING_ANDROID)return -1;return value>0?(jlong)value:-2;
}
