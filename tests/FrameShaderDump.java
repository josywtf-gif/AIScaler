package com.josywtf.aiscaler;
public final class FrameShaderDump {
    public static void main(String[] args) throws Exception {
        java.nio.file.Path dir=java.nio.file.Path.of(args[0]);java.nio.file.Files.createDirectories(dir);
        for(String name:new String[]{"LUMA","PYRAMID","CAMERA","MOTION","MID","REFINE","SYNTH"})
            java.nio.file.Files.writeString(dir.resolve(name+".frag"),(String)AIFrameGen.class.getDeclaredField(name).get(null));
        java.nio.file.Files.writeString(dir.resolve("IDENTITY.frag"),FrameIdentity.FRAGMENT);
        java.nio.file.Files.writeString(dir.resolve("PACKED_CROP.frag"),ContentCropPolicy.PACKED_FRAGMENT.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
    }
}
