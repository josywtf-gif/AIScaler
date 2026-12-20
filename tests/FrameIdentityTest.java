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
        System.out.println("Exact frame identity policy passed");
    }
}
