#!/usr/bin/env python3
"""Audited patches for the pinned MIT lsfg-vk Android legacy core.
Single in-flight submission, no binary semaphore waits for dropped frames.
Based on the resource-ownership and dropped-submit principles of peanuts-native
(075173975b2d06fda1cf72c465c8d3d70d5a3538), not its emulator-specific queue.
"""
import pathlib
import sys
root=pathlib.Path(sys.argv[1])/"framegen"

def replace(file,old,new):
    p=root/file
    s=p.read_text()
    if new in s:return
    if old not in s:raise SystemExit("Unexpected upstream: "+str(file)+": "+old[:100])
    p.write_text(s.replace(old,new,1))

replace("include/core/commandbuffer.hpp","        void begin();","        void begin();\n        void reset(); // only after its fence signals")
replace("src/core/commandpool.cpp",".queueFamilyIndex = device.getComputeFamilyIdx()",".flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT,\n        .queueFamilyIndex = device.getComputeFamilyIdx()")
replace("src/core/commandbuffer.cpp","void CommandBuffer::begin() {",'''void CommandBuffer::reset() {
    auto result=vkResetCommandBuffer(*this->commandBuffer,0);
    if(result!=VK_SUCCESS)throw LSFG::vulkan_error(result,"Command buffer reset failed");
    *this->state=CommandBufferState::Empty;
}

void CommandBuffer::begin() {''')
replace("src/core/pipeline.cpp","using namespace LSFG::Core;","using namespace LSFG::Core;\n\n// Assigned only during context construction by the owning worker.\nthread_local VkPipelineCache aiscalerPipelineCache=VK_NULL_HANDLE;")
replace("src/core/pipeline.cpp","VK_NULL_HANDLE, 1, &pipelineDesc, nullptr, &pipelineHandle","aiscalerPipelineCache, 1, &pipelineDesc, nullptr, &pipelineHandle")
replace("src/core/device.cpp",'"VK_ANDROID_external_memory_android_hardware_buffer",','"VK_ANDROID_external_memory_android_hardware_buffer",\n    "VK_EXT_queue_family_foreign",')
# EGL and external Android producers are foreign (not another Vulkan queue family).
p=root/"v3.1_src/context.cpp"
s=p.read_text()
if "VK_QUEUE_FAMILY_EXTERNAL" in s:
    p.write_text(s.replace("VK_QUEUE_FAMILY_EXTERNAL","VK_QUEUE_FAMILY_FOREIGN_EXT"))
elif "VK_QUEUE_FAMILY_FOREIGN_EXT" not in s:raise SystemExit("External ownership barriers missing")
replace("src/core/image.cpp",'''    const VkExternalMemoryImageCreateInfo externalInfo{
        .sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO,
        .handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID,''','''    AHardwareBuffer_Desc description{};
    AHardwareBuffer_describe(ahb,&description);
    VkFormatFeatureFlags needed=VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT;
    if(usage & VK_IMAGE_USAGE_STORAGE_BIT)needed|=VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT;
    if(description.width!=extent.width||description.height!=extent.height||description.layers!=1||
       description.format!=AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM||description.stride<extent.width||
       fmtProps.format!=format||(fmtProps.formatFeatures & needed)!=needed)
        throw LSFG::vulkan_error(VK_ERROR_FORMAT_NOT_SUPPORTED,"Incompatible Android hardware buffer format");

    const VkExternalMemoryImageCreateInfo externalInfo{
        .sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO,
        .handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID,''')
replace("v3.1_src/context.cpp",'''    this->inImg_0 = Core::Image(vk.device, extent, format,
        VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
        VK_IMAGE_ASPECT_COLOR_BIT, in0);
    this->inImg_1 = Core::Image(vk.device, extent, format,
        VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
        VK_IMAGE_ASPECT_COLOR_BIT, in1);

    // import outputs from AHB''','''    this->inImg_0 = Core::Image(vk.device, extent, format,
        VK_IMAGE_USAGE_SAMPLED_BIT,
        VK_IMAGE_ASPECT_COLOR_BIT, in0);
    this->inImg_1 = Core::Image(vk.device, extent, format,
        VK_IMAGE_USAGE_SAMPLED_BIT,
        VK_IMAGE_ASPECT_COLOR_BIT, in1);

    // import outputs from AHB''')
replace("public/lsfg_3_1.hpp","    void waitIdle();",'''    void waitIdle();
    VkPhysicalDevice physicalDeviceForCache();
    VkDevice deviceForCache();
    void setPipelineCache(VkPipelineCache cache);
    // Four native output slots; selected bits are ranked over the source pair. Zero warms history only.
    void presentSelectedContext(int32_t id, uint32_t mask);''')
replace("v3.1_include/v3_1/context.hpp","        // Trivially copyable, moveable and destructible",'''#ifdef __ANDROID__
        void presentSelected(Vulkan& vk,uint32_t mask);
#endif
        // Trivially copyable, moveable and destructible''')
replace("v3.1_include/v3_1/context.hpp","        std::array<RenderData, 8> data;",'''        std::array<RenderData, 8> data;
#ifdef __ANDROID__
        Core::CommandBuffer selectedCmd;
        Core::Fence selectedFence;
        bool selectedInitialized=false, selectedSubmitted=false;
#endif''')
p=root/"v3.1_src/lsfg.cpp"
s=p.read_text()
marker="// AIScaler cache and bounded selected-phase submission"
if marker not in s:
    p.write_text(s+'''
#ifdef __ANDROID__
// AIScaler cache and bounded selected-phase submission
extern thread_local VkPipelineCache aiscalerPipelineCache;
VkPhysicalDevice LSFG_3_1::physicalDeviceForCache(){
    if(!device.has_value())throw LSFG::vulkan_error(VK_ERROR_INITIALIZATION_FAILED,"LSFG not initialized");
    return device->device.getPhysicalDevice();
}
VkDevice LSFG_3_1::deviceForCache(){
    if(!device.has_value())throw LSFG::vulkan_error(VK_ERROR_INITIALIZATION_FAILED,"LSFG not initialized");
    return device->device.handle();
}
void LSFG_3_1::setPipelineCache(VkPipelineCache cache){aiscalerPipelineCache=cache;}
void LSFG_3_1::presentSelectedContext(int32_t id,uint32_t mask){
    if(!device.has_value())throw LSFG::vulkan_error(VK_ERROR_INITIALIZATION_FAILED,"LSFG not initialized");
    auto it=contexts.find(id);
    if(it==contexts.end())throw LSFG::vulkan_error(VK_ERROR_UNKNOWN,"Context not found");
    it->second.presentSelected(*device,mask);
}
#endif
''')
p=root/"v3.1_src/context.cpp"
s=p.read_text()
marker="// AIScaler: one reusable command buffer and a fence"
if marker not in s:
    p.write_text(s+'''
#ifdef __ANDROID__
// AIScaler: one reusable command buffer and a fence, with no cross-submit
// semaphore dependency. The EGL producer fence was already waited on by the worker.
void Context::presentSelected(Vulkan& vk,uint32_t mask){
    if(mask>15||vk.generationCount!=4)
        throw LSFG::vulkan_error(VK_ERROR_INITIALIZATION_FAILED,"Invalid selected phases");
    if(selectedSubmitted){
        if(!selectedFence.wait(vk.device,0))
            throw LSFG::vulkan_error(VK_TIMEOUT,"Previous LSFG work still owns buffers");
        selectedSubmitted=false;
    }
    if(!selectedInitialized){
        selectedCmd=Core::CommandBuffer(vk.device,vk.commandPool);
        selectedFence=Core::Fence(vk.device);
        selectedInitialized=true;
    }else{
        selectedCmd.reset();
        selectedFence.reset(vk.device);
    }
    auto& cmd=selectedCmd;
    cmd.begin();
    std::vector<VkImageMemoryBarrier2> acquire;
    acquire.reserve(2+vk.generationCount);
    add_external_acquire(acquire,vk,inImg_0,VK_ACCESS_2_SHADER_READ_BIT);
    add_external_acquire(acquire,vk,inImg_1,VK_ACCESS_2_SHADER_READ_BIT);
    for(size_t pass=0;pass<vk.generationCount;pass++)if(mask&(1u<<pass))
        add_external_acquire(acquire,vk,generate.getOutImages().at(pass),VK_ACCESS_2_SHADER_WRITE_BIT);
    emit_external_barriers(cmd,acquire);
    auto barrier=[&](){
        const VkMemoryBarrier2 m{
            .sType=VK_STRUCTURE_TYPE_MEMORY_BARRIER_2,
            .srcStageMask=VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
            .srcAccessMask=VK_ACCESS_2_SHADER_WRITE_BIT,
            .dstStageMask=VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT,
            .dstAccessMask=VK_ACCESS_2_SHADER_READ_BIT|VK_ACCESS_2_SHADER_WRITE_BIT,
        };
        const VkDependencyInfo d{.sType=VK_STRUCTURE_TYPE_DEPENDENCY_INFO,.memoryBarrierCount=1,.pMemoryBarriers=&m};
        vkCmdPipelineBarrier2(cmd.handle(),&d);
    };
    vk.resources.setSelectedPhases(vk.device,mask);
    mipmaps.Dispatch(cmd,frameIdx);
    for(size_t i=0;i<7;i++)alpha.at(6-i).Dispatch(cmd,frameIdx);
    if(mask){
        barrier();
        beta.Dispatch(cmd,frameIdx);
        for(size_t pass=0;pass<vk.generationCount;pass++)if(mask&(1u<<pass)){
            barrier();
            for(size_t i=0;i<7;i++){
                gamma.at(i).Dispatch(cmd,frameIdx,pass);
                if(i>=4)delta.at(i-4).Dispatch(cmd,frameIdx,pass);
            }
            generate.Dispatch(cmd,frameIdx,pass);
        }
    }
    std::vector<VkImageMemoryBarrier2> release;
    release.reserve(2+vk.generationCount);
    add_external_release(release,vk,inImg_0,VK_ACCESS_2_SHADER_READ_BIT);
    add_external_release(release,vk,inImg_1,VK_ACCESS_2_SHADER_READ_BIT);
    for(size_t pass=0;pass<vk.generationCount;pass++)if(mask&(1u<<pass))
        add_external_release(release,vk,generate.getOutImages().at(pass),VK_ACCESS_2_SHADER_WRITE_BIT);
    emit_external_barriers(cmd,release);
    cmd.end();
    // Never mark an unsignalled fence submitted unless vkQueueSubmit succeeded.
    cmd.submit(vk.device.getComputeQueue(),selectedFence);
    selectedSubmitted=true;
    frameIdx++;
    if(!selectedFence.wait(vk.device,250000000ULL))
        throw LSFG::vulkan_error(VK_TIMEOUT,"LSFG completion fence timed out");
    selectedSubmitted=false;
}
#endif
''')

# Update small host-coherent phase uniforms only when the selected phase mask changes.
# All shaders keep their original descriptor layouts and full-precision maths.
replace("include/core/buffer.hpp","        [[nodiscard]] size_t getSize() const { return this->size; }","        [[nodiscard]] size_t getSize() const { return this->size; }\n        void writeFloat(const Core::Device& device,size_t offset,float value) const;")
replace("src/core/buffer.cpp","#include <algorithm>","#include <algorithm>\n#include <cstring>")
replace("src/core/buffer.cpp","(memProps.memoryTypes[i].propertyFlags &\n                (VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)))","(memProps.memoryTypes[i].propertyFlags &\n                (VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) ==\n                (VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT))")
p=root/"src/core/buffer.cpp"
s=p.read_text()
if "void Buffer::writeFloat(" not in s:
    p.write_text(s+'''
void Buffer::writeFloat(const Core::Device& device,size_t offset,float value) const{
    if(offset+sizeof(value)>this->size)throw LSFG::vulkan_error(VK_ERROR_UNKNOWN,"Invalid uniform offset");
    void* ptr=nullptr;
    auto r=vkMapMemory(device.handle(),*this->memory,0,this->size,0,&ptr);
    if(r!=VK_SUCCESS||!ptr)throw LSFG::vulkan_error(r,"Uniform map failed");
    std::memcpy(static_cast<uint8_t*>(ptr)+offset,&value,sizeof(value));
    vkUnmapMemory(device.handle(),*this->memory);
}
''')
replace("include/pool/resourcepool.hpp","        Core::Sampler getSampler(","        void setSelectedPhases(const Core::Device& device,uint32_t mask);\n        Core::Sampler getSampler(")
replace("include/pool/resourcepool.hpp","        bool isHdr{};","        uint32_t selectedMask=0;\n        bool isHdr{};")
replace("src/pool/resourcepool.cpp","#include <array>","#include <array>\n#include <cstddef>\n#include <cstring>")
p=root/"src/pool/resourcepool.cpp"
s=p.read_text()
if "void ResourcePool::setSelectedPhases(" not in s:
    p.write_text(s+'''
namespace {
constexpr float selectedPhaseTime(uint32_t mask,uint32_t pass){
    uint32_t count=0,rank=0;
    for(uint32_t i=0;i<4;i++)if(mask&(1u<<i)){
        count++;if(i<=pass)rank++;
    }
    return float(rank)/float(count+1);
}
static_assert(selectedPhaseTime(2,1)==.5f);
static_assert(selectedPhaseTime(5,0)==1.f/3.f && selectedPhaseTime(5,2)==2.f/3.f);
static_assert(selectedPhaseTime(7,0)==.25f && selectedPhaseTime(7,1)==.5f && selectedPhaseTime(7,2)==.75f);
static_assert(selectedPhaseTime(15,0)==.2f && selectedPhaseTime(15,3)==.8f);
}
void ResourcePool::setSelectedPhases(const Core::Device& device,uint32_t mask){
    if(mask==0||mask==selectedMask)return;
    // The pinned core constructs phase buffer keys with (pass+1)/5.
    // Beta uses a separate 0.5 key; never overwrite non-phase uniforms.
    for(uint32_t pass=0;pass<4;pass++)if(mask&(1u<<pass)){
        const float initial=float(pass+1)/5.f;
        const float phase=selectedPhaseTime(mask,pass);
        uint32_t keyBits=0;std::memcpy(&keyBits,&initial,sizeof(keyBits));
        for(auto& [key,buffer]:buffers)
            if(uint32_t(key)==keyBits)buffer.writeFloat(device,offsetof(ConstantBuffer,timestamp),phase);
    }
    selectedMask=mask;
}
''')
