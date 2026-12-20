package com.josywtf.aiscaler;
public final class FrameShaderDump {
    public static void main(String[] args) throws Exception {
        java.nio.file.Path dir=java.nio.file.Path.of(args[0]);java.nio.file.Files.createDirectories(dir);
        for(String name:new String[]{"LUMA","PYRAMID","PYRAMID_FAST","CAMERA","MOTION","MID","REFINE","SYNTH"})
            java.nio.file.Files.writeString(dir.resolve(name+".frag"),(String)AIFrameGen.class.getDeclaredField(name).get(null));
        java.nio.file.Files.writeString(dir.resolve("POST.frag"),"precision highp float;varying vec2 vUV;uniform sampler2D image;"+PostProcess.GLSL+"void main(){gl_FragColor=vec4(postGrade(texture2D(image,vUV).rgb),1.);}");
        java.nio.file.Files.writeString(dir.resolve("OUTPUT.frag"),AIQuality.OUTPUT.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
        java.nio.file.Files.writeString(dir.resolve("OUTPUT_BYPASS.frag"),AIQuality.OUTPUT_BYPASS.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
        java.nio.file.Files.writeString(dir.resolve("EASU.frag"),AIQuality.EASU.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
        java.nio.file.Files.writeString(dir.resolve("QUALITY_PROBE.frag"),AIQuality.QUALITY_PROBE.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
        java.nio.file.Files.writeString(dir.resolve("SGSR.frag"),AIQuality.SGSR.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
        java.nio.file.Files.writeString(dir.resolve("SGSR_PROBE.frag"),AIQuality.SGSR_PROBE.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
        java.nio.file.Files.writeString(dir.resolve("IDENTITY.frag"),FrameIdentity.FRAGMENT);
        java.nio.file.Files.writeString(dir.resolve("PACKED_CROP.frag"),ContentCropPolicy.PACKED_FRAGMENT.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
    }
}
