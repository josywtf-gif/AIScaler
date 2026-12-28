package com.josywtf.aiscaler;
public final class UpscalePolicyTest {
    public static void main(String[] args){
        if(UpscaleGeometry.SOURCE_RESOLUTION!=720)throw new AssertionError("720p short edge");
        for(int[] geometry:new int[][]{{1280,720,1280,720},{1920,1080,1280,720},{2400,1080,1600,720},{1080,2400,720,1600},{720,1280,720,1280},{2510,1156,1568,720},{1156,2510,720,1568},{2560,1440,1280,720},{2000,2000,720,720},{4000,1000,2560,640}}){
            int[] output=UpscaleGeometry.outputSize(geometry[0],geometry[1]);
            if(!java.util.Arrays.equals(output,new int[]{geometry[2],geometry[3]}))throw new AssertionError("aspect-preserving output "+java.util.Arrays.toString(output));
            int[] expected={geometry[2],geometry[3],240};
            if(!java.util.Arrays.equals(UpscaleGeometry.size(geometry[0],geometry[1],240),expected))throw new AssertionError("matching capture geometry");
            if(!java.util.Arrays.equals(UpscaleGeometry.outputSize(output[0],output[1]),output))throw new AssertionError("stable resolution");
            if(!java.util.Arrays.equals(UpscaleGeometry.orient(output[0],output[1],geometry[0]>=geometry[1]),output))throw new AssertionError("same orientation retains session size");
            if(!java.util.Arrays.equals(UpscaleGeometry.orient(output[0],output[1],geometry[0]<geometry[1]),new int[]{output[1],output[0]}))throw new AssertionError("rotation only swaps axes");
            if(UpscaleGeometry.size(geometry[0],geometry[1],60)[2]!=72)throw new AssertionError("minimum DPI");
            if(UpscaleGeometry.size(geometry[0],geometry[1],500)[2]!=480)throw new AssertionError("maximum DPI");
        }
        for(int[] geometry:new int[][]{{2510,1156,1296,600},{1156,2510,600,1296},{1920,1080,1072,600},{1080,1920,600,1072},{2400,1080,1328,600},{2000,2000,600,600},{4000,1000,2400,600}}){
            int[] output=UpscaleGeometry.outputSize(geometry[0],geometry[1],600);
            if(!java.util.Arrays.equals(output,new int[]{geometry[2],geometry[3]}))throw new AssertionError("600p aspect-preserving geometry");
            if(!java.util.Arrays.equals(UpscaleGeometry.orient(output[0],output[1],geometry[0]<geometry[1]),new int[]{output[1],output[0]}))throw new AssertionError("600p rotation retains selected size");
            if(!java.util.Arrays.equals(UpscaleGeometry.outputSize(output[0],output[1],600),output))throw new AssertionError("600p stable resolution");
        }
        for(int[] geometry:new int[][]{{2510,1156,1168,540},{1156,2510,540,1168},{1920,1080,960,540},{1080,1920,540,960},{2400,1080,1200,540},{2000,2000,540,540},{4000,1000,2160,540}}){
            int[] output=UpscaleGeometry.outputSize(geometry[0],geometry[1],540);
            if(!java.util.Arrays.equals(output,new int[]{geometry[2],geometry[3]}))throw new AssertionError("540p aspect-preserving geometry "+java.util.Arrays.toString(output));
            if(!java.util.Arrays.equals(UpscaleGeometry.orient(output[0],output[1],geometry[0]<geometry[1]),new int[]{output[1],output[0]}))throw new AssertionError("540p rotation retains selected size");
            if(!java.util.Arrays.equals(UpscaleGeometry.outputSize(output[0],output[1],540),output))throw new AssertionError("540p stable resolution");
        }
        if(!java.util.Arrays.equals(UpscaleGeometry.outputSize(0,0,540),new int[]{960,540}))throw new AssertionError("540p fallback");
        for(int resolution:new int[]{480,540,600,720}){
            int landscape=resolution==480?848:resolution==540?960:resolution==600?1072:1280;
            if(UpscaleGeometry.normalize(resolution)!=resolution)throw new AssertionError("new capture selection");
            if(!java.util.Arrays.equals(UpscaleGeometry.outputSize(1920,1080,resolution),new int[]{landscape,resolution}))throw new AssertionError("new 16:9 capture");
            for(int[] source:new int[][]{{2510,1156},{1156,2510},{1920,1080},{1080,1920},{2000,2000}}){
                int[] out=UpscaleGeometry.outputSize(source[0],source[1],resolution);
                if(Math.min(out[0],out[1])!=resolution)throw new AssertionError("new short edge");
                if(!java.util.Arrays.equals(UpscaleGeometry.outputSize(out[0],out[1],resolution),out))throw new AssertionError("new stable geometry");
                if(!java.util.Arrays.equals(UpscaleGeometry.orient(out[0],out[1],source[0]<source[1]),new int[]{out[1],out[0]}))throw new AssertionError("new rotation");
            }
        }
        if(UpscaleGeometry.normalize(360)!=480||UpscaleGeometry.normalize(1080)!=720)throw new AssertionError("removed capture selection migration");
        for(int[] source:new int[][]{{4000,1000},{0,0},{2400,1080},{1080,2400}}){
            if(!java.util.Arrays.equals(UpscaleGeometry.outputSize(source[0],source[1],1080),UpscaleGeometry.outputSize(source[0],source[1],720)))throw new AssertionError("1080p migration geometry");
            if(!java.util.Arrays.equals(UpscaleGeometry.outputSize(source[0],source[1],360),UpscaleGeometry.outputSize(source[0],source[1],480)))throw new AssertionError("360p migration geometry");
        }
        for(int invalid:new int[]{0,900,1440,-1}){
            if(UpscaleGeometry.normalize(invalid)!=720)throw new AssertionError("legacy resolution fallback");
        }
        if(!java.util.Arrays.equals(UpscaleGeometry.outputSize(2510,1156,720),UpscaleGeometry.outputSize(2510,1156)))throw new AssertionError("default geometry retained");
        if(!java.util.Arrays.equals(UpscaleGeometry.outputSize(0,0,600),new int[]{1072,600}))throw new AssertionError("600p fallback");
        if(!java.util.Arrays.equals(UpscaleGeometry.presentationSize(1280,720,1080,false),new int[]{1280,720}))throw new AssertionError("normal unchanged");
        if(!java.util.Arrays.equals(UpscaleGeometry.presentationSize(1280,720,1080,true),new int[]{1920,1080}))throw new AssertionError("FSR 1080p output");
        if(!java.util.Arrays.equals(UpscaleGeometry.presentationSize(720,1280,1080,true),new int[]{1080,1920}))throw new AssertionError("FSR portrait output");
        if(!java.util.Arrays.equals(UpscaleGeometry.presentationSize(1920,1080,1440,true),new int[]{1920,1080}))throw new AssertionError("FSR native capture unchanged");
        if(!java.util.Arrays.equals(UpscaleGeometry.presentationSize(960,540,720,true),new int[]{1280,720}))throw new AssertionError("FSR physical limit");
        // Screenshot regressions: about 6% and 12% side bars, with the
        // equally scaled picture aligned to the top of the output.
        if(!ContentCropPolicy.centeredInset(new int[]{30,30,30,0},512,256))throw new AssertionError("narrow inset");
        if(!ContentCropPolicy.centeredInset(new int[]{60,60,60,0},512,256))throw new AssertionError("wide inset");
        if(ContentCropPolicy.centeredInset(new int[]{30,30,3,0},512,256))throw new AssertionError("unrelated asymmetric bars");
        if(ContentCropPolicy.centeredInset(new int[]{30,30,-1,0},512,256))throw new AssertionError("ambiguous dark scene");
        if(ContentCropPolicy.centeredInset(new int[]{0,30,30,0},512,256))throw new AssertionError("one-sided margin");
        // 0.9.58 log: a dark scene proposed 19% side margins while retaining
        // the earlier 4.7% vertical margins. Reject the incoherent crop.
        if(ContentCropPolicy.validCrop(new int[]{98,98,12,12},512,256))throw new AssertionError("false zoom in dark scene");
        if(!ContentCropPolicy.validCrop(new int[]{22,22,12,12},512,256))throw new AssertionError("proportional inset");
        if(ContentCropPolicy.validCrop(new int[]{98,98,-1,12},512,256))throw new AssertionError("mixed stale crop");
        if(!ContentCropPolicy.validCrop(new int[]{0,0,0,0},512,256))throw new AssertionError("restore full frame");
        if(!ContentCropPolicy.validCrop(new int[]{30,30,30,0},512,256))throw new AssertionError("top-aligned inset");
        if(!ContentCropPolicy.validCrop(new int[]{0,0,30,30},512,256))throw new AssertionError("letterbox");
        // Regression: top-aligned full-width image, 36% black bottom padding.
        int w=512,h=256,bottom=92;
        java.nio.ByteBuffer probe=java.nio.ByteBuffer.allocate(w*h);
        for(int y=bottom;y<h;y++)for(int x=0;x<w;x++)probe.put(y*w+x,(byte)80);
        int[] bars={ContentCropPolicy.edge(probe,w,h,true,false),ContentCropPolicy.edge(probe,w,h,true,true),
            ContentCropPolicy.edge(probe,w,h,false,false),ContentCropPolicy.edge(probe,w,h,false,true)};
        if(bars[2]<bottom||!ContentCropPolicy.singleBottomInset(bars,h))throw new AssertionError("large bottom inset");
        if(ContentCropPolicy.singleBottomInset(new int[]{0,0,10,0},h))throw new AssertionError("small scene edge");
        if(ContentCropPolicy.singleBottomInset(new int[]{-1,0,92,0},h))throw new AssertionError("ambiguous side");
        if(ContentCropPolicy.singleBottomInset(new int[]{0,0,92,20},h))throw new AssertionError("ambiguous top");
        if(ContentCropPolicy.edge(java.nio.ByteBuffer.allocate(w*h),w,h,false,false)!=-1)throw new AssertionError("black frame");
        // Fullscreen stretch crops only the side margins around the central 16:9 area.
        for(int[] geometry:new int[][]{{1600,720},{1568,720},{1328,600},{1200,540},{2560,640}}){
            float inset=UpscaleGeometry.stretchInset(geometry[0],geometry[1]);
            if(!(inset>0&&inset<.5f)||Math.abs(geometry[0]*(1f-2f*inset)-geometry[1]*16f/9f)>.01f)throw new AssertionError("centered 16:9");
        }
        for(int[] geometry:new int[][]{{1280,720},{960,540},{720,1600},{1000,1000},{0,720},{1600,0},{1024,768}})
            if(UpscaleGeometry.stretchInset(geometry[0],geometry[1])!=0f)throw new AssertionError("no horizontal crop");
        if(Math.abs(UpscaleGeometry.stretchInset(1600,720)-.1f)>1e-6f)throw new AssertionError("touch and UV inset");
        System.out.println("480p / 540p / 600p / 720p capture, migration, output geometry and inset regressions passed");
    }
}
