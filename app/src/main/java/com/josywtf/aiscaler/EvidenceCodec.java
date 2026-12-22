package com.josywtf.aiscaler;

import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.zip.DeflaterOutputStream;

// Lossless, self-describing data for offline diagnosis. Never called on the GL thread.
final class EvidenceCodec {
    static final int COLS=3,ROWS=2,MAX_EDGE=96;
    static final long INTERVAL=250_000_000L;
    static int width(int w,int h){return Math.max(1,(int)Math.round(MAX_EDGE*(double)w/Math.max(1,Math.max(w,h))));}
    static int height(int w,int h){return Math.max(1,(int)Math.round(MAX_EDGE*(double)h/Math.max(1,Math.max(w,h))));}
    static int x(int stage,int w){return stage%COLS*w;}
    static int y(int stage,int h){return stage/COLS*h;}
    static String encode(byte[] bytes) throws java.io.IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(DeflaterOutputStream zip=new DeflaterOutputStream(out)){zip.write(bytes);}
        return Base64.getEncoder().encodeToString(out.toByteArray());
    }
    private EvidenceCodec(){}
}
