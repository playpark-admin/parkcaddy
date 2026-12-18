package app.playpark.parkcaddy;

/** Synthetic map cells only. This checks inference and refusal, not field accuracy. */
public final class SurfaceFitCheck {
  private static int count;
  private static void check(boolean ok,String name){
    if(!ok)throw new AssertionError(name);
    count++;
  }
  private static boolean close(float a,float b){return Math.abs(a-b)<.0001f;}
  private static SurfaceFit make(float dx,float dz,float x0,float z0,float pitch,float noise,float scatter){
    SurfaceFit fit=new SurfaceFit();
    for(int a=-4;a<=4;a++)for(int b=-4;b<=4;b++){
      float x=a*pitch,z=b*pitch;
      float h=.1f+dx*x+dz*z+noise*(((7*a+13*b)&7)-3.5f)/3.5f;
      fit.add(x+x0,z+z0,h,scatter,true);
    }
    return fit;
  }

  public static void main(String[] args){
    for(float angle:new float[]{0,25,45,90,175,265,330}){
      float dx=.02f*(float)Math.cos(Math.toRadians(angle)),dz=.02f*(float)Math.sin(Math.toRadians(angle));
      SurfaceFit.Sample s=make(dx,dz,0,-3,.25f,.002f,.001f).at(0,-3);
      check(s!=null&&s.downhill()&&Math.abs(s.dx-dx)<.002&&Math.abs(s.dz-dz)<.002,"noisy 2% at "+angle);
    }
    SurfaceFit flat=make(0,0,0,-3,.25f,.01f,.004f);
    SurfaceFit.Sample s=flat.at(0,-3);
    check(s!=null&&!s.downhill()&&s.gradeError>0&&s.error>0,"flat noise suppresses arrow");
    s=make(.02f,0,0,-3,.25f,0,.02f).at(0,-3);
    check(s!=null&&!s.downhill(),"cell scatter dominates small slope");
    SurfaceFit slope=make(.024f,-.013f,0,-3,.25f,0,0);
    s=slope.at(.125f,-2.875f);
    check(s!=null&&close(s.height,.101375f)&&close(s.dx,.024f)&&close(s.dz,-.013f),"between cells");
    slope.add(.25f,-3.5f,1.3f,0,true);
    slope.add(-.5f,-3.25f,-.9f,0,true);
    s=slope.at(0,-3);
    check(s!=null&&close(s.height,.1f)&&close(s.dx,.024f)&&close(s.dz,-.013f),"two conflicting neighbours");
    slope.add(0,-3,.28f,0,true);
    check(slope.at(0,-3)==null,"do not override an observed step at center");

    SurfaceFit sparse=new SurfaceFit(),strip=new SurfaceFit(),step=new SurfaceFit(),
      oneSide=new SurfaceFit(),hole=new SurfaceFit(),mixed=new SurfaceFit();
    for(int i=-4;i<=4;i++)for(int j=-4;j<=4;j++){
      float x=i*.25f,z=j*.25f;
      sparse.add(x,z,0,0,false);sparse.add(x,z,0,.026f,true);sparse.add(x,z,Float.NaN,0,true);
      sparse.add(x,z,.04f,-.01f,true);sparse.add(x,z,.04f,Float.NaN,true);
      sparse.add(0,0,.01f,0,true);
      strip.add(x,x,.03f*x,0,true);
      if(j==i+1)strip.add(x,z,.03f*x,0,true);
      step.add(x,z,i>=0?.1f:0,0,true);
      if(i>0)oneSide.add(x,z,.02f*x,0,true);
      if(i!=0||j!=0)hole.add(x,z,.02f*x,0,true);
      mixed.add(x,z,.012f*x,0,true);mixed.add(x,z,1,0,false);
    }
    check(sparse.at(0,0)==null,"no fake count from old, duplicate or invalid samples");
    check(strip.at(0,0)==null,"thin diagonal support");
    check(step.at(0,0)==null,"step not an incline");
    for(float jump:new float[]{.02f,.04f,.06f}){
      SurfaceFit kerb=new SurfaceFit();
      for(int i=-4;i<=4;i++)for(int j=-4;j<=4;j++)kerb.add(i*.25f,j*.25f,j<0?0:jump,.001f,true);
      check(kerb.at(0,0)==null,"smaller coherent seam "+jump);
    }
    check(oneSide.at(.125f,0)==null,"no extrapolation beyond hull");
    check(hole.at(0,0)==null,"hole not observed");
    check(close(mixed.at(0,0).dx,.012f),"retained samples ignored");
    check(make(.8f,0,0,0,.25f,0,0).at(0,0)==null,"implausible grade");
    check(mixed.at(Float.NaN,0)==null&&mixed.at(35,0)==null,"bad target");
    SurfaceFit far=make(.01f,.025f,0,-10,1,.003f,.004f);
    s=far.at(0,-10);
    check(s!=null&&s.downhill()&&Math.abs(s.dz-.025f)<.002,"coarser observed grid");
    SurfaceFit.Sample[] samples=far.profile(0,-4,new float[]{0,1,9,10,11,15,100,Float.NaN});
    check(samples.length==8&&samples[0]==null&&samples[1]==null&&samples[2]!=null
        &&samples[3]!=null&&samples[4]!=null&&samples[5]==null&&samples[6]==null&&samples[7]==null,
        "only supported profile points");
    check(samples[2].height>samples[3].height&&samples[4].height<samples[3].height,"forward slope sign");
    check(far.profile(0,0,new float[]{10})[0]==null&&far.profile(Float.NaN,-1,new float[]{10})[0]==null,
        "bad direction rejected");
    System.out.println("PASS: "+count+" local terrain checks (synthetic only)");
  }
}
