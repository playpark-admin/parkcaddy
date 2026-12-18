package app.playpark.parkcaddy;

/** Compare dense indexed fits to a direct scan over the same local points. */
public final class FitIndexCheck {
  private static int checks;
  private static void check(boolean ok,String why){
    if(!ok)throw new AssertionError(why);
    checks++;
  }
  private static float h(float x,float z){return .007f*x-.012f*z+.08f;}
  private static SurfaceFit patch(float x,float z,float pitch,boolean dense){
    SurfaceFit map=new SurfaceFit();
    // Remote samples force an indexed lookup but must have no local influence.
    if(dense)for(int i=0;i<28;i++)for(int j=0;j<26;j++)
      map.add((x>=0?-1:1)*(23+.25f*i),j*.25f,-1,.004f,true);
    for(int i=-5;i<=5;i++)for(int j=-5;j<=5;j++){
      float a=x+i*pitch,b=z+j*pitch;
      map.add(a,b,h(a,b),.001f,true);
    }
    return map;
  }
  private static void compare(SurfaceFit dense,SurfaceFit plain,float x,float z){
    SurfaceFit.Sample a=dense.at(x,z),b=plain.at(x,z);
    check(a!=null&&b!=null,"supported local area");
    check(a.count==b.count&&Math.abs(a.height-b.height)<1e-6f
        &&Math.abs(a.dx-b.dx)<1e-6f&&Math.abs(a.dz-b.dz)<1e-6f
        &&Math.abs(a.gradeError-b.gradeError)<1e-6f&&Math.abs(a.error-b.error)<1e-6f,
        "indexed local fit agrees");
  }
  public static void main(String[] args){
    for(float x:new float[]{-2,0,2,-10,10,-22,22}){
      float pitch=x==0?.25f:RangePolicy.step(Math.abs(x))*.25f;
      SurfaceFit dense=patch(x,0,pitch,true),plain=patch(x,0,pitch,false);
      for(float u:new float[]{-1,-.5f,0,.5f,1})for(float v:new float[]{-1,-.5f,0,.5f,1})
        compare(dense,plain,x+u*pitch,v*pitch);
      dense.add(x,0,1.8f,.002f,false); // stale duplicates cannot replace live points
      compare(dense,plain,x,0);
      dense.add(x,0,1.8f,.002f,true);
      check(dense.at(x,0)==null,"replacement invalidates index");
      dense.add(x,0,h(x,0),.001f,true);
      compare(dense,plain,x,0);
      check(dense.at(0,18)==null,"empty region");
    }
    SurfaceFit transition=patch(6.25f,0,.25f,true);
    SurfaceFit.Sample crowded=transition.at(6.25f,0);
    check(crowded!=null&&crowded.count==121,"mixed resolution area grows scratch space");
    System.out.println("PASS: "+checks+" synthetic indexed neighbourhood checks");
  }
}
