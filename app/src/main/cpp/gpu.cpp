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
extern "C" JNIEXPORT jboolean JNICALL JNI(copyBuffer)(JNIEnv* env,jclass,jobject object,jint target,jint w,jint h){
    if(!object||target<=0||w<=0||h<=0)return JNI_FALSE;
    EGLDisplay d=eglGetCurrentDisplay();if(d==EGL_NO_DISPLAY)return JNI_FALSE;
    const char* e=eglQueryString(d,EGL_EXTENSIONS);
    if(!ext(e,"EGL_ANDROID_get_native_client_buffer")||!ext(e,"EGL_ANDROID_image_native_buffer"))return JNI_FALSE;
    auto client=proc<PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC>("eglGetNativeClientBufferANDROID");
    auto create=proc<PFNEGLCREATEIMAGEKHRPROC>("eglCreateImageKHR");
    auto destroy=proc<PFNEGLDESTROYIMAGEKHRPROC>("eglDestroyImageKHR");
    auto bind=proc<PFNGLEGLIMAGETARGETTEXTURE2DOESPROC>("glEGLImageTargetTexture2DOES");
    if(!client||!create||!destroy||!bind)return JNI_FALSE;
    AHardwareBuffer* buffer=AHardwareBuffer_fromHardwareBuffer(env,object);if(!buffer)return JNI_FALSE;
    AHardwareBuffer_Desc desc{};AHardwareBuffer_describe(buffer,&desc);
    if(desc.width!=(uint32_t)w||desc.height!=(uint32_t)h||desc.layers!=1||desc.format!=AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM)return JNI_FALSE;
    if(!(desc.usage&AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE))return JNI_FALSE;
    EGLClientBuffer cb=client(buffer);if(!cb)return JNI_FALSE;
    EGLint attrs[]={EGL_IMAGE_PRESERVED_KHR,EGL_TRUE,EGL_NONE};
    EGLImageKHR image=create(d,EGL_NO_CONTEXT,EGL_NATIVE_BUFFER_ANDROID,cb,attrs);
    if(image==EGL_NO_IMAGE_KHR)return JNI_FALSE;
    GLint read=0,draw=0,texture=0;glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING,&read);glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING,&draw);glGetIntegerv(GL_TEXTURE_BINDING_2D,&texture);
    GLuint src=0,fb[2]={};glGenTextures(1,&src);glBindTexture(GL_TEXTURE_2D,src);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
    bind(GL_TEXTURE_2D,image);
    bool ok=glGetError()==GL_NO_ERROR;
    if(ok){
        glGenFramebuffers(2,fb);
        glBindFramebuffer(GL_READ_FRAMEBUFFER,fb[0]);glFramebufferTexture2D(GL_READ_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,src,0);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,fb[1]);glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,(GLuint)target,0);
        ok=glCheckFramebufferStatus(GL_READ_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE&&glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER)==GL_FRAMEBUFFER_COMPLETE;
        if(ok){glDisable(GL_SCISSOR_TEST);glBlitFramebuffer(0,0,w,h,0,0,w,h,GL_COLOR_BUFFER_BIT,GL_NEAREST);ok=glGetError()==GL_NO_ERROR;}
    }
    glBindFramebuffer(GL_READ_FRAMEBUFFER,read);glBindFramebuffer(GL_DRAW_FRAMEBUFFER,draw);glBindTexture(GL_TEXTURE_2D,texture);
    if(fb[0]||fb[1])glDeleteFramebuffers(2,fb);if(src)glDeleteTextures(1,&src);destroy(d,image);
    if(!ok){glFinish();while(glGetError()!=GL_NO_ERROR){}}
    return ok?JNI_TRUE:JNI_FALSE;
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
    return supported&&proc<PFNEGLGETNEXTFRAMEIDANDROIDPROC>("eglGetNextFrameIdANDROID")&&proc<PFNEGLGETFRAMETIMESTAMPSANDROIDPROC>("eglGetFrameTimestampsANDROID")&&eglSurfaceAttrib(d,s,EGL_TIMESTAMPS_ANDROID,EGL_TRUE)&&supported(d,s,EGL_DISPLAY_PRESENT_TIME_ANDROID);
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
