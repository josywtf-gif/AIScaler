// LSFG 3.1 import/prewarm only. DLL resources are parsed, never loaded as executable code.
// Resource IDs and pipeline layouts from pinned MIT lsfg-vk; see bundled notices.
#include <jni.h>
#include <android/hardware_buffer.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES2/gl2.h>
#include <GLES2/gl2ext.h>
#include <volk.h>
#include <lsfg_3_1.hpp>
#include <core/instance.hpp>
#include <core/device.hpp>
#include <core/shadermodule.hpp>
#include <pe-parse/parse.h>
#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <map>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
#include <sys/stat.h>
std::vector<uint8_t> translateForGpu(std::vector<uint8_t>, bool);
namespace {
using Bytes=std::vector<uint8_t>;
using Layout=std::vector<std::pair<size_t,VkDescriptorType>>;
const std::map<std::string,uint32_t> ids={
{"mipmaps",255},{"generate",256},{"alpha[0]",267},{"alpha[1]",268},{"alpha[2]",269},{"alpha[3]",270},
{"beta[0]",275},{"beta[1]",276},{"beta[2]",277},{"beta[3]",278},{"beta[4]",279},
{"gamma[0]",257},{"gamma[1]",259},{"gamma[2]",260},{"gamma[3]",261},{"gamma[4]",262},
{"delta[0]",257},{"delta[1]",263},{"delta[2]",264},{"delta[3]",265},{"delta[4]",266},{"delta[5]",258},
{"delta[6]",271},{"delta[7]",272},{"delta[8]",273},{"delta[9]",274}};
const std::map<std::string,Layout> layouts={
    {"mipmaps",{ { 1, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER }, { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 1, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 7, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"alpha[0]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 1, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 2, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"alpha[1]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 2, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"alpha[2]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 4, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"alpha[3]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 4, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 4, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"beta[0]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 12, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 2, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"beta[1]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 2, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"beta[2]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 2, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"beta[3]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 2, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"beta[4]",{ { 1, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER }, { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 6, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"gamma[0]",{ { 1 , VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLER }, { 9, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 3, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"gamma[1]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 3, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 4, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"gamma[2]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 4, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 4, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"gamma[3]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 4, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 4, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"gamma[4]",{ { 1, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLER }, { 6, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 1, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"delta[0]",{ { 1 , VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLER }, { 9, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 3, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"delta[1]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 3, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 4, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"delta[2]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 4, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 4, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"delta[3]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 4, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 4, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"delta[4]",{ { 1, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLER }, { 6, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 1, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"delta[5]",{ { 1, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLER }, { 10, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 2, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"delta[6]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 2, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"delta[7]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 2, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"delta[8]",{ { 1, VK_DESCRIPTOR_TYPE_SAMPLER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 2, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"delta[9]",{ { 1, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLER }, { 3, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 1, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }},
    {"generate",{ { 1, VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER }, { 2, VK_DESCRIPTOR_TYPE_SAMPLER }, { 5, VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE }, { 1, VK_DESCRIPTOR_TYPE_STORAGE_IMAGE } }}
};
std::mutex prepareMutex;bool coreActive=false;
int collect(void* user,const peparse::resource& r){
    if(r.type==peparse::RT_RCDATA&&r.name>=255&&r.name<=279&&r.buf&&r.buf->bufLen>=32&&r.buf->bufLen<=4*1024*1024&&std::memcmp(r.buf->buf,"DXBC",4)==0)
        static_cast<std::map<uint32_t,Bytes>*>(user)->try_emplace(r.name,r.buf->buf,r.buf->buf+r.buf->bufLen);
    return 0;
}
std::string str(JNIEnv* e,jstring s){
    if(!s)throw std::runtime_error("Missing input");
    const char* p=e->GetStringUTFChars(s,nullptr);if(!p)throw std::runtime_error("Invalid input");
    std::string r(p);e->ReleaseStringUTFChars(s,p);return r;
}
void check(VkResult r,const char* operation){if(r!=VK_SUCCESS)throw std::runtime_error(std::string(operation)+": "+std::to_string(r));}
void progress(JNIEnv* e,jclass cls,jmethodID method,int value){e->CallStaticVoidMethod(cls,method,value);if(e->ExceptionCheck())throw std::runtime_error("Progress callback failed");}
bool spvValid(const Bytes& b){return b.size()>=20&&b.size()%4==0&&b[0]==3&&b[1]==2&&b[2]==35&&b[3]==7;}
Bytes read(const std::string& path,size_t max){
    std::ifstream f(path,std::ios::binary|std::ios::ate);if(!f)return {};
    auto size=f.tellg();if(size<=0||static_cast<uint64_t>(size)>max)return {};
    Bytes data(static_cast<size_t>(size));f.seekg(0);if(!f.read(reinterpret_cast<char*>(data.data()),data.size()))return {};return data;
}
void writeAtomic(const std::string& path,const Bytes& data){
    const auto temp=path+".tmp";
    {std::ofstream f(temp,std::ios::binary|std::ios::trunc);f.write(reinterpret_cast<const char*>(data.data()),data.size());f.close();if(!f){std::remove(temp.c_str());throw std::runtime_error("Cache write failed");}}
    if(std::rename(temp.c_str(),path.c_str())!=0){std::remove(temp.c_str());throw std::runtime_error("Cache rename failed");}
}
uint32_t crc32(const Bytes& data,size_t begin=0){
    uint32_t crc=0xffffffffu;
    for(size_t i=begin;i<data.size();i++){crc^=data[i];for(int bit=0;bit<8;bit++)crc=(crc>>1)^(0xedb88320u&(0u-(crc&1u)));}
    return ~crc;
}
uint32_t read32(const Bytes& data,size_t at){return uint32_t(data[at])|(uint32_t(data[at+1])<<8)|(uint32_t(data[at+2])<<16)|(uint32_t(data[at+3])<<24);}
void append32(Bytes& data,uint32_t n){for(int i=0;i<4;i++)data.push_back(static_cast<uint8_t>(n>>(i*8)));}
Bytes identity(const VkPhysicalDeviceProperties& p,const VkPhysicalDeviceSubgroupProperties& sg,const std::string& digest){
    // AISCLFG2 | vendor/device/driver/api (LE32) | UUID (16) | subgroup properties (LE32) | DLL SHA-256 ASCII (64).
    Bytes b={'A','I','S','C','L','F','G','2'};
    append32(b,p.vendorID);append32(b,p.deviceID);append32(b,p.driverVersion);append32(b,p.apiVersion);
    b.insert(b.end(),p.pipelineCacheUUID,p.pipelineCacheUUID+VK_UUID_SIZE);
    append32(b,sg.subgroupSize);append32(b,sg.supportedStages);append32(b,sg.supportedOperations);append32(b,sg.quadOperationsInAllStages);
    b.insert(b.end(),digest.begin(),digest.end());return b;
}
struct Cache {
    VkDevice device;VkPipelineCache handle=VK_NULL_HANDLE;
    explicit Cache(VkDevice d):device(d){}
    ~Cache(){if(handle)vkDestroyPipelineCache(device,handle,nullptr);}
    VkResult create(const Bytes& data,size_t offset=0){
        VkPipelineCacheCreateInfo info{VK_STRUCTURE_TYPE_PIPELINE_CACHE_CREATE_INFO};
        if(data.size()>offset){info.initialDataSize=data.size()-offset;info.pInitialData=data.data()+offset;}
        return vkCreatePipelineCache(device,&info,nullptr,&handle);
    }
};
void compile(const LSFG::Core::Device& device,VkPipelineCache cache,const Bytes& code,const Layout& descriptors){
    LSFG::Core::ShaderModule shader(device,code,descriptors);
    VkDescriptorSetLayout desc=shader.getLayout();
    VkPipelineLayoutCreateInfo li{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};li.setLayoutCount=1;li.pSetLayouts=&desc;
    VkPipelineLayout layout=VK_NULL_HANDLE;
    check(vkCreatePipelineLayout(device.handle(),&li,nullptr,&layout),"vkCreatePipelineLayout");
    VkPipelineShaderStageCreateInfo stage{VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO};stage.stage=VK_SHADER_STAGE_COMPUTE_BIT;stage.module=shader.handle();stage.pName="main";
    VkComputePipelineCreateInfo ci{VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO};ci.stage=stage;ci.layout=layout;
    VkPipeline pipeline=VK_NULL_HANDLE;
    auto r=vkCreateComputePipelines(device.handle(),cache,1,&ci,nullptr,&pipeline);
    if(pipeline)vkDestroyPipeline(device.handle(),pipeline,nullptr);
    vkDestroyPipelineLayout(device.handle(),layout,nullptr);
    check(r,"vkCreateComputePipelines");
}
void prepare(JNIEnv* e,jclass cls,const std::string& dll,const std::string& dir,const std::string& digest){
    std::unique_lock<std::mutex> lock(prepareMutex,std::try_to_lock);
    if(!lock.owns_lock()||coreActive)throw std::runtime_error("Close the game before importing Lossless.dll");
    if(digest.size()!=64)throw std::runtime_error("Invalid DLL fingerprint");
    jmethodID cb=e->GetStaticMethodID(cls,"progress","(I)V");if(!cb)throw std::runtime_error("Missing progress callback");
    progress(e,cls,cb,10);
    struct stat st{};if(stat(dll.c_str(),&st)!=0||st.st_size<=0||st.st_size>64LL*1024*1024)throw std::runtime_error("Missing or invalid Lossless.dll");
    std::unique_ptr<peparse::parsed_pe,decltype(&peparse::DestructParsedPE)> pe(peparse::ParsePEFromFile(dll.c_str()),peparse::DestructParsedPE);
    if(!pe)throw std::runtime_error("Invalid Lossless.dll");
    std::map<uint32_t,Bytes> raw;peparse::IterRsrc(pe.get(),collect,&raw);
    for(const auto& [name,id]:ids)if(!raw.count(id))throw std::runtime_error("Missing LSFG 3.1 DXBC resource "+std::to_string(id));
    // Same device selection and feature chain as the legacy LSFG Android core.
    LSFG::Core::Instance instance;
    LSFG::Core::Device device(instance,0x1463ABAC);
    VkPhysicalDeviceSubgroupProperties subgroup{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_PROPERTIES};
    VkPhysicalDeviceProperties2 props{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2};props.pNext=&subgroup;
    vkGetPhysicalDeviceProperties2(device.getPhysicalDevice(),&props);
    bool conservative=subgroup.subgroupSize!=32||!(subgroup.supportedStages&VK_SHADER_STAGE_COMPUTE_BIT)||!(subgroup.supportedOperations&VK_SUBGROUP_FEATURE_BASIC_BIT);
    auto header=identity(props.properties,subgroup,digest);
    const auto cachePath=dir+"/pipeline.cache";
    auto stored=read(cachePath,64*1024*1024);
    // Persist checksums for every shader in sorted resource-ID order plus the raw driver blob.
    const size_t payloadOffset=header.size()+4*(raw.size()+1);
    bool valid=stored.size()>=payloadOffset+32&&std::equal(header.begin(),header.end(),stored.begin());
    std::map<uint32_t,Bytes> converted;
    if(valid){
        size_t pos=header.size();
        for(const auto& [id,bytes]:raw){
            auto code=read(dir+"/"+std::to_string(id)+".spv",16*1024*1024);
            if(!spvValid(code)||crc32(code)!=read32(stored,pos)){valid=false;break;}
            pos+=4;converted.emplace(id,std::move(code));
        }
        if(valid){
            const auto& p=props.properties;
            valid=crc32(stored,payloadOffset)==read32(stored,pos)&&read32(stored,payloadOffset)>=32&&
                read32(stored,payloadOffset)<=stored.size()-payloadOffset&&
                read32(stored,payloadOffset+4)==VK_PIPELINE_CACHE_HEADER_VERSION_ONE&&
                read32(stored,payloadOffset+8)==p.vendorID&&read32(stored,payloadOffset+12)==p.deviceID&&
                std::memcmp(stored.data()+payloadOffset+16,p.pipelineCacheUUID,VK_UUID_SIZE)==0;
        }
    }
    Cache cache(device.handle());
    if(valid&&cache.create(stored,payloadOffset)==VK_SUCCESS){progress(e,cls,cb,100);return;}
    if(cache.handle){vkDestroyPipelineCache(device.handle(),cache.handle,nullptr);cache.handle=VK_NULL_HANDLE;}
    check(cache.create({}),"vkCreatePipelineCache");
    converted.clear();int done=0;
    for(const auto& [id,bytes]:raw){
        auto code=translateForGpu(bytes,conservative);
        if(!spvValid(code))throw std::runtime_error("DXBC translation failed: "+std::to_string(id));
        writeAtomic(dir+"/"+std::to_string(id)+".spv",code);
        converted.emplace(id,std::move(code));progress(e,cls,cb,15+35*++done/raw.size());
    }
    done=0;
    for(const auto& [name,id]:ids){
        compile(device,cache.handle,converted.at(id),layouts.at(name));
        progress(e,cls,cb,50+45*++done/ids.size());
    }
    size_t size=0;check(vkGetPipelineCacheData(device.handle(),cache.handle,&size,nullptr),"vkGetPipelineCacheData size");
    if(size<32||size>64*1024*1024-header.size())throw std::runtime_error("Invalid Vulkan cache size");
    Bytes payload(size);check(vkGetPipelineCacheData(device.handle(),cache.handle,&size,payload.data()),"vkGetPipelineCacheData");
    payload.resize(size);
    for(const auto& [id,code]:converted)append32(header,crc32(code));
    append32(header,crc32(payload));header.insert(header.end(),payload.begin(),payload.end());writeAtomic(cachePath,header);
    progress(e,cls,cb,100);
}
}
extern "C" JNIEXPORT jstring JNICALL Java_com_josywtf_aiscaler_LsfgNative_prepare(JNIEnv* e,jclass cls,jstring dll,jstring dir,jstring digest){
    try{prepare(e,cls,str(e,dll),str(e,dir),str(e,digest));return nullptr;}
    catch(const std::exception& x){if(e->ExceptionCheck())return nullptr;return e->NewStringUTF(x.what());}
    catch(...){if(e->ExceptionCheck())return nullptr;return e->NewStringUTF("LSFG shader preparation failed");}
}

// AIScaler Android runtime, adapted from the 0.7.7 MIT bridge. No PE/DXBC work in gameplay.
namespace {
using Shaders=std::map<std::string,Bytes>;
void fail(JNIEnv* e,const char* m){jclass c=e->FindClass("java/lang/IllegalStateException");if(c)e->ThrowNew(c,m);}
template<class T>T proc(const char* name){auto p=reinterpret_cast<T>(eglGetProcAddress(name));if(!p)throw std::runtime_error(std::string("Missing EGL/GLES function: ")+name);return p;}
struct Shared { AHardwareBuffer* buffer=nullptr; EGLImageKHR image=EGL_NO_IMAGE_KHR; GLuint texture=0,fbo=0; };
struct Session {
    EGLDisplay display=EGL_NO_DISPLAY;
    PFNEGLDESTROYIMAGEKHRPROC destroyImage=nullptr;
    PFNEGLCREATESYNCKHRPROC createSync=nullptr;
    PFNEGLCLIENTWAITSYNCKHRPROC waitSync=nullptr;
    PFNEGLDESTROYSYNCKHRPROC destroySync=nullptr;
    std::vector<Shared> images;
    Shaders shaders;
    int32_t context=-1;bool ownsCore=false;
    int width=0,height=0,extra=4;
    ~Session(){
        if(ownsCore){
            std::lock_guard<std::mutex> lock(prepareMutex);
            // Only the worker calls this. Never recycle an AHB while submitted Vulkan work can reference it.
            try{LSFG_3_1::waitIdle();}catch(...){}
            try{if(context>=0)LSFG_3_1::deleteContext(context);}catch(...){}
            try{LSFG_3_1::finalize();}catch(...){}
            coreActive=false;
        }
        for(auto& i:images)if(i.buffer)AHardwareBuffer_release(i.buffer);
    }
    void releaseGl(bool sameContext=true){
        if(sameContext)glBindFramebuffer(GL_FRAMEBUFFER,0);
        for(auto& i:images){
            if(sameContext&&i.fbo)glDeleteFramebuffers(1,&i.fbo);
            if(sameContext&&i.texture)glDeleteTextures(1,&i.texture);
            if(i.image!=EGL_NO_IMAGE_KHR&&destroyImage)destroyImage(display,i.image);
            i.fbo=i.texture=0;i.image=EGL_NO_IMAGE_KHR;
        }
    }
    void allocate(int w,int h){
        if(w<256||h<256||w>2560||h>2560)throw std::runtime_error("Invalid LSFG size");
        width=w;height=h;display=eglGetCurrentDisplay();
        if(display==EGL_NO_DISPLAY||eglGetCurrentContext()==EGL_NO_CONTEXT)throw std::runtime_error("No current EGL context");
        auto client=proc<PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC>("eglGetNativeClientBufferANDROID");
        auto create=proc<PFNEGLCREATEIMAGEKHRPROC>("eglCreateImageKHR");
        destroyImage=proc<PFNEGLDESTROYIMAGEKHRPROC>("eglDestroyImageKHR");
        auto bind=proc<PFNGLEGLIMAGETARGETTEXTURE2DOESPROC>("glEGLImageTargetTexture2DOES");
        createSync=proc<PFNEGLCREATESYNCKHRPROC>("eglCreateSyncKHR");
        waitSync=proc<PFNEGLCLIENTWAITSYNCKHRPROC>("eglClientWaitSyncKHR");
        destroySync=proc<PFNEGLDESTROYSYNCKHRPROC>("eglDestroySyncKHR");
        images.resize(2+extra);
        for(size_t k=0;k<images.size();++k){
            auto& i=images[k];AHardwareBuffer_Desc d{};d.width=w;d.height=h;d.layers=1;d.format=AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
            d.usage=AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE|AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT;
            if(AHardwareBuffer_allocate(&d,&i.buffer)!=0||!i.buffer)throw std::runtime_error("AHardwareBuffer allocation failed");
            AHardwareBuffer_Desc actual{};AHardwareBuffer_describe(i.buffer,&actual);
            if(actual.width!=uint32_t(w)||actual.height!=uint32_t(h)||actual.layers!=1||
                actual.format!=AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM||actual.stride<uint32_t(w))
                throw std::runtime_error("Incompatible RGBA AHardwareBuffer");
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
    void init(const std::string& dir,const std::string& digest,float flowDivisor){
        std::lock_guard<std::mutex> lock(prepareMutex);
        if(coreActive)throw std::runtime_error("Another LSFG context is active");
        if(digest.size()!=64||!(flowDivisor>=1.f&&flowDivisor<=float(std::min(width,height))/64.f))throw std::runtime_error("Invalid LSFG cache configuration");
        auto stored=read(dir+"/pipeline.cache",64*1024*1024);
        constexpr size_t headerSize=120, count=25, offset=headerSize+4*(count+1);
        if(stored.size()<offset+32)throw std::runtime_error("Incomplete LSFG cache; import Lossless.dll again");
        size_t pos=headerSize;
        std::map<uint32_t,Bytes> converted;
        for(uint32_t id=255;id<=279;id++){
            auto code=read(dir+"/"+std::to_string(id)+".spv",16*1024*1024);
            if(!spvValid(code)||crc32(code)!=read32(stored,pos))throw std::runtime_error("Invalid SPIR-V cache; import Lossless.dll again");
            pos+=4;converted.emplace(id,std::move(code));
        }
        if(crc32(stored,offset)!=read32(stored,pos))throw std::runtime_error("Damaged Vulkan cache");
        for(const auto& [name,id]:ids)shaders.emplace(name,converted.at(id));
        if(volkInitialize()!=VK_SUCCESS||!vkCreateInstance)throw std::runtime_error("Vulkan loader unavailable");
        coreActive=true;ownsCore=true;
        // Preserve all seven nonzero mip levels; full-resolution AHB output is unchanged.
        LSFG_3_1::initialize(0x1463ABAC,false,flowDivisor,extra,[this](const std::string& name){
            auto it=shaders.find(name);if(it==shaders.end())throw std::runtime_error("Missing shader "+name);return it->second;
        });
        VkPhysicalDeviceSubgroupProperties subgroup{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_PROPERTIES};
        VkPhysicalDeviceProperties2 props{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2};props.pNext=&subgroup;
        vkGetPhysicalDeviceProperties2(LSFG_3_1::physicalDeviceForCache(),&props);
        auto header=identity(props.properties,subgroup,digest);
        const auto& p=props.properties;
        if(header.size()!=headerSize||!std::equal(header.begin(),header.end(),stored.begin())||
            read32(stored,offset)<32||read32(stored,offset)>stored.size()-offset||
            read32(stored,offset+4)!=VK_PIPELINE_CACHE_HEADER_VERSION_ONE||
            read32(stored,offset+8)!=p.vendorID||read32(stored,offset+12)!=p.deviceID||
            std::memcmp(stored.data()+offset+16,p.pipelineCacheUUID,VK_UUID_SIZE)!=0)
            throw std::runtime_error("GPU or driver changed; import Lossless.dll again");
        Cache cache(LSFG_3_1::deviceForCache());
        check(cache.create(stored,offset),"vkCreatePipelineCache");
        LSFG_3_1::setPipelineCache(cache.handle);
        try{
            std::vector<AHardwareBuffer*> outputs;for(int i=0;i<extra;i++)outputs.push_back(images[2+i].buffer);
            context=LSFG_3_1::createContextFromAHB(images[0].buffer,images[1].buffer,outputs,{uint32_t(width),uint32_t(height)},VK_FORMAT_R8G8B8A8_UNORM);
        }catch(...){LSFG_3_1::setPipelineCache(VK_NULL_HANDLE);throw;}
        LSFG_3_1::setPipelineCache(VK_NULL_HANDLE);
        shaders.clear();
    }
    EGLSyncKHR fence(){
        const EGLint attr[]={EGL_NONE};auto sync=createSync(display,EGL_SYNC_FENCE_KHR,attr);
        if(sync==EGL_NO_SYNC_KHR)throw std::runtime_error("EGL fence failed");
        glFlush();return sync;
    }
    bool waitFence(EGLSyncKHR sync){
        if(sync==EGL_NO_SYNC_KHR)return false;
        // Bounded wait on worker, not UI/GL. A dropped job must never reach vkQueueSubmit.
        EGLint status=waitSync(display,sync,0,250000000ULL);
        destroySync(display,sync);
        return status==EGL_CONDITION_SATISFIED_KHR;
    }
    jlong generate(EGLSyncKHR sync,int mask){
        const auto start=std::chrono::steady_clock::now();
        if(!waitFence(sync))throw std::runtime_error("EGL input fence timed out");
        const auto waited=std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now()-start).count();
        if(mask<0||mask>15||context<0)throw std::runtime_error("Invalid LSFG submission");
        LSFG_3_1::presentSelectedContext(context,uint32_t(mask));
        return static_cast<jlong>(waited);
    }
};
Session* session(jlong p){if(!p)throw std::runtime_error("LSFG context closed");return reinterpret_cast<Session*>(p);}
}
extern "C" JNIEXPORT jlong JNICALL Java_com_josywtf_aiscaler_LsfgNative_create(JNIEnv* e,jclass,jint w,jint h){
    auto p=std::make_unique<Session>();
    try{p->allocate(w,h);return reinterpret_cast<jlong>(p.release());}
    catch(const std::exception& x){p->releaseGl();fail(e,x.what());return 0;}catch(...){p->releaseGl();fail(e,"LSFG allocation failed");return 0;}
}
extern "C" JNIEXPORT void JNICALL Java_com_josywtf_aiscaler_LsfgNative_init(JNIEnv* e,jclass,jlong p,jstring dir,jstring digest,jfloat flowDivisor){
    try{session(p)->init(str(e,dir),str(e,digest),flowDivisor);}catch(const std::exception& x){fail(e,x.what());}catch(...){fail(e,"LSFG initialization failed");}
}
extern "C" JNIEXPORT jlong JNICALL Java_com_josywtf_aiscaler_LsfgNative_fence(JNIEnv* e,jclass,jlong p){
    try{return reinterpret_cast<jlong>(session(p)->fence());}catch(const std::exception& x){fail(e,x.what());return 0;}
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_josywtf_aiscaler_LsfgNative_awaitProbe(JNIEnv*,jclass,jlong p,jlong fence){
    return p&&session(p)->waitFence(reinterpret_cast<EGLSyncKHR>(fence))?JNI_TRUE:JNI_FALSE;
}
extern "C" JNIEXPORT void JNICALL Java_com_josywtf_aiscaler_LsfgNative_releaseGl(JNIEnv*,jclass,jlong p,jboolean sameContext){if(p)reinterpret_cast<Session*>(p)->releaseGl(sameContext==JNI_TRUE);}
extern "C" JNIEXPORT jint JNICALL Java_com_josywtf_aiscaler_LsfgNative_inputFbo(JNIEnv* e,jclass,jlong p,jint i){
    try{if(i<0||i>1)throw std::runtime_error("Bad input index");return session(p)->images.at(i).fbo;}catch(const std::exception& x){fail(e,x.what());return 0;}
}
extern "C" JNIEXPORT jint JNICALL Java_com_josywtf_aiscaler_LsfgNative_texture(JNIEnv* e,jclass,jlong p,jint i){
    try{return session(p)->images.at(i).texture;}catch(const std::exception& x){fail(e,x.what());return 0;}
}
extern "C" JNIEXPORT jlong JNICALL Java_com_josywtf_aiscaler_LsfgNative_generate(JNIEnv* e,jclass,jlong p,jlong fence,jint mask){
    try{return session(p)->generate(reinterpret_cast<EGLSyncKHR>(fence),mask);}catch(const std::exception& x){fail(e,x.what());}catch(...){fail(e,"LSFG generation failed");}return 0;
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_josywtf_aiscaler_LsfgNative_retire(JNIEnv*,jclass,jlong p,jlong fence){
    // If retirement is unconfirmed, quarantine the single session rather than reuse live buffers.
    if(!p)return JNI_TRUE;
    auto* s=reinterpret_cast<Session*>(p);
    if(fence&&!s->waitFence(reinterpret_cast<EGLSyncKHR>(fence)))return JNI_FALSE;
    if(!fence)return JNI_FALSE;
    delete s;return JNI_TRUE;
}
