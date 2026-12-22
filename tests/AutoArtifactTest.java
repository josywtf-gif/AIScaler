package com.josywtf.aiscaler;
import java.util.Arrays;
public final class AutoArtifactTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static byte[] uniform(){byte[] d=new byte[32*24*4];for(int i=0;i<d.length;i+=4){d[i]=(byte)100;d[i+2]=(byte)100;d[i+3]=(byte)100;}return d;}
    public static void main(String[] args){
        byte[] d=uniform();check(AutoArtifact.probe(d,32,24,true).flags==0);
        d[0]=0;check((AutoArtifact.probe(d,32,24,true).flags&AutoArtifact.DARK)!=0);
        check(AutoArtifact.probe(d,32,24,false).flags==0);
        d=uniform();d[0]=(byte)240;check((AutoArtifact.probe(d,32,24,true).flags&AutoArtifact.BRIGHT)!=0);
        d=uniform();d[0]=101;d[4]=101;check((AutoArtifact.probe(d,32,24,true).flags&AutoArtifact.TINT)!=0);
        d=uniform();for(int i=0;i<32*4;i+=4)d[i]=40;
        check((AutoArtifact.probe(d,32,24,true).flags&AutoArtifact.BAND)!=0);
        d=uniform();for(int i=0;i<32*4;i+=4){d[i]=40;d[i+2]=40;d[i+3]=40;}
        check(AutoArtifact.probe(d,32,24,true).flags==0);
        check(AutoArtifact.tiles(new byte[]{0,0,9,0},true)==AutoArtifact.COPY);
        check(AutoArtifact.tiles(new byte[]{33,0,41,0},false)==(AutoArtifact.DARK|AutoArtifact.BRIGHT));
        check(AutoArtifact.tiles(new byte[]{0,0,0,0},true)==0);
        check(AutoArtifact.label(0).equals("none"));
    }
}
