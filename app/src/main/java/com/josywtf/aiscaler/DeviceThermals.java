package com.josywtf.aiscaler;

import java.io.*;
import java.util.Locale;

// Read only CPU-labelled Linux thermal zones; never substitute battery or GPU temperature.
final class DeviceThermals {
    private static File[] zones;
    private static String read(File f)throws IOException{
        try(BufferedReader r=new BufferedReader(new FileReader(f))){String s=r.readLine();return s==null?"":s.trim();}
    }
    static synchronized String cpu(){
        if(zones==null){
            File[] files=new File("/sys/class/thermal").listFiles(f->f.getName().startsWith("thermal_zone"));
            java.util.ArrayList<File> cpu=new java.util.ArrayList<>();
            if(files!=null)for(File f:files)try{
                String type=read(new File(f,"type")).toLowerCase(Locale.ROOT);
                if(type.matches(".*(?:cpu|cpuss|silver|gold|prime|cluster|little|big).*")&&!type.matches(".*(?:gpu|battery|batt|skin|modem|virtual|user).*"))cpu.add(f);
            }catch(IOException|SecurityException ignored){}
            zones=cpu.toArray(new File[0]);
        }
        double max=Double.NaN;
        for(File f:zones)try{
            double t=Double.parseDouble(read(new File(f,"temp")));
            if(Math.abs(t)>1000)t/=1000.;
            else if(Math.abs(t)>150)t/=10.;
            if(t>=-10&&t<=150&&(Double.isNaN(max)||t>max))max=t;
        }catch(IOException|RuntimeException ignored){}
        return Double.isNaN(max)?"":String.format(Locale.US,"%.1f",max);
    }
}
