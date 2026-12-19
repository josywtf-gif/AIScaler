package com.josywtf.aiscaler;

import java.io.*;
import java.util.Locale;

// Report labelled CPU/GPU thermal zones separately; never substitute battery temperature.
final class DeviceThermals {
    private static File[] zones,gpuZones;
    private static String read(File f)throws IOException{
        try(BufferedReader r=new BufferedReader(new FileReader(f))){String s=r.readLine();return s==null?"":s.trim();}
    }
    static synchronized String cpu(){
        if(zones==null){
            File[] files=new File("/sys/class/thermal").listFiles(f->f.getName().startsWith("thermal_zone"));
            java.util.ArrayList<File> cpu=new java.util.ArrayList<>(),gpu=new java.util.ArrayList<>();
            if(files!=null)for(File f:files)try{
                String type=read(new File(f,"type")).toLowerCase(Locale.ROOT);
                if(type.matches(".*(?:gpu|gpuss|kgsl|adreno).*")&&!type.matches(".*(?:battery|batt|skin|modem|virtual|user).*"))gpu.add(f);
                if(type.matches(".*(?:cpu|cpuss|silver|gold|prime|cluster|little|big).*")&&!type.matches(".*(?:gpu|kgsl|adreno|battery|batt|skin|modem|virtual|user).*"))cpu.add(f);
            }catch(IOException|SecurityException ignored){}
            zones=cpu.toArray(new File[0]);gpuZones=gpu.toArray(new File[0]);
        }
        return temperature(zones);
    }
    private static String temperature(File[] selected){
        double max=Double.NaN;
        for(File f:selected)try{
            double t=Double.parseDouble(read(new File(f,"temp")));
            if(Math.abs(t)>1000)t/=1000.;
            else if(Math.abs(t)>150)t/=10.;
            if(t>=-10&&t<=150&&(Double.isNaN(max)||t>max))max=t;
        }catch(IOException|RuntimeException ignored){}
        return Double.isNaN(max)?"":String.format(Locale.US,"%.1f",max);
    }
    private static String gpuValue(String name){
        try{String value=read(new File("/sys/class/kgsl/kgsl-3d0",name)).replace("%","").trim();return value.matches("[0-9]+")?value:"unavailable";}catch(IOException|RuntimeException ignored){return "unavailable";}
    }
    static synchronized String gpu(){
        if(zones==null)cpu();
        String temp=temperature(gpuZones);
        return "gpu_temp_c="+(temp.isEmpty()?"unavailable":temp)+" gpu_freq_hz="+gpuValue("gpuclk")+" gpu_busy_pct="+gpuValue("gpu_busy_percentage");
    }
}
