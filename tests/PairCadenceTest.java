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
        s=new long[]{0,16_666_667L,33_333_334L};
        OriginalCadence.select(s,2,3,8_333_333L,slot,0,c);
        require(c.phase==0f,"no unnecessary synthesis at native output rate");
        s=new long[]{0,33_333_333L,66_666_666L};
        OriginalCadence.select(s,2,3,15*ms,slot,0,c);
        require(c.phase==.5f,"stable 2x midpoint");
        OriginalCadence.select(s,2,3,18*ms,slot,16_666_666L,c);
        require(c.phase==.5f,"midpoint survives cadence jitter");
        s=new long[]{0,50*ms,72*ms};
        OriginalCadence.select(s,2,3,25*ms,slot,0,OriginalCadence.pairLimit(22*ms,slot),c);
        require(c.phase==0f,"reject relative capture gap");
        require(OriginalCadence.pairLimit(22*ms,slot)<50*ms,"relative pair bound");
        long[] early={0,33_333_333L,66_666_666L};
        OriginalCadence.selectDouble(early,2,3,0,slot,0,60*ms,c);
        require(c.phase==0f&&c.a==0,"midpoint waits until target time");
        // Simulate phase offset/jitter that previously yielded two synthetic slots per pair.
        long[] ring={0,33_333_333L,66_666_666L};
        OriginalCadence.selectDouble(ring,2,3,11*ms,slot,0,60*ms,c);
        require(c.phase==.5f&&c.a==0&&c.b==1,"one midpoint despite phase drift");
        OriginalCadence.selectDouble(ring,2,3,27*ms,slot,c.time,60*ms,c);
        require(c.phase==0f&&c.a==1,"mandatory original after midpoint");
        OriginalCadence.selectDouble(ring,2,3,44*ms,slot,c.time,60*ms,c);
        require(c.phase==.5f&&c.a==1&&c.b==2,"next pair midpoint");
        OriginalCadence.selectDouble(ring,2,3,61*ms,slot,c.time,60*ms,c);
        require(c.phase==0f&&c.a==2,"second mandatory original");
        OriginalCadence.selectDouble(ring,2,3,80*ms,slot,c.time,60*ms,c);
        require(c.phase==0f&&c.a==2,"underrun holds newest real");
        ring=new long[]{100*ms,133*ms,166*ms};
        OriginalCadence.selectDouble(ring,2,3,100*ms,slot,80*ms,60*ms,c);
        require(c.phase==0f&&c.a==0,"ring rollover catches up to real frame");
        ring=new long[]{0,67*ms,100*ms};
        OriginalCadence.selectDouble(ring,2,3,67*ms,slot,0,55*ms,c);
        require(c.phase==0f&&c.a==1,"no midpoint across missed source frame");
        require(OriginalCadence.doubleRate(33_333_333,slot)&&!OriginalCadence.doubleRate(22_222_222,slot),"45 to 60 uses general policy");
        System.out.println("PairCadenceTest passed");
    }
}
