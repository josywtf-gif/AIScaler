// Android GLES/Vulkan interop for the MIT lsfg-vk core.
#include <jni.h>
#include <android/hardware_buffer.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>
#include <volk.h>
#include <lsfg_3_1.hpp>
#include <pe-parse/parse.h>
#include <extract/trans.hpp>
#include <cstdint>
#include <cstring>
#include <map>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
#include <sys/stat.h>
namespace {
using Bytes=std::vector<uint8_t>;
using Resources=std::map<uint32_t,Bytes>;
using Shaders=std::map<std::string,Bytes>;
std::mutex coreMutex;
bool coreActive=false;
// Resource identifiers from the MIT lsfg-vk extract.cpp mapping.
const std::map<std::string,uint32_t> ids={
{"mipmaps",255},{"generate",256},{"alpha[0]",267},{"alpha[1]",268},{"alpha[2]",269},{"alpha[3]",270},
{"beta[0]",275},{"beta[1]",276},{"beta[2]",277},{"beta[3]",278},{"beta[4]",279},
{"gamma[0]",257},{"gamma[1]",259},{"gamma[2]",260},{"gamma[3]",261},{"gamma[4]",262},
{"delta[0]",257},{"delta[1]",263},{"delta[2]",264},{"delta[3]",265},{"delta[4]",266},{"delta[5]",258},
{"delta[6]",271},{"delta[7]",272},{"delta[8]",273},{"delta[9]",274}};
int collect(void* user,const peparse::resource& r){
  if(r.type==peparse::RT_RCDATA&&r.name>=255&&r.name<=279&&r.buf&&r.buf->bufLen>=32&&r.buf->bufLen<=4*1024*1024&&std::memcmp(r.buf->buf,"DXBC",4)==0)
    static_cast<Resources*>(user)->try_emplace(r.name,r.buf->buf,r.buf->buf+r.buf->bufLen);
  return 0;
}
std::string str(JNIEnv* e,jstring s){
  if(!s)throw std::runtime_error("Missing DLL path");
  const char* p=e->GetStringUTFChars(s,nullptr);if(!p)throw std::runtime_error("Invalid DLL path");
  std::string r(p);e->ReleaseStringUTFChars(s,p);return r;
}
std::mutex shaderMutex;
Shaders cachedShaders;
struct stat cachedStat{};
Shaders readShaders(const std::string& path){
  std::lock_guard<std::mutex> guard(shaderMutex);
  struct stat st{};
  if(stat(path.c_str(),&st)!=0||st.st_size<=0||st.st_size>64LL*1024*1024)throw std::runtime_error("Missing or invalid Lossless.dll");
  if(!cachedShaders.empty()&&st.st_dev==cachedStat.st_dev&&st.st_ino==cachedStat.st_ino&&st.st_size==cachedStat.st_size&&st.st_mtim.tv_sec==cachedStat.st_mtim.tv_sec&&st.st_mtim.tv_nsec==cachedStat.st_mtim.tv_nsec)return cachedShaders;
  std::unique_ptr<peparse::parsed_pe,decltype(&peparse::DestructParsedPE)> pe(peparse::ParsePEFromFile(path.c_str()),peparse::DestructParsedPE);
  if(!pe)throw std::runtime_error("Invalid Lossless.dll");
  Resources raw;peparse::IterRsrc(pe.get(),collect,&raw);
  std::map<uint32_t,Bytes> converted;Shaders result;
  for(const auto& [name,id]:ids){
    auto it=raw.find(id);if(it==raw.end())throw std::runtime_error("Missing LSFG 3.1 shader "+std::to_string(id));
    if(!converted.count(id)){
      auto spv=Extract::translateShader(it->second);
      if(spv.size()<20||spv.size()%4||spv[0]!=3||spv[1]!=2||spv[2]!=35||spv[3]!=7)throw std::runtime_error("DXBC translation failed: "+std::to_string(id));
      converted.emplace(id,std::move(spv));
    }
    result.emplace(name,converted.at(id));
  }
  cachedShaders=result;cachedStat=st;
  return result;
}
void fail(JNIEnv* e,const char* m){jclass c=e->FindClass("java/lang/IllegalStateException");if(c)e->ThrowNew(c,m);}
template<class T>T proc(const char* n){auto p=reinterpret_cast<T>(eglGetProcAddress(n));if(!p)throw std::runtime_error(std::string("Missing EGL/GLES function: ")+n);return p;}
struct Shared {AHardwareBuffer* buffer=nullptr;EGLImageKHR image=EGL_NO_IMAGE_KHR;GLuint texture=0,fbo=0;};
struct Session {
  EGLDisplay display=EGL_NO_DISPLAY;
  PFNEGLDESTROYIMAGEKHRPROC destroyImage=nullptr;
  std::vector<Shared> images;
  Shaders shaders;
  int32_t context=-1;bool ownsCore=false;
  ~Session(){
    if(ownsCore){
      std::lock_guard<std::mutex> lock(coreMutex);
      try{LSFG_3_1::waitIdle();if(context>=0)LSFG_3_1::deleteContext(context);}catch(...){}
      try{LSFG_3_1::finalize();}catch(...){}
      coreActive=false;
    }
    for(auto& i:images)if(i.buffer)AHardwareBuffer_release(i.buffer);
  }
  void releaseGl(){
    glBindFramebuffer(GL_FRAMEBUFFER,0);
    for(auto& i:images){
      if(i.fbo)glDeleteFramebuffers(1,&i.fbo);
      if(i.texture)glDeleteTextures(1,&i.texture);
      if(i.image!=EGL_NO_IMAGE_KHR&&destroyImage)destroyImage(display,i.image);
      i.fbo=i.texture=0;i.image=EGL_NO_IMAGE_KHR;
    }
  }
  int width=0,height=0,extra=0;
  void allocate(int w,int h,int n){
    if(w<240||h<240||w>2560||h>2560||n<1||n>3)throw std::runtime_error("Invalid LSFG size/multiplier");
    width=w;height=h;extra=n;
    display=eglGetCurrentDisplay();
    if(display==EGL_NO_DISPLAY||eglGetCurrentContext()==EGL_NO_CONTEXT)throw std::runtime_error("No current EGL context");
    auto client=proc<PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC>("eglGetNativeClientBufferANDROID");
    auto create=proc<PFNEGLCREATEIMAGEKHRPROC>("eglCreateImageKHR");
    destroyImage=proc<PFNEGLDESTROYIMAGEKHRPROC>("eglDestroyImageKHR");
    auto bind=proc<PFNGLEGLIMAGETARGETTEXTURE2DOESPROC>("glEGLImageTargetTexture2DOES");
    images.resize(2+n);
    for(size_t k=0;k<images.size();++k){
      auto& i=images[k];AHardwareBuffer_Desc d{};d.width=w;d.height=h;d.layers=1;d.format=AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
      d.usage=AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE|AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT;
      if(AHardwareBuffer_allocate(&d,&i.buffer)!=0||!i.buffer)throw std::runtime_error("AHardwareBuffer allocation failed");
      const EGLint attr[]={EGL_IMAGE_PRESERVED_KHR,EGL_TRUE,EGL_NONE};
      i.image=create(display,EGL_NO_CONTEXT,EGL_NATIVE_BUFFER_ANDROID,client(i.buffer),attr);
      if(i.image==EGL_NO_IMAGE_KHR)throw std::runtime_error("AHB EGL image failed");
      glGenTextures(1,&i.texture);glBindTexture(GL_TEXTURE_2D,i.texture);bind(GL_TEXTURE_2D,i.image);
      glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
      glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
      if(k<2){
        glGenFramebuffers(1,&i.fbo);glBindFramebuffer(GL_FRAMEBUFFER,i.fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,i.texture,0);
        if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE)throw std::runtime_error("AHB framebuffer incomplete");
        glViewport(0,0,w,h);glClearColor(0,0,0,1);glClear(GL_COLOR_BUFFER_BIT);
      }
      if(glGetError()!=GL_NO_ERROR)throw std::runtime_error("AHB GLES import failed");
    }
    glBindFramebuffer(GL_FRAMEBUFFER,0);
  }
  void init(const std::string& path){
    shaders=readShaders(path);
    int w=width,h=height,n=extra;
    std::lock_guard<std::mutex> lock(coreMutex);
    if(coreActive)throw std::runtime_error("Another LSFG context is active");
    if(volkInitialize()!=VK_SUCCESS||!vkCreateInstance)throw std::runtime_error("Vulkan loader unavailable");
    coreActive=true;ownsCore=true;
    LSFG_3_1::initialize(0x1463ABAC,false,1.0f,n,[this](const std::string& name){
      auto it=shaders.find(name);if(it==shaders.end())throw std::runtime_error("Missing shader "+name);return it->second;
    });
    std::vector<AHardwareBuffer*> outputs;for(int i=0;i<n;++i)outputs.push_back(images[2+i].buffer);
    context=LSFG_3_1::createContextFromAHB(images[0].buffer,images[1].buffer,outputs,{uint32_t(w),uint32_t(h)},VK_FORMAT_R8G8B8A8_UNORM);
  }
  EGLSyncKHR fence(){
    auto createSync=proc<PFNEGLCREATESYNCKHRPROC>("eglCreateSyncKHR");
    const EGLint attr[]={EGL_NONE};
    EGLSyncKHR sync=createSync(display,EGL_SYNC_FENCE_KHR,attr);
    if(sync==EGL_NO_SYNC_KHR)throw std::runtime_error("EGL input fence failed");
    glFlush();return sync;
  }
  void generate(EGLSyncKHR sync){
    auto wait=proc<PFNEGLCLIENTWAITSYNCKHRPROC>("eglClientWaitSyncKHR");
    auto destroy=proc<PFNEGLDESTROYSYNCKHRPROC>("eglDestroySyncKHR");
    EGLint status=wait(display,sync,0,500000000ULL);
    destroy(display,sync);
    if(status!=EGL_CONDITION_SATISFIED_KHR)throw std::runtime_error("EGL input fence timed out");
    std::lock_guard<std::mutex> lock(coreMutex);
    LSFG_3_1::presentContext(context,-1,{});LSFG_3_1::waitIdle();
  }
};
Session* s(jlong p){if(!p)throw std::runtime_error("LSFG context closed");return reinterpret_cast<Session*>(p);}
}
extern "C" JNIEXPORT jstring JNICALL Java_com_josywtf_aiscaler_LsfgNative_validate(JNIEnv* e,jclass,jstring path){
  try{readShaders(str(e,path));return nullptr;}catch(const std::exception& x){return e->NewStringUTF(x.what());}catch(...){return e->NewStringUTF("LSFG validation failed");}
}
extern "C" JNIEXPORT jlong JNICALL Java_com_josywtf_aiscaler_LsfgNative_create(JNIEnv* e,jclass,jint w,jint h,jint n){
  auto p=std::make_unique<Session>();
  try{p->allocate(w,h,n);return reinterpret_cast<jlong>(p.release());}
  catch(const std::exception& x){p->releaseGl();fail(e,x.what());return 0;}catch(...){p->releaseGl();fail(e,"LSFG buffer allocation failed");return 0;}
}
extern "C" JNIEXPORT void JNICALL Java_com_josywtf_aiscaler_LsfgNative_init(JNIEnv* e,jclass,jlong p,jstring path){
  try{s(p)->init(str(e,path));}catch(const std::exception& x){fail(e,x.what());}catch(...){fail(e,"LSFG initialization failed");}
}
extern "C" JNIEXPORT jlong JNICALL Java_com_josywtf_aiscaler_LsfgNative_fence(JNIEnv* e,jclass,jlong p){
  try{return reinterpret_cast<jlong>(s(p)->fence());}catch(const std::exception& x){fail(e,x.what());return 0;}
}
extern "C" JNIEXPORT void JNICALL Java_com_josywtf_aiscaler_LsfgNative_releaseGl(JNIEnv*,jclass,jlong p){if(p)reinterpret_cast<Session*>(p)->releaseGl();}
extern "C" JNIEXPORT jint JNICALL Java_com_josywtf_aiscaler_LsfgNative_inputFbo(JNIEnv* e,jclass,jlong p,jint i){
  try{if(i<0||i>1)throw std::runtime_error("Bad input index");return s(p)->images.at(i).fbo;}catch(const std::exception& x){fail(e,x.what());return 0;}
}
extern "C" JNIEXPORT jint JNICALL Java_com_josywtf_aiscaler_LsfgNative_texture(JNIEnv* e,jclass,jlong p,jint i){
  try{return s(p)->images.at(i).texture;}catch(const std::exception& x){fail(e,x.what());return 0;}
}
extern "C" JNIEXPORT void JNICALL Java_com_josywtf_aiscaler_LsfgNative_generate(JNIEnv* e,jclass,jlong p,jlong fence){
  try{s(p)->generate(reinterpret_cast<EGLSyncKHR>(fence));}catch(const std::exception& x){fail(e,x.what());}catch(...){fail(e,"LSFG generation failed");}
}
extern "C" JNIEXPORT void JNICALL Java_com_josywtf_aiscaler_LsfgNative_destroy(JNIEnv*,jclass,jlong p){delete reinterpret_cast<Session*>(p);}
