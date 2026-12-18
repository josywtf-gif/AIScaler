package com.josywtf.aiscaler;

import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.media.Image;
import android.media.ImageReader;
import android.opengl.GLES20;
import android.opengl.Matrix;
import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import java.nio.ByteBuffer;

/** Diagnostic RGBA capture path. GL-thread ownership of images and texture upload. */
final class RgbaCapture implements AutoCloseable {
    final ImageReader reader;
    private final int width,height;
    private ByteBuffer packed;
    private static final int UNPACK_ROW_LENGTH=0x0CF2;
    private boolean rowLengthSupported;private int rowStride,directRows,packedRows,uploads;private long acquireMax,packMax,uploadMax;

    RgbaCapture(int w,int h,ImageReader.OnImageAvailableListener listener){
        width=w;height=h;
        reader=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,3);
        reader.setOnImageAvailableListener(listener,new Handler(Looper.getMainLooper()));
    }
    Surface surface(){return reader.getSurface();}
    static String sampler2D(String source){
        return source.replace("#extension GL_OES_EGL_image_external : require\n","").replace("samplerExternalOES","sampler2D");
    }
    void allocateTexture(int tex){
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,tex);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,width,height,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
        check("allocation");
        String ext=GLES20.glGetString(GLES20.GL_EXTENSIONS);rowLengthSupported=ext!=null&&(" "+ext+" ").contains(" GL_EXT_unpack_subimage ");
    }
    long uploadLatest(int tex,float[] transform){
        long acquireStart=System.nanoTime();Image image=reader.acquireLatestImage();acquireMax=Math.max(acquireMax,System.nanoTime()-acquireStart);
        if(image==null)return Long.MIN_VALUE;
        try{
            if(image.getWidth()!=width||image.getHeight()!=height||image.getFormat()!=PixelFormat.RGBA_8888)
                throw new IllegalStateException("Unexpected RGBA image geometry/format");
            Image.Plane[] planes=image.getPlanes();
            if(planes.length!=1||planes[0].getPixelStride()!=4)throw new IllegalStateException("Unexpected RGBA pixel stride");
            Image.Plane plane=planes[0];
            ByteBuffer src=plane.getBuffer();
            int base=src.position(),limit=src.limit(),row=width*4,stride=plane.getRowStride();
            if(stride<row||(long)base+(long)(height-1)*stride+row>limit)throw new IllegalStateException("Invalid RGBA row stride");
            rowStride=stride;long packStart=System.nanoTime();
            boolean useRowLength=stride!=row&&rowLengthSupported&&stride%4==0;
            ByteBuffer upload;
            if(stride==row||useRowLength){upload=src;directRows++;}
            else{packedRows++;
                int size=row*height;
                if(packed==null||packed.capacity()<size)packed=ByteBuffer.allocateDirect(size);
                packed.clear();
                for(int y=0;y<height;y++){
                    int start=base+y*stride;
                    src.limit(limit);src.position(start);src.limit(start+row);
                    packed.put(src);
                }
                packed.flip();upload=packed;
            }
            packMax=Math.max(packMax,System.nanoTime()-packStart);long uploadStart=System.nanoTime();
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,tex);
            GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT,1);
            try{if(useRowLength)GLES20.glPixelStorei(UNPACK_ROW_LENGTH,stride/4);
                GLES20.glTexSubImage2D(GLES20.GL_TEXTURE_2D,0,0,0,width,height,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,upload);
            }finally{if(useRowLength)GLES20.glPixelStorei(UNPACK_ROW_LENGTH,0);GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT,4);}
            check("upload");uploads++;uploadMax=Math.max(uploadMax,System.nanoTime()-uploadStart);
            Rect c=image.getCropRect();
            if(c.isEmpty()||c.left<0||c.top<0||c.right>width||c.bottom>height)throw new IllegalStateException("Invalid RGBA crop");
            // CPU image row zero is the top; GLES texture row zero is v=0.
            Matrix.setIdentityM(transform,0);
            transform[0]=c.width()/(float)width;
            transform[5]=-c.height()/(float)height;
            transform[12]=c.left/(float)width;
            transform[13]=c.bottom/(float)height;
            return image.getTimestamp();
        }finally{image.close();}
    }
    String takeStats(){String s=" rgba_uploads="+uploads+" rgba_stride="+rowStride+" rgba_row_length="+rowLengthSupported+" rgba_direct="+directRows+" rgba_packed="+packedRows+" acquire_cpu_max_us="+acquireMax/1000+" pack_cpu_max_us="+packMax/1000+" upload_cpu_max_us="+uploadMax/1000;uploads=directRows=packedRows=0;acquireMax=packMax=uploadMax=0;return s;}
    private static void check(String stage){
        int error=GLES20.glGetError();if(error!=GLES20.GL_NO_ERROR)throw new IllegalStateException("RGBA "+stage+" GL "+error);
    }
    @Override public void close(){reader.setOnImageAvailableListener(null,null);reader.close();packed=null;}
}
