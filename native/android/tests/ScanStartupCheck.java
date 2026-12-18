package app.playpark.parkcaddy;

public final class ScanStartupCheck {
  private static int count;
  private static void test(boolean pass,String why){
    if(!pass)throw new AssertionError(why);
    count++;
  }
  public static void main(String[] args){
    ReferenceWindow w=new ReferenceWindow();
    test(ReferenceWindow.keepStart(false,false,160,0,0,0,1),"new anchor survives initial pause");
    test(ReferenceWindow.keepStart(true,false,340,0,0,0,1),"newly tracked anchor is not replaced");
    test(w.observationCount(340)==0,"pause adds no votes");
    test(!ReferenceWindow.keepStart(false,true,350,0,0,0,1),"stopped");
    test(!ReferenceWindow.keepStart(false,false,1001,0,0,0,1),"bounded start");
    test(!ReferenceWindow.keepStart(false,false,200,1,0,0,1),"pause during acquisition");
    test(!ReferenceWindow.keepStart(true,false,200,1,.49f,0,1.08f),"scaled motion");
    test(!ReferenceWindow.keepStart(true,false,200,1,.51f,0,.92f),"native motion");
    for(int i=0;i<13;i++)test(!w.add(0,340+i*120),"minimum duration");
    test(w.add(0,1900),"existing stable window");
    test(ReferenceWindow.keepStart(true,false,1900,12,.12f,0,1),"valid reference");
    TerrainMap m=new TerrainMap(new float[16],0,1.2f,0,false,5);
    test(m.cameraLabel().isEmpty(),"no initial camera height");
    m.initialCameraHeight=1f;
    test(m.cameraLabel().contains("100")&&m.cameraLabel().contains("120")&&m.cameraLabel().contains("+20"),"phone raised");
    test(!m.hasTerrain()&&m.height(0,-2)==null,"camera motion cannot create terrain");
    TerrainMap lower=new TerrainMap(new float[16],0,.82f,0,false,5);
    lower.initialCameraHeight=1f;
    test(lower.cameraLabel().contains("-18"),"phone lowered");
    TerrainMap hold=new TerrainMap(new float[16],0,1.2f,0,true,5);
    hold.initialCameraHeight=1;
    test(hold.cameraLabel().isEmpty(),"no unverifiable heights");
    for(float scale:new float[]{.94f,1,1.06f}){
      for(float pitch:new float[]{.22f,.65f,1.3f})for(float h:new float[]{.8f,1f,1.4f}){
        float[] cam={0,h,0};float y=.07f-h,z=-2.5f;
        double c=Math.cos(pitch),s=Math.sin(pitch);
        float[] pixel={0,(float)(c*y+s*z),(float)(-s*y+c*z)};
        DeviceLearning.toMetric(pixel,scale);DeviceLearning.toMetric(cam,scale);
        test(Math.abs(cam[1]+c*pixel[1]-s*pixel[2]-.07*scale)<.00001,"world height independent of phone");
        test(Math.abs(s*pixel[1]+c*pixel[2]+2.5*scale)<.00001,"world distance independent of phone");
      }
    }
    System.out.println("PASS: "+count+" synthetic anchor, display and transformation checks; no live camera.");
  }
}
