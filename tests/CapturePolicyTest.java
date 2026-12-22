package com.josywtf.aiscaler;
public final class CapturePolicyTest {
    private static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        check(CapturePolicy.DEFAULT==CapturePolicy.SINGLE);
        check(!CapturePolicy.shared(CapturePolicy.DEFAULT));
        check(!CapturePolicy.hardwareImport(CapturePolicy.DEFAULT));
        check(CapturePolicy.shared(CapturePolicy.SHARED_RGBA)&&!CapturePolicy.hardwareImport(CapturePolicy.SHARED_RGBA));
        check(!CapturePolicy.shared(CapturePolicy.SHARED_IMPORT)&&CapturePolicy.hardwareImport(CapturePolicy.SHARED_IMPORT));
        check("single_import".equals(CapturePolicy.label(CapturePolicy.SHARED_IMPORT)));
        check(CapturePolicy.normalize(-1)==CapturePolicy.DEFAULT&&CapturePolicy.normalize(99)==CapturePolicy.DEFAULT);
        check(CapturePolicy.migrate(CapturePolicy.SHARED_RGBA,false,true)==CapturePolicy.SHARED_IMPORT);
        check(CapturePolicy.migrate(CapturePolicy.SHARED_RGBA,true,true)==CapturePolicy.SHARED_RGBA);
        check(CapturePolicy.migrate(CapturePolicy.SINGLE,false,true)==CapturePolicy.SHARED_IMPORT);
        check(CapturePolicy.migrate(CapturePolicy.SHARED_IMPORT,false,true)==CapturePolicy.SHARED_IMPORT);
        check(CapturePolicy.migrate(CapturePolicy.SINGLE,false,false)==CapturePolicy.SINGLE);
        check(CapturePolicy.migrate(CapturePolicy.SINGLE,true,true)==CapturePolicy.SINGLE);
        check(CapturePolicy.gpuOnly(true,37,true,true));
        check(!CapturePolicy.gpuOnly(true,32,true,true)&&!CapturePolicy.gpuOnly(true,37,false,true)&&!CapturePolicy.gpuOnly(true,37,true,false)&&!CapturePolicy.gpuOnly(false,37,true,true));
        check(CapturePolicy.pendingWork(true,true,true,false)); // mailbox blocked by import fence
        check(CapturePolicy.pendingWork(true,false,true,false)); // release retained image even at idle
        check(CapturePolicy.pendingWork(true,true,false,false)); // mailbox blocked by staging fence
        check(!CapturePolicy.pendingWork(true,false,false,false));
        check(CapturePolicy.pendingWork(false,false,false,true));
        check(!CapturePolicy.pendingWork(false,true,false,false)); // shared worker owns mailbox
        check(!CapturePolicy.simple(CapturePolicy.SYNTH_DEFAULT));
        check(CapturePolicy.simple(1)&&!CapturePolicy.simple(0)&&!CapturePolicy.simple(2));
        System.out.println("Capture compatibility policy OK");
    }
}
