package com.josywtf.aiscaler;
public final class QualityPolicyTest {
    private static void require(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private static void close(float a,float b,String msg){require(Math.abs(a-b)<1e-6f,msg);}
    public static void main(String[] args){
        float[] anchors={0f,.20f,.40f,.78f,1.10f,1.50f};
        for(int i=0;i<=5;i++)close(AIQuality.strength(i*20),anchors[i],"legacy strength");
        for(int i=1;i<=100;i++){
            require(AIQuality.strength(i)>AIQuality.strength(i-1),"continuous normal");
            require(AIQuality.fsrStrength(i)>AIQuality.fsrStrength(i-1),"continuous FSR");
        }
        close(AIQuality.strength(-1),0f,"normal zero");close(AIQuality.strength(101),1.5f,"normal cap");
        close(AIQuality.fsrStrength(-1),0f,"FSR zero");close(AIQuality.fsrStrength(101),1f,"FSR cap");
        for(int i=1;i<=5;i++)require(AIQuality.saturationPercent(i)==100+i*5&&AIQuality.saturationLevel(100+i*5)==i,"saturation unchanged");
        java.util.Map<String,Object> p=new java.util.HashMap<>();
        require(AIQuality.selectedMode(p)==AIQuality.NORMAL&&AIQuality.selectedPercent(p,AIQuality.NORMAL)==0&&AIQuality.selectedPercent(p,AIQuality.FSR1)==0,"defaults");
        p.put("qualityLevel",3);p.put("qualityEnabled",false);
        require(AIQuality.selectedPercent(p,AIQuality.NORMAL)==0,"legacy off");p.put("qualityEnabled",true);
        require(AIQuality.selectedPercent(p,AIQuality.NORMAL)==60&&AIQuality.selectedPercent(p,AIQuality.FSR1)==0,"legacy migration");
        for(int i=0;i<=5;i++){p.put("qualityLevel",i);p.remove("qualityEnabled");require(AIQuality.selectedPercent(p,AIQuality.NORMAL)==i*20,"legacy level mapping");}
        p.put(AIQuality.MODE_KEY,1);require(AIQuality.selectedMode(p)==AIQuality.NORMAL,"Mali removed, not silently FSR");
        p.put(AIQuality.NORMAL_KEY,73);p.put(AIQuality.FSR1_KEY,22);
        p.put(AIQuality.MODE_KEY,AIQuality.FSR1);
        require(AIQuality.selectedPercent(p,AIQuality.selectedMode(p))==22,"FSR independent");
        p.put(AIQuality.percentKey(AIQuality.FSR1),0);p.put(AIQuality.MODE_KEY,AIQuality.NORMAL);
        require(AIQuality.selectedPercent(p,AIQuality.selectedMode(p))==73&&!AIQuality.fsrActive(AIQuality.NORMAL,73),"normal retained and FSR off");
        p.put(AIQuality.percentKey(AIQuality.NORMAL),0);p.put(AIQuality.percentKey(AIQuality.FSR1),81);
        p.put(AIQuality.MODE_KEY,AIQuality.FSR1);
        require(AIQuality.selectedPercent(p,AIQuality.selectedMode(p))==81&&AIQuality.selectedPercent(p,AIQuality.NORMAL)==0,"FSR retained and normal off");
        require(!AIQuality.fsrActive(AIQuality.FSR1,0)&&AIQuality.fsrActive(AIQuality.FSR1,1),"zero bypass");
        require(AIQuality.needsEasu(1920,1080,1280,720)&&!AIQuality.needsEasu(1280,720,1280,720)&&!AIQuality.needsEasu(960,540,1280,720),"EASU only upscale");
        require(AIQuality.OUTPUT.contains("return clamp(c+vec3(delta),lo,hi)")&&AIQuality.OUTPUT.contains("1.-smoothstep(.16,.42,range)"),"normal unchanged");
        require(PostProcess.normalize(PostProcess.RESHADE)==PostProcess.RESHADE&&PostProcess.normalize(1)==0&&PostProcess.normalize(5)==0&&PostProcess.normalize(0)==0,"ReShade only; old presets reset");
        require(!AIQuality.OUTPUT_BYPASS.contains("c=detail(c,p)")&&AIQuality.OUTPUT.contains("postGrade(clamp(c,0.,1.))"),"neutral and grade");
        require(Fsr1Quality.EASU.contains("tap(sum,weight")&&Fsr1Quality.OUTPUT.contains("vec3 rcas(")&&!Fsr1Quality.OUTPUT.contains("c=detail"),"separate shaders");
        FsrReuse reuse=new FsrReuse();
        float[] matrix=new float[16],crop=new float[16];matrix[0]=crop[0]=1f;
        require(!reuse.matches(1,7,1920,1080,.01f,.02f,.75f,matrix,crop),"cold cache");
        reuse.record(1,7,1920,1080,.01f,.02f,.75f,matrix,crop);
        require(reuse.matches(1,7,1920,1080,.01f,.02f,.75f,matrix,crop),"same held original");
        require(!reuse.matches(2,7,1920,1080,.01f,.02f,.75f,matrix,crop),"recycled texture");
        require(!reuse.matches(1,8,1920,1080,.01f,.02f,.75f,matrix,crop),"different texture");
        require(!reuse.matches(1,7,1280,720,.01f,.02f,.75f,matrix,crop),"output resize");
        require(!reuse.matches(1,7,1920,1080,.02f,.02f,.75f,matrix,crop),"source resize");
        require(!reuse.matches(1,7,1920,1080,.01f,.02f,.5f,matrix,crop),"quality changed");
        matrix[0]=.5f;require(!reuse.matches(1,7,1920,1080,.01f,.02f,.75f,matrix,crop),"mutable transform");matrix[0]=1f;
        crop[0]=.5f;require(!reuse.matches(1,7,1920,1080,.01f,.02f,.75f,matrix,crop),"stretch changed");crop[0]=1f;
        reuse.record(-1,7,1920,1080,.01f,.02f,.75f,matrix,crop);
        require(!reuse.matches(-1,7,1920,1080,.01f,.02f,.75f,matrix,crop)&&!reuse.matches(1,7,1920,1080,.01f,.02f,.75f,matrix,crop),"synthetic/direct invalidates");
        reuse.record(1,7,1920,1080,.01f,.02f,.75f,matrix,crop);reuse.invalidate();
        require(!reuse.matches(1,7,1920,1080,.01f,.02f,.75f,matrix,crop),"session reset");
        p.clear();require(AIQuality.standardLevel(p)==0,"standard off by default");
        p.put(AIQuality.MODE_KEY,AIQuality.FSR1);p.put(AIQuality.FSR1_KEY,100);require(AIQuality.standardLevel(p)==0,"old FSR never enables standard quality");
        for(int j=0;j<=100;j++){p.put(AIQuality.NORMAL_KEY,j);int step=AIQuality.standardLevel(p);require(step==Math.round(j/20f)&&AIQuality.standardPercent(step)==step*20,"nearest standard anchor");}
        require(AIQuality.standardPercent(-1)==0&&AIQuality.standardPercent(6)==100,"six steps bounded");
        System.out.println("QualityPolicyTest passed: independent percent settings, normal and FSR1 reuse");
    }
}
