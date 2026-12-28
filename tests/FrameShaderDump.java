package com.josywtf.aiscaler;
public final class FrameShaderDump {
    public static void main(String[] args) throws Exception {
        java.nio.file.Path dir=java.nio.file.Path.of(args[0]);java.nio.file.Files.createDirectories(dir);
        java.nio.file.Files.writeString(dir.resolve("POST.frag"),"precision highp float;varying vec2 vUV;uniform sampler2D image;"+PostProcess.GLSL+"void main(){gl_FragColor=vec4(postGrade(texture2D(image,vUV).rgb),1.);}");
        StringBuilder strengths=new StringBuilder();for(int i=0;i<=AIQuality.MAX;i++)strengths.append(AIQuality.strength(i*20)).append('\n');
        java.nio.file.Files.writeString(dir.resolve("QUALITY_STRENGTHS.txt"),strengths.toString());
        java.nio.file.Files.writeString(dir.resolve("OUTPUT.frag"),AIQuality.OUTPUT.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
        java.nio.file.Files.writeString(dir.resolve("FSR_EASU.frag"),Fsr1Quality.EASU.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
        java.nio.file.Files.writeString(dir.resolve("FSR_RCAS.frag"),Fsr1Quality.OUTPUT.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
        java.nio.file.Files.writeString(dir.resolve("OUTPUT_BYPASS.frag"),AIQuality.OUTPUT_BYPASS.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
        java.nio.file.Files.writeString(dir.resolve("LSFG_SCENE.frag"),LsfgScene.FRAGMENT);
        java.nio.file.Files.writeString(dir.resolve("PACKED_CROP.frag"),ContentCropPolicy.PACKED_FRAGMENT.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
    }
}
