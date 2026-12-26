package com.josywtf.aiscaler;
public final class ThermalGuardTest {
    private static void require(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        ThermalGuard g=new ThermalGuard();require(g.accuracy(100)==100&&!g.bypass());
        g.observeTemperature(2,0);require(g.accuracy(100)==80&&g.accuracy(25)==20&&!g.bypass());
        require(g.canPrepare(100,80)&&g.canPrepare(25,20)&&!g.canPrepare(100,100)&&!g.canPrepare(75,80));
        g.observeTemperature(3,1000);require(g.bypass()&&!g.canPrepare(100,80));
        g.observeTemperature(1,2000);g.observeTemperature(1,16999);require(g.bypass());
        g.observeTemperature(1,17000);require(!g.bypass()&&g.accuracy(100)==80);
        g.observeTemperature(1,32000);require(g.level()==0&&g.canPrepare(100,100)&&!g.canPrepare(100,80));
        for(int i=0;i<3;i++)g.observeGpu(20,16,33000+i);require(g.bypass());
        for(int i=0;i<7;i++)g.observeGpu(5,16,34000+i*1000);require(!g.bypass());
        System.out.println("Thermal guard passed");
    }
}
