package com.josywtf.aiscaler;

public final class QualityPolicyTest {
    private static void require(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    public static void main(String[] args){
        String s=AIQuality.SHADER;
        require(AIQuality.MIN==0&&AIQuality.MAX==5&&AIQuality.SLIDER_CURVE==1.0,"linear quality slider");
        for(int i=1;i<=5;i++){require(AIQuality.saturationPercent(i)==100+i*5,"five saturation levels");require(AIQuality.saturationLevel(100+i*5)==i,"saturation round trip");}
        require(AIQuality.saturationLevel(130)==5&&AIQuality.saturationLevel(100)==1,"legacy saturation bounds");
        require(s.contains("if(sat==1.)return clamp(result,0.,1.);"),"neutral saturation bypass");
        require(s.contains("float k=max(0.,1.-distance2);float w=k*k;"),"positive reconstruction weights");
        require(s.contains("vec3 tensor=vec3(0.)")&&s.contains("anisotropy")&&s.contains("vec3 antialias=")&&s.contains("vec2 metric=vec2(inv2.y,inv2.x-inv2.y)"),"directional subpixel anti-aliasing");
        require(s.contains("clamp(sum/max(w,.0001),lo,hi)")&&s.contains("vec3 enhanced=sr+vec3(clamp(delta,-lower,upper))"),"local RGB bounds and common luminance offset");
        require(s.contains("(1.-.72*coherent)")&&s.contains("(1.-.32*smoothstep(.22,.60,contrast))"),"suppress sharpening at coherent edges");
        require(s.contains("*(1.-.25*smoothstep(.35,.85,contrast))"),"limit AA on strong contrast");
        require(!s.contains("AQ_HALO_LIMIT")&&!s.contains("lo-margin")&&!s.contains("hi+margin")&&!s.contains("float shaped="),"no extrapolated halos or contour steepening");
        require(s.contains("if(q>0.)")&&s.contains("result=mix(c,enhanced,q)"),"off bypass and gradual quality");
        require(s.contains("float fine=lum(c-reconstruction)")&&s.contains("fine*AQ_FINE_GAIN*q"),"two spatial detail bands");
        require(s.split("qualitySample\\(",-1).length-1==12,"exactly twelve source taps inside enhancement; caller adds center sample");
        require(s.contains("vec3 antialias=reconstruction;"),"reuse reconstruction, no second sampling footprint");
        // Verify the quadratic metric is nonnegative and equal to the
        // normal/tangent form at several angles, offsets and coherences.
        for(int a=0;a<16;a++)for(int q=0;q<=10;q++)for(int x=-4;x<=4;x++)for(int y=-4;y<=4;y++){
            double angle=a*Math.PI/8, nx=Math.cos(angle),ny=Math.sin(angle),c=q/10.;
            double iso=1/(1.18*1.18), n=iso*(1-c)+c/(1.15*1.15),t=iso*(1-c)+c/(2.05*2.05);
            double dx=x/4.,dy=y/4.,p=dx*nx+dy*ny,z=-dx*ny+dy*nx;
            double m=(dx*dx+dy*dy)*t+p*p*(n-t);
            require(m>=-1e-12&&Math.abs(m-(p*p*n+z*z*t))<1e-12,"positive equivalent metric");
        }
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
