package com.josywtf.aiscaler;
public final class QualityPolicyTest {
    private static void require(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    public static void main(String[] args){
        require(AIQuality.MIN==1&&AIQuality.MAX==5&&AIQuality.strength(0)==0f,"five levels and neutral bypass");
        for(int i=1;i<=5;i++){
            require(AIQuality.strength(i)>AIQuality.strength(i-1),"monotonic detail gain");
            require(AIQuality.saturationPercent(i)==100+i*5&&AIQuality.saturationLevel(100+i*5)==i,"saturation round trip");
        }
        require(AIQuality.strength(1)==.20f&&AIQuality.strength(2)==.40f,"low levels preserved");
        require(AIQuality.strength(3)==.70f&&AIQuality.strength(4)==1.00f&&AIQuality.strength(5)==1.35f,"stronger upper levels");
        require(AIQuality.strength(6)==AIQuality.strength(5)&&AIQuality.strength(-1)==0f,"bounded slider");
        require(AIQuality.OUTPUT.contains("return clamp(c+vec3(delta),lo,hi)")&&AIQuality.OUTPUT.contains("1.-smoothstep(.16,.42,range)"),"local bounds and edge protection");
        require(!AIQuality.OUTPUT_BYPASS.contains("c=detail(c,p)")&&AIQuality.OUTPUT.contains("postGrade(clamp(c,0.,1.))"),"neutral output and grade");
        System.out.println("QualityPolicyTest passed");
    }
}
