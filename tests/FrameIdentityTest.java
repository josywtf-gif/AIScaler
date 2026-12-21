package com.josywtf.aiscaler;
public final class FrameIdentityTest {
    private static void expect(boolean expected,long[] stamps,long[] edges,long a,long b){
        if(FrameIdentity.same(stamps,edges,a,b)!=expected)throw new AssertionError(a+" vs "+b);
    }
    public static void main(String[] args){
        long u=FrameIdentity.UNKNOWN;
        long[] stamps={50,20,30,40},edges={40,u,20,30};
        expect(true,stamps,edges,20,50);
        expect(true,stamps,edges,50,20);
        expect(true,stamps,edges,30,30);
        expect(false,stamps,edges,u,u);
        edges[2]=u;expect(false,stamps,edges,20,50);
        expect(true,stamps,edges,30,50);
        // The predecessor stamp is valid even after its texture slot is reused.
        stamps[1]=60;edges[1]=50;
        expect(true,stamps,edges,40,60);
        expect(false,stamps,edges,20,60);
        edges[2]=40;expect(false,stamps,edges,20,60);
        // Nonzero buffer offset, odd width/height and magenta row padding.
        int w=69,h=13,stride=288,base=7;
        java.nio.ByteBuffer src=java.nio.ByteBuffer.allocateDirect(base+stride*h);
        java.nio.ByteBuffer gpu=java.nio.ByteBuffer.allocate(FrameStrip.W*FrameStrip.H*4);
        for(int i=base;i<src.limit();i+=4)src.putInt(i,0xff00ffff);
        src.position(base);
        for(int y=0;y<FrameStrip.H;y++)for(int x=0;x<FrameStrip.W;x++){
            int v=(10*y+x)%128;
            int pixel=v*0x01010100;
            src.putInt(base+(h-1-(h-FrameStrip.H)/2-y)*stride+((w-FrameStrip.W)/2+x)*4,pixel|255);
            gpu.putInt(pixel);
        }
        String strip=FrameStrip.cpu(src,w,h,stride);
        if(!strip.equals(FrameStrip.summary(gpu,0,FrameStrip.W*4))||!strip.endsWith("/0/0")||src.position()!=base)
            throw new AssertionError("strip orientation, padding or alpha");
        gpu.putInt(0,0xff00ffff);gpu.putInt(4,0xffffffff);
        if(!FrameStrip.summary(gpu,0,FrameStrip.W*4).endsWith("/1/1"))throw new AssertionError("color counters");
        FrameStrip history=new FrameStrip();
        for(int i=0;i<10;i++)history.record(i,"s"+i);
        if(!history.lookup(1).equals("na")||!history.lookup(8).equals("s8"))throw new AssertionError("stale PTS");
        System.out.println("Exact frame identity policy passed");
    }
}
