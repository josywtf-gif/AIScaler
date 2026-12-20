package com.josywtf.aiscaler;

public final class QualityPolicyTest {
    private static void require(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    public static void main(String[] args){
        String s=AIQuality.SHADER;
        require(AIQuality.MIN==0&&AIQuality.MAX==5&&AIQuality.SLIDER_CURVE==1.0,"linear quality slider");
        for(int i=1;i<=5;i++){require(AIQuality.saturationPercent(i)==100+i*5,"five saturation levels");require(AIQuality.saturationLevel(100+i*5)==i,"saturation round trip");}
        require(AIQuality.saturationLevel(130)==5&&AIQuality.saturationLevel(100)==1,"legacy saturation bounds");
        require(s.contains("if(sat==1.)return clamp(result,0.,1.);"),"neutral saturation bypass");
        require(s.contains("if(q>0.)")&&s.contains("detail*2.8*q*gate"),"quality off bypass and linear gain");
        require(s.split("qualitySample\\(",-1).length-1==4,"four neighbors plus one center sample");
        require(s.contains("1.-edge")&&s.contains(".18*q*edge"),"edge protection and smoothing");
        require(s.contains("vec3 down=base-lo,up=hi-base"),"bounded common RGB offset");
        require(AIQuality.OUTPUT.contains("postGrade(enhance(c,p,uStep,uQuality,uSat))"),"one output shader");
        // Common RGB offsets preserve channel differences and the local bounds.
        java.util.Random random=new java.util.Random(917);
        for(int i=0;i<10000;i++){
            double[] lo=new double[3],hi=new double[3],sr=new double[3];
            double lower=1,upper=1;
            for(int j=0;j<3;j++){
                lo[j]=random.nextDouble();hi[j]=lo[j]+random.nextDouble()*(1-lo[j]);
                sr[j]=lo[j]+random.nextDouble()*(hi[j]-lo[j]);
                lower=Math.min(lower,sr[j]-lo[j]);upper=Math.min(upper,hi[j]-sr[j]);
            }
            double d=Math.max(-lower,Math.min(upper,random.nextDouble()*.17-.085));
            for(int j=0;j<3;j++)require(sr[j]+d>=lo[j]-1e-12&&sr[j]+d<=hi[j]+1e-12,"no RGB overshoot");
            require(Math.abs(((sr[0]+d)-(sr[1]+d))-(sr[0]-sr[1]))<1e-12,"chroma difference preserved");
        }
        System.out.println("QualityPolicyTest passed (shader policy and math, not GPU rendering)");
    }
}
