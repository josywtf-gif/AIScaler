package com.josywtf.aiscaler;
public final class FrameShaderDump {
    public static void main(String[] args) throws Exception {
        java.nio.file.Path dir=java.nio.file.Path.of(args[0]);java.nio.file.Files.createDirectories(dir);
        for(String name:new String[]{"LUMA","PYRAMID","CAMERA","MOTION","MID","REFINE","SYNTH"})
            java.nio.file.Files.writeString(dir.resolve(name+".frag"),(String)AIFrameGen.class.getDeclaredField(name).get(null));
    }
}
