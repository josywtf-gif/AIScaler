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
        if(!java.util.Arrays.equals(TaskTransfer.taskBounds("taskId=42: com.game/.Splash bounds=[0,0][1280,720] userId=0"),new int[]{1280,720}))throw new AssertionError("task bounds");
        if(!java.util.Arrays.equals(TaskTransfer.taskBounds("bounds=[-10,20][1190,560]"),new int[]{1200,540}))throw new AssertionError("offset bounds");
        if(!java.util.Arrays.equals(TaskTransfer.taskBounds("taskId=42"),new int[]{0,0}))throw new AssertionError("missing bounds");
        TaskTransfer.Task moved=TaskTransfer.decode("20:42:0:com.game");
        if(!TaskTransfer.moveConfirmed(VIRTUAL,RESUMED,moved,7))throw new AssertionError("existing task transfer");
        if(TaskTransfer.moveConfirmed(VIRTUAL,RESUMED,task,7))throw new AssertionError("different task");
        if(TaskTransfer.moveConfirmed(VIRTUAL+PRIMARY,RESUMED,moved,7))throw new AssertionError("duplicate task");
        if(TaskTransfer.moveConfirmed(VIRTUAL+PRIMARY.replace("displayId=0","displayId=8"),RESUMED,moved,7))throw new AssertionError("duplicate virtual task");
        System.out.println("TaskTransferPolicyTest passed");
    }
}
