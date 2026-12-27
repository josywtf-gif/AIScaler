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
        require(AIQuality.strength(3)==.78f&&AIQuality.strength(4)==1.10f&&AIQuality.strength(5)==1.50f,"stronger upper levels");
        require(AIQuality.strength(6)==AIQuality.strength(5)&&AIQuality.strength(-1)==0f,"bounded slider");
        require(AIQuality.OUTPUT.contains("return clamp(c+vec3(delta),lo,hi)")&&AIQuality.OUTPUT.contains("1.-smoothstep(.16,.42,range)"),"local bounds and edge protection");
        require(!AIQuality.OUTPUT_BYPASS.contains("c=detail(c,p)")&&AIQuality.OUTPUT.contains("postGrade(clamp(c,0.,1.))"),"neutral output and grade");
        require(AIQuality.mode(-1)==AIQuality.ADRENO&&AIQuality.mode(99)==AIQuality.ADRENO&&AIQuality.mode(1)==AIQuality.UNIVERSAL,"compatible quality mode");
        require(AIQuality.universalStrength(0)==0f&&AIQuality.universalStrength(5)==1f&&AIQuality.universalStrength(6)==1f&&AIQuality.universalStrength(-1)==0f,"universal bounds");
        for(int i=1;i<=5;i++)require(AIQuality.universalStrength(i)>AIQuality.universalStrength(i-1),"universal five levels");
        require(!AIQuality.UNIVERSAL_OUTPUT.equals(AIQuality.OUTPUT)&&AIQuality.UNIVERSAL_OUTPUT.contains("1.-smoothstep(.10,.30,edge)")&&AIQuality.UNIVERSAL_OUTPUT.contains("return clamp(c+vec3(delta),lo,hi)"),"independent portable shader and local bounds");
        require(AIQuality.selectedLevel(3,false)==0&&AIQuality.selectedLevel(0,true)==1&&AIQuality.selectedLevel(4,true)==4,"legacy switch migration");
        require(AIQuality.selectedLevel(-1,null)==0&&AIQuality.selectedLevel(9,null)==5,"new slider bounds");
        for(int i=0;i<=5;i++)require(AIQuality.selectedLevel(i,null)==i,"zero and all five levels preserved");
        require(AIQuality.selectedLevel(AIQuality.OFF,null)==0&&AIQuality.strength(AIQuality.OFF)==0f&&AIQuality.universalStrength(AIQuality.OFF)==0f,"zero disables both algorithms");
        System.out.println("QualityPolicyTest passed");
    }
}
