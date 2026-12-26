package com.josywtf.aiscaler;
import java.util.Arrays;
import java.util.Base64;
import java.util.zip.InflaterInputStream;
import java.io.ByteArrayInputStream;
public final class EvidenceCodecTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        check(EvidenceCodec.width(1280,720)==96&&EvidenceCodec.height(1280,720)==54);
        check(EvidenceCodec.width(720,1280)==54&&EvidenceCodec.height(720,1280)==96);
        check(EvidenceCodec.x(5,96)==192&&EvidenceCodec.y(5,54)==54);
        check(EvidenceCodec.due(10,20,EvidenceCodec.INTERVAL,true));
        check(!EvidenceCodec.due(10,20,EvidenceCodec.INTERVAL,false));
        check(!EvidenceCodec.due(10,20,EvidenceCodec.INTERVAL*2,true));
        check(EvidenceCodec.due(20,20,EvidenceCodec.INTERVAL*2,false));
        check(EvidenceCodec.backoff(EvidenceCodec.INTERVAL)==500_000_000L);
        check(EvidenceCodec.backoff(1_500_000_000L)==2_000_000_000L);
        check(EvidenceCodec.backoff(8_000_000_000L)==8_000_000_000L);
        byte[] raw=new byte[96*54*6*4];new java.util.Random(1).nextBytes(raw);
        String payload=EvidenceCodec.encode(raw);
        byte[] restored;try(InflaterInputStream z=new InflaterInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(payload)))){restored=z.readAllBytes();}
        check(Arrays.equals(raw,restored));
        check(!payload.contains("\n"));
    }
}
