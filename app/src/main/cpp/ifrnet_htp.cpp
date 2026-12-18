// AIScaler direct HTP adapter. IFRNet-S context is compiled offline by the model distributor.
#include <jni.h>
#include <dlfcn.h>
#include <cstdint>
#include <cstring>
#include <cmath>
#include <algorithm>
#include <fstream>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
#include "QNN/QnnInterface.h"
#include "QNN/System/QnnSystemInterface.h"
#include "QNN/System/QnnSystemContext.h"

namespace {
constexpr int W=832,H=480,P=W*H;
std::mutex gate;
void require(bool ok,const char* msg){if(!ok)throw std::runtime_error(msg);}
void check(Qnn_ErrorHandle_t e,const char* msg){if(e!=QNN_SUCCESS)throw std::runtime_error(std::string(msg)+": "+std::to_string(e));}
std::string str(JNIEnv* env,jstring s){const char* p=env->GetStringUTFChars(s,nullptr);require(p!=nullptr,"string");std::string v(p);env->ReleaseStringUTFChars(s,p);return v;}
void error(JNIEnv* env,const char* m){jclass c=env->FindClass("java/lang/IllegalStateException");if(c)env->ThrowNew(c,m);}
#define FIELD(t,f) ((t).version==QNN_TENSOR_VERSION_1?(t).v1.f:(t).v2.f)
struct Tensor {
    Qnn_Tensor_t desc{};
    bool nchw=false;
    std::vector<uint16_t> buf;
    void configure(Qnn_Tensor_t t){
        require(t.version==QNN_TENSOR_VERSION_1||t.version==QNN_TENSOR_VERSION_2,"Unsupported tensor version");
        desc=t;require(FIELD(t,dataType)==QNN_DATATYPE_FLOAT_16,"Expected FP16 tensor");
        auto d=FIELD(t,dimensions);require(FIELD(t,rank)==4&&d&&d[0]==1,"Expected rank four");
        nchw=d[1]==3&&d[2]==H&&d[3]==W;
        require(nchw||(d[1]==H&&d[2]==W&&d[3]==3),"Unexpected IFRNet tensor dimensions");
        buf.resize(3*P);
        if(t.version==QNN_TENSOR_VERSION_1){desc.v1.memType=QNN_TENSORMEMTYPE_RAW;desc.v1.clientBuf={buf.data(),uint32_t(buf.size()*2)};}
        else{desc.v2.memType=QNN_TENSORMEMTYPE_RAW;desc.v2.clientBuf={buf.data(),uint32_t(buf.size()*2)};}
    }
    size_t index(int x,int y,int c)const{int i=y*W+x;return nchw?c*P+i:i*3+c;}
    void input(const uint8_t* src){
        for(int y=0;y<H;y++)for(int x=0;x<W;x++)for(int c=0;c<3;c++){
            __fp16 v=src[((H-1-y)*W+x)*4+c]*(1.f/255.f);
            std::memcpy(&buf[index(x,y,c)],&v,2);
        }
    }
    void output(uint8_t* dst)const{
        for(int y=0;y<H;y++)for(int x=0;x<W;x++){
            int i=((H-1-y)*W+x)*4;
            for(int c=0;c<3;c++){__fp16 h;std::memcpy(&h,&buf[index(x,y,c)],2);float v=h;require(std::isfinite(v),"Nonfinite IFRNet output");dst[i+c]=uint8_t(std::clamp(v,0.f,1.f)*255.f+.5f);}
            dst[i+3]=255;
        }
    }
};
struct Context {
    void* lib=nullptr;void* syslib=nullptr;
    QNN_INTERFACE_VER_TYPE q{};
    QNN_SYSTEM_INTERFACE_VER_TYPE s{};
    Qnn_BackendHandle_t backend=nullptr;Qnn_DeviceHandle_t device=nullptr;
    Qnn_ContextHandle_t context=nullptr;Qnn_GraphHandle_t graph=nullptr;
    QnnSystemContext_Handle_t metadata=nullptr;
    std::vector<char> binary;
    Tensor a,b,out;
    Qnn_Tensor_t input[2]{},output[1]{};
    bool aFirst=true;
    ~Context(){
        if(context)q.contextFree(context,nullptr);
        if(metadata)s.systemContextFree(metadata);
        if(device&&q.deviceFree)q.deviceFree(device);
        if(backend)q.backendFree(backend);
        if(syslib)dlclose(syslib);if(lib)dlclose(lib);
    }
    void init(const std::string& dir,const std::string& file){
        lib=dlopen((dir+"/libQnnHtp.so").c_str(),RTLD_NOW|RTLD_LOCAL);require(lib,"Cannot load QNN HTP");
        syslib=dlopen((dir+"/libQnnSystem.so").c_str(),RTLD_NOW|RTLD_LOCAL);require(syslib,"Cannot load QNN System");
        using GetQ=Qnn_ErrorHandle_t(*)(const QnnInterface_t***,uint32_t*);
        using GetS=Qnn_ErrorHandle_t(*)(const QnnSystemInterface_t***,uint32_t*);
        auto getQ=reinterpret_cast<GetQ>(dlsym(lib,"QnnInterface_getProviders"));auto getS=reinterpret_cast<GetS>(dlsym(syslib,"QnnSystemInterface_getProviders"));
        require(getQ&&getS,"QNN provider entry points missing");
        const QnnInterface_t** qs=nullptr;const QnnSystemInterface_t** ss=nullptr;uint32_t nq=0,ns=0;
        check(getQ(&qs,&nq),"QNN providers");check(getS(&ss,&ns),"QNN system providers");require(nq&&ns,"No QNN provider");
        q=qs[0]->QNN_INTERFACE_VER_NAME;s=ss[0]->QNN_SYSTEM_INTERFACE_VER_NAME;
        check(q.backendCreate(nullptr,nullptr,&backend),"HTP backend create");
        if(q.deviceCreate)check(q.deviceCreate(nullptr,nullptr,&device),"HTP device create");
        std::ifstream in(file,std::ios::binary|std::ios::ate);require(bool(in),"Open model");auto sz=in.tellg();require(sz>0&&sz<200000000,"Model size");binary.resize(size_t(sz));in.seekg(0);require(bool(in.read(binary.data(),std::streamsize(binary.size()))),"Read model");
        check(s.systemContextCreate(&metadata),"QNN metadata");
        const QnnSystemContext_BinaryInfo_t* info=nullptr;Qnn_ContextBinarySize_t infoSize=0;
        check(s.systemContextGetBinaryInfo(metadata,binary.data(),binary.size(),&info,&infoSize),"QNN binary metadata");require(info,"Missing binary info");
        const QnnSystemContext_GraphInfo_t* graphs=nullptr;uint32_t count=0;
        switch(info->version){
            case QNN_SYSTEM_CONTEXT_BINARY_INFO_VERSION_1:graphs=info->contextBinaryInfoV1.graphs;count=info->contextBinaryInfoV1.numGraphs;break;
            case QNN_SYSTEM_CONTEXT_BINARY_INFO_VERSION_2:graphs=info->contextBinaryInfoV2.graphs;count=info->contextBinaryInfoV2.numGraphs;break;
            case QNN_SYSTEM_CONTEXT_BINARY_INFO_VERSION_3:graphs=info->contextBinaryInfoV3.graphs;count=info->contextBinaryInfoV3.numGraphs;break;
            default:throw std::runtime_error("Unsupported QNN binary version");
        }
        require(count==1&&graphs,"Expected one IFRNet graph");
        const auto& g=graphs[0];const char* name=nullptr;const Qnn_Tensor_t* ins=nullptr;const Qnn_Tensor_t* outs=nullptr;uint32_t ni=0,no=0;
        #define GRAPH(v) name=g.v.graphName;ins=g.v.graphInputs;outs=g.v.graphOutputs;ni=g.v.numGraphInputs;no=g.v.numGraphOutputs
        switch(g.version){
            case QNN_SYSTEM_CONTEXT_GRAPH_INFO_VERSION_1:GRAPH(graphInfoV1);break;
            case QNN_SYSTEM_CONTEXT_GRAPH_INFO_VERSION_2:GRAPH(graphInfoV2);break;
            case QNN_SYSTEM_CONTEXT_GRAPH_INFO_VERSION_3:GRAPH(graphInfoV3);break;
            default:throw std::runtime_error("Unsupported QNN graph version");
        }
        #undef GRAPH
        require(name&&ni==2&&no==1&&ins&&outs,"Unexpected IFRNet graph interface");
        require(FIELD(outs[0],name)&&std::string(FIELD(outs[0],name))=="imgt","Expected imgt output");
        for(unsigned i=0;i<2;i++){
            const char* n=FIELD(ins[i],name);require(n,"Unnamed input");
            if(std::string(n)=="img0"){a.configure(ins[i]);aFirst=i==0;}
            else if(std::string(n)=="img1")b.configure(ins[i]);
            else throw std::runtime_error("Unexpected IFRNet input");
        }
        require(!a.buf.empty()&&!b.buf.empty(),"Missing img0/img1");
        out.configure(outs[0]);
        input[aFirst?0:1]=a.desc;input[aFirst?1:0]=b.desc;output[0]=out.desc;
        check(q.contextCreateFromBinary(backend,device,nullptr,binary.data(),binary.size(),&context,nullptr),"HTP load compiled IFRNet");
        check(q.graphRetrieve(context,name,&graph),"HTP retrieve graph");
    }
    void run(const uint8_t* x,const uint8_t* y,uint8_t* z){
        a.input(x);b.input(y);check(q.graphExecute(graph,input,2,output,1,nullptr,nullptr),"HTP execute");out.output(z);
    }
};
}
extern "C" JNIEXPORT jlong JNICALL Java_com_josywtf_aiscaler_NpuFrameGen_open(JNIEnv* env,jclass,jstring dir,jstring file){
    std::lock_guard<std::mutex> l(gate);
    try{auto c=std::make_unique<Context>();c->init(str(env,dir),str(env,file));return reinterpret_cast<jlong>(c.release());}catch(const std::exception& e){error(env,e.what());return 0;}
}
extern "C" JNIEXPORT void JNICALL Java_com_josywtf_aiscaler_NpuFrameGen_execute(JNIEnv* env,jclass,jlong h,jobject a,jobject b,jobject out){
    std::lock_guard<std::mutex> l(gate);
    try{
        auto* c=reinterpret_cast<Context*>(h);require(c,"No HTP context");
        auto* x=static_cast<uint8_t*>(env->GetDirectBufferAddress(a));auto* y=static_cast<uint8_t*>(env->GetDirectBufferAddress(b));auto* z=static_cast<uint8_t*>(env->GetDirectBufferAddress(out));
        require(x&&y&&z&&env->GetDirectBufferCapacity(a)>=P*4&&env->GetDirectBufferCapacity(b)>=P*4&&env->GetDirectBufferCapacity(out)>=P*4,"Invalid RGBA buffers");
        c->run(x,y,z);
    }catch(const std::exception& e){error(env,e.what());}
}
extern "C" JNIEXPORT void JNICALL Java_com_josywtf_aiscaler_NpuFrameGen_destroy(JNIEnv*,jclass,jlong h){std::lock_guard<std::mutex> l(gate);delete reinterpret_cast<Context*>(h);}
