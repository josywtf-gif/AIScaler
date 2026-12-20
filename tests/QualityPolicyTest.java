package com.josywtf.aiscaler;

public final class QualityPolicyTest {
    private static void require(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    public static void main(String[] args){
        String s=AIQuality.SHADER;
        require(AIQuality.MIN==0&&AIQuality.MAX==5&&AIQuality.SLIDER_CURVE==1.0,"linear quality slider");
        for(int i=1;i<=5;i++){require(AIQuality.saturationPercent(i)==100+i*5,"five saturation levels");require(AIQuality.saturationLevel(100+i*5)==i,"saturation round trip");}
        require(AIQuality.saturationLevel(130)==5&&AIQuality.saturationLevel(100)==1,"legacy saturation bounds");
        require(s.contains("if(sat==1.)return clamp(result,0.,1.);"),"neutral saturation bypass");
        require(s.contains("if(q>0.)")&&s.contains("(c-blur)*(2.8*q*gate)"),"quality off bypass and linear gain");
        require(s.split("qualitySample\\(",-1).length-1==4,"four neighbors plus one center sample");
        require(s.contains("1.-edge")&&s.contains(".12*q*edge"),"edge protection and smoothing");
        require(s.contains("result=clamp(base+delta,lo-margin,hi+margin)"),"bounded per-channel detail");
        require(AIQuality.OUTPUT.contains("if(uUpscale>.5)")&&AIQuality.OUTPUT.contains("c=reconstruct(p,uStep,uQuality)")&&AIQuality.OUTPUT.contains("c=enhance(qualitySample(p),p,uStep,uQuality,uSat)")&&AIQuality.OUTPUT.contains("postGrade(c)"),"independent paths and one color output");
        require(AIQuality.UPSCALE.split("qualitySample\\(",-1).length-1==4,"four-tap reconstruction with or without Quality");
        require(AIQuality.UPSCALE.contains("(a-b-c+d)*direction")&&AIQuality.UPSCALE.contains("lo-margin,hi+margin"),"bounded directional interpolation");
        require(s.contains("min(range*.45,vec3(.045))*q*gate"),"texture-only headroom is bounded");
        System.out.println("QualityPolicyTest passed (shader policy and math, not GPU rendering)");
    }
}
