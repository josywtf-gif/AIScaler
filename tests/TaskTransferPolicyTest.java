package com.josywtf.aiscaler;

public final class TaskTransferPolicyTest {
    private static final String VIRTUAL="RootTask id=20 displayId=7\n  taskId=42: com.game/.Splash bounds=[0,0][1280,720] userId=0 visible=true\n";
    private static final String PRIMARY="RootTask id=30 displayId=0\n  taskId=43: com.game/.Main bounds=[0,0][1280,720] userId=0 visible=true\n";
    private static final String RESUMED="  mResumedActivity: ActivityRecord{abc u0 com.game/.Main t42}\n";
    private static void check(boolean expected, String stacks, String activities, TaskTransfer.Task task, int display){
        if(TaskTransfer.launchConfirmed(stacks,activities,task,display)!=expected)throw new AssertionError(stacks+" / "+activities+" / "+display);
    }
    public static void main(String[] args){
        TaskTransfer.Task task=TaskTransfer.decode("1:2:0:com.game");
        check(true,VIRTUAL,RESUMED,task,7);
        check(true,VIRTUAL,"topResumedActivity=ActivityRecord{abc u0 com.game/.Main t42}\n",task,7);
        check(false,VIRTUAL,"",task,7);
        check(false,VIRTUAL,RESUMED,task,8);
        check(false,VIRTUAL+PRIMARY,RESUMED,task,7);
        check(false,PRIMARY,"topResumedActivity=ActivityRecord{abc u0 com.game/.Main t43}\n",task,7);
        check(false,VIRTUAL,"topResumedActivity=ActivityRecord{abc u0 com.other/.Main t42}\n",task,7);
        check(false,VIRTUAL,"topResumedActivity=ActivityRecord{abc u1 com.game/.Main t42}\n",task,7);
        check(false,VIRTUAL,RESUMED,task,0);
        String window="  Window #0 Window{abc u0 com.game/.Main}:\n    mDisplayId=7\n    mAttrs={(0,0)(fillxfill) ty=BASE_APPLICATION}\n    mViewVisibility=0x0 mHasSurface=true\n    Frames: parent=[0,0][1600,720] display=[0,0][1600,720] frame=[160,0][1440,720]\n";
        if(!java.util.Arrays.equals(TaskTransfer.windowFrame(window,task,7,1600,720),new int[]{160,0,1440,720}))throw new AssertionError("confirmed app bounds");
        if(TaskTransfer.windowFrame(window,task,8,1600,720)!=null)throw new AssertionError("wrong display");
        if(TaskTransfer.windowFrame(window.replace("com.game","com.other"),task,7,1600,720)!=null)throw new AssertionError("wrong package");
        if(TaskTransfer.windowFrame(window.replace("mHasSurface=true","mHasSurface=false"),task,7,1600,720)!=null)throw new AssertionError("hidden window");
        if(TaskTransfer.windowFrame(window.replace("BASE_APPLICATION","APPLICATION_OVERLAY"),task,7,1600,720)!=null)throw new AssertionError("overlay");
        if(TaskTransfer.windowFrame(window+window.replace("Window #0","Window #1").replace("frame=[160,0][1440,720]","frame=[0,0][1600,720]"),task,7,1600,720)!=null)throw new AssertionError("ambiguous bounds");
        if(TaskTransfer.windowFrame(window.replace("frame=[160,0][1440,720]","frame=[-1,0][1440,720]"),task,7,1600,720)!=null)throw new AssertionError("out of range");
        System.out.println("TaskTransferPolicyTest passed");
    }
}
