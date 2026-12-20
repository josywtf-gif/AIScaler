package com.josywtf.aiscaler;
public final class QualityPolicyTest {
    private static void require(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    public static void main(String[] args){
        require(AIQuality.MIN==0&&AIQuality.MAX==5&&AIQuality.strength(0)==0f,"zero bypass");
        for(int i=1;i<=5;i++){
            require(AIQuality.stops(i)==(5-i)*.5f,"GameNative stops");
            require(Math.abs(AIQuality.strength(i)-Math.pow(2.,-(5-i)*.5))<1e-6,"RCAS attenuation");
            require(AIQuality.saturationPercent(i)==100+i*5&&AIQuality.saturationLevel(100+i*5)==i,"saturation round trip");
            require(AIQuality.needsEasu(i,2400,1080,1280,720),"native upscale");
            require(!AIQuality.needsEasu(i,1280,720,1280,720),"1:1 RCAS only");
            require(!AIQuality.needsEasu(i,960,540,1280,720),"no EASU downscale");
        }
        require(!AIQuality.needsEasu(0,2400,1080,1280,720),"off EASU bypass");
        require(AIQuality.needsEasu(1,1280,720,1100,600),"cropped source can upscale");
        require(AIQuality.EASU.split("tap\\(sum,weight",-1).length-1==12,"EASU 12-tap kernel");
        require(AIQuality.OUTPUT.contains("if(uQuality>0.)c=rcas(c,p)")&&AIQuality.OUTPUT.contains("postGrade(clamp(c,0.,1.))"),"RCAS bypass and final grade");
        require(AIQuality.OUTPUT.contains("smoothstep(.35,1.4,range)"),"edge-adaptive sharpening");
        float scale=AIQuality.easuScale(2510,1156,1280,720);
        require(scale<1f&&2510*scale>=1280&&1156*scale>=720&&Math.abs(2510.*1156*scale*scale-1600.*900)<2.,"bounded SR target");
        require(AIQuality.easuScale(1600,900,1280,720)==1f,"900p untouched");
        require(AIQuality.easuScale(1920,1080,1280,720)<1f,"1080p bounded");
        require(AIQuality.QUALITY_PROBE.contains("clipped")&&AIQuality.OUTPUT.contains("uGenerated*.45"),"quality diagnostic and synthetic edge protection");
        require(!AIQuality.OUTPUT_BYPASS.contains("c=rcas(c,p)")&&AIQuality.OUTPUT_BYPASS.contains("postGrade(clamp(c,0.,1.))"),"dedicated quality bypass");
        require(AIQuality.sgsrScale(1600,900,1280,720,false)==1f,"normal SGSR 900p");
        require(Math.abs(AIQuality.sgsrScale(1600,900,1280,720,true)-.8f)<1e-6,"thermal SGSR 720p");
        require(AIQuality.SGSR.contains("gsrWeight")&&AIQuality.SGSR.contains("uGenerated")&&AIQuality.SGSR.contains("float boost=gain*detail"),"SGSR integrated adaptive sharpness and generated limiter");
        System.out.println("QualityPolicyTest passed");
    }
}
