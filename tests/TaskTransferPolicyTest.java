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
        System.out.println("TaskTransferPolicyTest passed");
    }
}
