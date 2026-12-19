package com.josywtf.aiscaler;

import java.io.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;
import java.util.*;

final class TaskTransfer {
    private static final Pattern ROOT=Pattern.compile("(?m)^[ \\t]*(?:RootTask|Stack) id=(\\d+)[^\\r\\n]*?displayId=(\\d+)[^\\r\\n]*");
    private static final Pattern CHILD=Pattern.compile("(?m)^[ \\t]*taskId=(\\d+):[ \\t]*([^\\s]+)[^\\r\\n]*");
    private static final Pattern BOUNDS=Pattern.compile("bounds=\\[(-?\\d+),(-?\\d+)\\]\\[(-?\\d+),(-?\\d+)\\]");
    private static final Pattern TOP=Pattern.compile("(?m)^[ \\t]*(?:topResumedActivity|mResumedActivity)[ \\t]*[:=][ \\t]*ActivityRecord\\{[^\\r\\n]*?\\bu(\\d+)\\s+([A-Za-z0-9_.$]+)/([^\\s}]+)[^\\r\\n]*?\\bt(\\d+)\\b");
    static final class Task {
        final int root,child,display,user;final String pkg;String activity;int width,height;
        Task(int r,int c,int d,int u,String p){root=r;child=c;display=d;user=u;pkg=p;}
        String token(){return root+":"+child+":"+user+":"+pkg;}
    }
    private static String command(String executable,String... arguments)throws Exception{
        List<String> args=new ArrayList<>();args.add(executable);Collections.addAll(args,arguments);
        java.lang.Process p=new ProcessBuilder(args).redirectErrorStream(true).start();
        Thread watchdog=new Thread(()->{try{Thread.sleep(5000);p.destroyForcibly();}catch(InterruptedException ignored){}},"task-command-timeout");watchdog.setDaemon(true);watchdog.start();
        try(InputStream in=p.getInputStream();ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1){if(out.size()+n>4*1024*1024)throw new IOException("Слишком большой системный ответ");out.write(buf,0,n);}
            if(!p.waitFor(1,TimeUnit.SECONDS)||p.exitValue()!=0)throw new IOException("Системная команда отклонена: "+out.toString("UTF-8").trim().substring(0,Math.min(180,out.toString("UTF-8").trim().length())));
            return out.toString("UTF-8");
        }finally{watchdog.interrupt();p.destroyForcibly();}
    }
    private static String stacks()throws Exception{return command("/system/bin/cmd","activity","stack","list");}
    private static List<Task> parse(String text){
        List<Task> result=new ArrayList<>();Matcher roots=ROOT.matcher(text);List<Integer> starts=new ArrayList<>(),ends=new ArrayList<>(),ids=new ArrayList<>(),displays=new ArrayList<>();
        while(roots.find()){starts.add(roots.start());ends.add(roots.end());ids.add(Integer.parseInt(roots.group(1)));displays.add(Integer.parseInt(roots.group(2)));}
        for(int i=0;i<starts.size();i++){
            String block=text.substring(ends.get(i),i+1<starts.size()?starts.get(i+1):text.length());Matcher children=CHILD.matcher(block);
            if(!children.find())continue;
            int child=Integer.parseInt(children.group(1));String component=children.group(2),line=children.group();
            if(children.find())continue; // never move a multi-app/split root
            if(!component.contains("/")||block.contains("type=home")||block.contains("type=recents")||block.contains("mode=multi-window")||block.contains("mode=pinned"))continue;
            Matcher user=Pattern.compile("\\buserId=(\\d+)").matcher(line);if(!user.find())continue;
            Task task=new Task(ids.get(i),child,displays.get(i),Integer.parseInt(user.group(1)),component.substring(0,component.indexOf('/')));
            int[] size=taskBounds(line);task.width=size[0];task.height=size[1];result.add(task);
        }return result;
    }
    static int[] taskBounds(String line){
        Matcher m=BOUNDS.matcher(line);
        if(m.find())try{
            int w=Integer.parseInt(m.group(3))-Integer.parseInt(m.group(1));
            int h=Integer.parseInt(m.group(4))-Integer.parseInt(m.group(2));
            if(w>0&&h>0)return new int[]{w,h};
        }catch(NumberFormatException ignored){}
        return new int[]{0,0};
    }
    static Task current(int user,String self)throws Exception{
        String activities=command("/system/bin/dumpsys","activity","activities");
        List<Task> tasks=parse(stacks());Matcher top=TOP.matcher(activities);
        while(top.find()){
            int u=Integer.parseInt(top.group(1)),child=Integer.parseInt(top.group(4));String pkg=top.group(2);
            if(u!=user)continue;
            for(Task t:tasks)if(t.display==0&&t.child==child&&t.user==u&&t.pkg.equals(pkg)){
                if(pkg.equals(self)||pkg.equals("com.android.systemui")||pkg.equals("com.android.settings")||pkg.contains("permissioncontroller")||pkg.equals("android"))throw new IllegalStateException("Откройте игру перед включением");
                t.activity=top.group(3);return t;
            }
        }
        throw new IllegalStateException("Не найдена активная одиночная задача на основном экране");
    }
    static Task decode(String token){
        if(token==null||!token.matches("[0-9]+:[0-9]+:[0-9]+:[A-Za-z0-9_.$]+"))throw new IllegalArgumentException("Некорректная задача");
        String[] parts=token.split(":");return new Task(Integer.parseInt(parts[0]),Integer.parseInt(parts[1]),0,Integer.parseInt(parts[2]),parts[3]);
    }
    static boolean at(Task task,int display)throws Exception{
        for(Task t:parse(stacks()))if(t.root==task.root&&t.child==task.child&&t.user==task.user&&t.pkg.equals(task.pkg)&&t.display==display)return true;
        return false;
    }
    static void stop(Task task)throws Exception{
        command("/system/bin/cmd","activity","force-stop","--user",Integer.toString(task.user),task.pkg);
    }
    static void launch(Task task,String launcher,int display)throws Exception{
        if(display<=0||launcher==null||!launcher.startsWith(task.pkg+"/"))throw new IllegalArgumentException("Некорректный запуск игры");
        String result=command("/system/bin/cmd","activity","start-activity","--user",Integer.toString(task.user),"--display",Integer.toString(display),"--windowingMode","1","-a","android.intent.action.MAIN","-c","android.intent.category.LAUNCHER","-n",launcher);
        if(result.contains("Error:")||result.contains("Exception"))throw new IOException("Android отклонил запуск игры: "+result.trim());
        for(int i=0;i<30;i++){
            String stackState=stacks();
            String activities=command("/system/bin/dumpsys","activity","activities");
            if(launchConfirmed(stackState,activities,task,display))return;
            Thread.sleep(200);
        }
        throw new IllegalStateException("Android не подтвердил активное окно игры только на виртуальном дисплее");
    }
    // A task record alone is not evidence that the game is actually resumed there.
    static boolean launchConfirmed(String stackState,String activities,Task task,int display){
        if(display<=0)return false;
        List<Task> tasks=parse(stackState);
        for(Task t:tasks)if(t.user==task.user&&t.pkg.equals(task.pkg)&&t.display==0)return false;
        Matcher top=TOP.matcher(activities);
        while(top.find()){
            int user=Integer.parseInt(top.group(1)),child=Integer.parseInt(top.group(4));
            if(user!=task.user||!task.pkg.equals(top.group(2)))continue;
            for(Task t:tasks)if(t.display==display&&t.child==child&&t.user==user&&t.pkg.equals(task.pkg))return true;
        }
        return false;
    }
    static boolean moveConfirmed(String stackState,String activities,Task task,int display){
        if(!launchConfirmed(stackState,activities,task,display))return false;
        int count=0;
        for(Task t:parse(stackState))if(t.user==task.user&&t.pkg.equals(task.pkg)){
            if(t.display!=display||t.child!=task.child)return false;
            count++;
        }
        if(count!=1)return false;
        Matcher top=TOP.matcher(activities);
        while(top.find())if(Integer.parseInt(top.group(1))==task.user&&task.pkg.equals(top.group(2))&&Integer.parseInt(top.group(4))==task.child)return true;
        return false;
    }
    static void confirmMoved(Task task,int display)throws Exception{
        for(int i=0;i<15;i++){
            if(moveConfirmed(stacks(),command("/system/bin/dumpsys","activity","activities"),task,display))return;
            Thread.sleep(200);
        }
        throw new IllegalStateException("Android не подтвердил единственное активное окно на виртуальном дисплее");
    }
    static void move(Task task,int from,int to)throws Exception{
        if(!at(task,from))throw new IllegalStateException("Задача изменилась или недоступна");
        command("/system/bin/cmd","activity","display","move-stack",Integer.toString(task.root),Integer.toString(to));
        for(int i=0;i<4;i++){if(at(task,to))return;Thread.sleep(150);}
        throw new IllegalStateException("Android не подтвердил перенос задачи");
    }
}
