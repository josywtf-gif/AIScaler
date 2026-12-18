package com.josywtf.aiscaler;

public final class QualityPolicyTest {
    private static void require(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    public static void main(String[] args){
        String s=AIQuality.SHADER;
        require(AIQuality.MIN==0&&AIQuality.MAX==5&&AIQuality.SLIDER_CURVE==1.0,"linear quality slider");
        require(s.contains("float k=max(0.,1.-dot(v,v));float w=k*k;"),"positive reconstruction weights");
        require(s.contains("vec3 tensor=vec3(0.)")&&s.contains("anisotropy")&&s.contains("vec3 antialias="),"directional anti-aliasing");
        require(s.contains("clamp(delta,-lower,upper)")&&s.contains("allLo,allHi"),"bounded sharpening");
        require(s.contains("(1.-smoothstep(.055,.20,contrast))*(1.-coherent)"),"suppress sharpening at strong edges");
        require(!s.contains("AQ_HALO_LIMIT")&&!s.contains("lo-margin")&&!s.contains("hi+margin")&&!s.contains("float shaped="),"no extrapolated halos or contour steepening");
        require(s.contains("if(q>0.)")&&s.contains("result=mix(c,enhanced,q)"),"off bypass and gradual quality");
        System.out.println("QualityPolicyTest passed (shader policy, not GPU rendering)");
    }
}
