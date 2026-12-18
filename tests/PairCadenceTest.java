package com.josywtf.aiscaler;
public final class PairCadenceTest {
    static void require(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    public static void main(String[] args){
        long ms=1_000_000L,slot=16_666_667L;OriginalCadence.Choice c=new OriginalCadence.Choice();
        long[] s={0,33_333_333L,66_666_666L};
        OriginalCadence.select(s,2,3,slot,slot,0,c);
        require(c.a==0&&c.b==1&&Math.abs(c.phase-.5f)<.01,"30 to 60 midpoint");
        OriginalCadence.select(s,2,3,33_333_333L,slot,slot,c);
        require(c.a==1&&c.b==1,"original wins");
        s=new long[]{0,22_222_222L,44_444_444L};
        OriginalCadence.select(s,2,3,slot,slot,0,c);
        require(c.a==1&&c.b==1,"45 to 60 original near slot");
        OriginalCadence.select(s,2,3,2*slot,slot,22_222_222L,c);
        require(c.a==1&&c.b==2,"45 to 60 missing slot");
        s=new long[]{0,100*ms,133*ms};
        OriginalCadence.select(s,2,3,50*ms,slot,0,c);
        require(c.phase==0f,"no synth across gap");
        require(OriginalCadence.delay(33_333_333L,slot)==33_333_333L,"one period delay");
        require(OriginalCadence.nextDue(100*ms,111*ms,slot)==100*ms+slot,"no vsync drift");
        System.out.println("PairCadenceTest passed");
    }
}
