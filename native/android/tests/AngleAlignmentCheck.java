package app.playpark.parkcaddy;

public final class AngleAlignmentCheck {
  private static int checks;
  private static void check(boolean ok,String text){
    if(!ok)throw new AssertionError(text); checks++;
  }
  private static boolean near(float a,float b){return Math.abs(a-b)<.00001;}
  private static float hill(float x,float z){return .17f*x-.08f*z+.035f*x*z;}
  private static float residual(float x,float z){return .021f+.005f*x+.012f*(z+2);}
  private static AngleAlignment field(float shift,float incline,int changed){
    AngleAlignment a=new AngleAlignment();
    for(int row=0;row<5;row++)for(int col=0;col<5;col++){
      float x=(col-2)*.25f,z=-2+(row-2)*.25f,y=hill(x,z);
      float bias=shift+incline*(z+2)+.005f*x;
      a.pair(x,z,y+bias+(row*5+col<changed?.2f:0),y,.01f);
    }
    return a;
  }
  public static void main(String[] args){
    // Pure yaw survives pitch, and pitch cannot leak into the vertical measurement.
    double heading=Math.toRadians(35)*.5,pitch=Math.toRadians(7)*.5;
    float[] q={(float)(Math.cos(heading)*Math.sin(pitch)),(float)(Math.sin(heading)*Math.cos(pitch)),
        (float)(-Math.sin(heading)*Math.sin(pitch)),(float)(Math.cos(heading)*Math.cos(pitch))};
    float[] u=AngleAlignment.uprightRotation(q);
    check(u[0]==0&&u[2]==0&&near(u[1],(float)Math.sin(heading))&&near(u[3],(float)Math.cos(heading)),"gravity aligned yaw");
    float[] sign=AngleAlignment.uprightRotation(new float[]{-q[0],-q[1],-q[2],-q[3]});
    check(near(sign[1],-u[1])&&near(sign[3],-u[3]),"quaternion sign independent");
    boolean invalid=false;
    try{AngleAlignment.uprightRotation(new float[4]);}catch(IllegalArgumentException expected){invalid=true;}
    check(invalid,"bad orientation");
    AngleAlignment a=field(.021f,.012f,0);
    check(a.fit(),"moderate pitch bias supported");
    int count=0;
    for(int row=0;row<5;row++)for(int col=0;col<5;col++){
      float x=(col-2)*.25f,z=-2+(row-2)*.25f,y=hill(x,z);
      float measured=y+residual(x,z);
      if(near(a.align(x,z,measured,y),y))count++;
    }
    check(count==25&&a.adjusted==25,"same uneven hill remains after correction");
    check(near(a.align(0,-2,.29f,.16f),.29f),"foreground step not absorbed");
    check(near(a.align(0,-2,.14f,.16f),.14f),"local contrary motion left alone");
    check(near(a.align(0,-5,.17f,.15f),.17f),"no extrapolation");
    check(near(a.align(0,-2,.18f,Float.NaN),.18f),"no unobserved target");
    a.clear();
    check(!a.fit()&&a.adjusted==0&&near(a.align(0,-2,.18f,.16f),.18f),"no carry into next frame");
    check(field(.021f,.012f,5).fit(),"robust to localized movement");
    check(!field(.021f,.012f,7).fit(),"insufficient consensus");
    check(!field(.050f,0,0).fit(),"excess offset");
    check(!field(.021f,.027f,0).fit(),"excess pitch discrepancy");
    check(!field(.001f,.001f,0).fit(),"small noise is not corrected");
    for(int i=0;i<25;i++)a.pair(0,-1-i*.1f,.02f,0,.001f);
    check(!a.fit(),"one dimensional overlap");
    a.clear();
    for(int i=0;i<25;i++)a.pair(.25f*(i%5),-1-(i/5)*.25f,.02f,0,i<11?.01f:.02f);
    check(!a.fit(),"11 usable positions insufficient");
    a.clear();
    for(int i=0;i<25;i++)a.pair(.25f*(i%5),-7-(i/5)*.25f,.02f,0,.001f);
    check(!a.fit(),"far evidence cannot calibrate nearby cells");
    a.clear();
    for(int i=0;i<25;i++)a.pair(.25f*(i%5),-1-(i/5)*.25f,i%2==0?.015f:-.015f,0,.001f);
    check(!a.fit(),"incoherent motion");
    FrameHeight edge=new FrameHeight(0,-8),center=new FrameHeight(0,-8);
    for(int i=0;i<8;i++){
      edge.add(.08f,-.01f,-2,220);
      center.add(.01f,-.01f,-2,220);
    }
    check(!edge.centeredForAlignment()&&center.centeredForAlignment(),"off-center sparse cell cannot calibrate another cell");
    System.out.println("PASS: "+checks+" synthetic gravity and overlap alignment checks. Field accuracy untested.");
  }
}
