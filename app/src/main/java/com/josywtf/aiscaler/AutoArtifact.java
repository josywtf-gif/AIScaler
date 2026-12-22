package com.josywtf.aiscaler;

// Read-only diagnostic evidence; thresholds are candidates, not proof of corruption.
final class AutoArtifact {
    private AutoArtifact(){}
    static final long PROBE_INTERVAL=120_000_000L;
    static final long MIN_TILE_INTERVAL=750_000_000L;
    static final int DARK=1,BRIGHT=2,TINT=4,BAND=8,COPY=16;
    static final class Metrics {
        int dark,bright,tint,band,peakDark,peakBright,peakBand,peakIndex=-1,flags;
        String fields(){return " flags="+flags+" dark_pixels="+dark+" bright_pixels="+bright+" tint_pixels="+tint+" band_groups="+band+
            " dark_peak="+peakDark+" bright_peak="+peakBright+" band_peak="+peakBand+" peak_dark_index="+peakIndex;}
    }
    // Probe RGBA encodes output luma/tint, synth metadata, original A and B luma/tint.
    static Metrics probe(byte[] data,int w,int h,boolean generated){
        Metrics m=new Metrics();
        if(!generated||w<1||h<1||data.length!=(long)w*h*4)return m;
        for(int p=0;p<w*h;p++){
            int i=p*4,y=data[i]&255,a=data[i+2]&255,b=data[i+3]&255;
            if((y&1)!=0&&((a|b)&1)==0)m.tint++;
            y&=254;a&=254;b&=254;
            int dark=Math.min(a,b)-y,bright=y-Math.max(a,b);
            if(dark>=24)m.dark++;
            if(bright>=32)m.bright++;
            if(dark>m.peakDark){m.peakDark=dark;m.peakIndex=p;}
            m.peakBright=Math.max(m.peakBright,bright);
        }
        // An amplified horizontal edge across 8 contiguous samples, beyond both inputs.
        for(int y=1;y<h;y++)for(int x=0;x+8<=w;x+=8){
            int da=0,db=0,df=0;
            for(int j=0;j<8;j++){int i=(y*w+x+j)*4,k=i-w*4;
                da+=Math.abs((data[i+2]&254)-(data[k+2]&254));
                db+=Math.abs((data[i+3]&254)-(data[k+3]&254));
                df+=Math.abs((data[i]&254)-(data[k]&254));}
            int extra=(df-Math.max(da,db))/8;
            m.peakBand=Math.max(m.peakBand,extra);if(extra>=24)m.band++;
        }
        if(m.dark>=2||m.peakDark>=64)m.flags|=DARK;
        if(m.bright>=2||m.peakBright>=64)m.flags|=BRIGHT;
        if(m.tint>=2)m.flags|=TINT;
        if(m.band>0)m.flags|=BAND;
        return m;
    }
    // Full-texture reductions: R=dark excursion, B=copy error or bright excursion.
    static int tiles(byte[] data,boolean copy){
        int flags=0;
        for(int i=0;i+3<data.length;i+=4){
            if(copy){if((data[i+2]&255)>=8)flags|=COPY;}
            else{if((data[i]&255)>=32)flags|=DARK;if((data[i+2]&255)>=40)flags|=BRIGHT;}
        }
        return flags;
    }
    static String label(int flags){
        String s="";
        if((flags&DARK)!=0)s+="dark,";
        if((flags&BRIGHT)!=0)s+="bright,";
        if((flags&TINT)!=0)s+="tint,";
        if((flags&BAND)!=0)s+="band,";
        if((flags&COPY)!=0)s+="copy_delta,";
        return s.isEmpty()?"none":s.substring(0,s.length()-1);
    }
}
