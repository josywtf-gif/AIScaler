package com.josywtf.aiscaler;
public final class FrameShaderDump {
    public static void main(String[] args) throws Exception {
        java.nio.file.Path dir=java.nio.file.Path.of(args[0]);java.nio.file.Files.createDirectories(dir);
        for(String name:new String[]{"LUMA","PYRAMID","PYRAMID_FAST","CAMERA","MOTION","MID","REFINE","SYNTH","SIMPLE_SYNTH"}){
            String source=(String)AIFrameGen.class.getDeclaredField(name).get(null);
            java.nio.file.Files.writeString(dir.resolve(name+".frag"),source);
            if(!name.equals("SIMPLE_SYNTH"))java.nio.file.Files.writeString(dir.resolve(name+"_ES3.frag"),AIFrameGen.motionShader(source,true));
        }
        for(String name:new String[]{"FEATURES_ES3","SEARCH_ES3","SMOOTH_ES3","SCENE_ES3"})java.nio.file.Files.writeString(dir.resolve(name+".frag"),(String)AIFrameGen.class.getDeclaredField(name).get(null));
        java.nio.file.Files.writeString(dir.resolve("TILE_TRACE.frag"),AIFrameGen.TILE_TRACE);
        java.nio.file.Files.writeString(dir.resolve("SYNTH_ES31.comp"),AIFrameGen.computeSynthesis());
        java.nio.file.Files.writeString(dir.resolve("RGBA_COPY_ES3.frag"),AIFrameGen.RGBA_COPY_ES3);
        java.nio.file.Files.writeString(dir.resolve("POST.frag"),"precision highp float;varying vec2 vUV;uniform sampler2D image;"+PostProcess.GLSL+"void main(){gl_FragColor=vec4(postGrade(texture2D(image,vUV).rgb),1.);}");
        StringBuilder strengths=new StringBuilder();for(int i=0;i<=AIQuality.MAX;i++)strengths.append(AIQuality.strength(i)).append('\n');
        java.nio.file.Files.writeString(dir.resolve("QUALITY_STRENGTHS.txt"),strengths.toString());
        java.nio.file.Files.writeString(dir.resolve("OUTPUT.frag"),AIQuality.OUTPUT.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
        java.nio.file.Files.writeString(dir.resolve("OUTPUT_BYPASS.frag"),AIQuality.OUTPUT_BYPASS.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
        java.nio.file.Files.writeString(dir.resolve("IDENTITY.frag"),FrameIdentity.FRAGMENT);
        java.nio.file.Files.writeString(dir.resolve("PACKED_CROP.frag"),ContentCropPolicy.PACKED_FRAGMENT.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D"));
    }
}
