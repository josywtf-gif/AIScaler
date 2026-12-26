#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
root=third_party/lsfg-vk
revision=d35751e42ca44e11c46c7c33243faf7f88087081
if [[ ! -d "$root/.git" ]]; then
  mkdir -p third_party
  git clone --no-checkout https://github.com/AlkaidLab/lsfg-vk-android-legacy.git "$root"
fi
git -C "$root" fetch origin "$revision"
git -C "$root" checkout --detach "$revision"
git -C "$root" submodule update --init --recursive thirdparty/volk
dest=app/src/main/assets/third_party_licenses
mkdir -p "$dest"
cp "$root/LICENSE.md" "$dest/lsfg-vk.txt"
cp "$root/framegen/LICENSE.md" "$dest/lsfg-framegen.txt"
cp "$root/thirdparty/dxbc/LICENSE.md" "$dest/dxbc.txt"
cp "$root/thirdparty/pe-parse/LICENSE" "$dest/pe-parse.txt"
cp "$root/thirdparty/volk/LICENSE.md" "$dest/volk.txt" 2>/dev/null || cp "$root/thirdparty/volk/LICENSE" "$dest/volk.txt"
python3 - "$root/framegen/v3.1_src/lsfg.cpp" <<'PY'
import pathlib,sys
p=pathlib.Path(sys.argv[1]); s=p.read_text()
old="if (!instance.has_value() || !device.has_value())\n        return;\n\n    vkDeviceWaitIdle(device->device.handle());"
new="if (!device.has_value()) { instance.reset(); return; }\n\n    vkDeviceWaitIdle(device->device.handle());"
if old in s: p.write_text(s.replace(old,new,1))
elif new not in s: raise SystemExit("Unexpected upstream finalize")
PY
python3 - "$root/framegen/v3.1_src/lsfg.cpp" <<'PY'
import pathlib,sys
p=pathlib.Path(sys.argv[1]); s=p.read_text()
old="if (!device.has_value()) return;\n    vkDeviceWaitIdle(device->device.handle());"
new="if (!device.has_value()) return;\n    auto result=vkDeviceWaitIdle(device->device.handle());\n    if(result!=VK_SUCCESS) throw LSFG::vulkan_error(result, \"Vulkan device wait failed\");"
if old in s: p.write_text(s.replace(old,new,1))
elif new not in s: raise SystemExit("Unexpected upstream waitIdle")
PY

# Enable supported storage-image features required by the LSFG compute shaders.
python3 - "$root/framegen/src/core/device.cpp" <<'PY'
import pathlib,sys
p=pathlib.Path(sys.argv[1]); s=p.read_text()
old="    const VkDeviceCreateInfo deviceCreateInfo{"
new="""    VkPhysicalDeviceFeatures supportedFeatures{};
    vkGetPhysicalDeviceFeatures(*physicalDevice, &supportedFeatures);
    VkPhysicalDeviceFeatures enabledFeatures{};
    enabledFeatures.shaderStorageImageExtendedFormats = supportedFeatures.shaderStorageImageExtendedFormats;
    enabledFeatures.shaderStorageImageReadWithoutFormat = supportedFeatures.shaderStorageImageReadWithoutFormat;
    enabledFeatures.shaderStorageImageWriteWithoutFormat = supportedFeatures.shaderStorageImageWriteWithoutFormat;
    const VkDeviceCreateInfo deviceCreateInfo{"""
if "VkPhysicalDeviceFeatures enabledFeatures{};" not in s:
    if old not in s: raise SystemExit("Unexpected upstream device")
    s=s.replace(old,new,1)
    old2=".ppEnabledExtensionNames = enabledExtensions.data()"
    if old2 not in s: raise SystemExit("Unexpected upstream features")
    s=s.replace(old2,old2+",\n        .pEnabledFeatures = &enabledFeatures",1)
    p.write_text(s)
PY

# Apply audited AIScaler runtime integration to the pinned MIT dependency.
python3 scripts/patch-lsfg-runtime.py "$root"
