package app.playpark.parkcaddy;

public final class BallTrailCheck {
  private static int checks;
  private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);checks++;}
  private static float[] pose(float dx,double degrees){
    double angle=Math.toRadians(degrees)*.5;
    return new float[]{dx,1,0,0,(float)Math.sin(angle),0,(float)Math.cos(angle)};
  }
  private static BallTrail seeded(){
    BallTrail t=new BallTrail();
    if(!t.align(500,1000,0,pose(0,0))||!t.observe(250,800,20,1))throw new AssertionError("seed");
    return t;
  }
  public static void main(String[] args){
    BallTrail t=new BallTrail();
    check(!t.observe(1,2,3,4),"no pose");
    check(!t.align(500,1000,0,null)&&!t.align(500,1000,0,new float[7]),"invalid orientation");
    check(!t.align(500,1000,0,pose(Float.NaN,0)),"invalid position");
    t=seeded();
    check(t.align(500,1000,0,pose(.005f,.3)),"small pose change");
    check(t.align(500,1000,0,pose(.005f,360)),"equivalent quaternion sign");
    check(t.observe(251,799,20,2)&&t.observe(260,800,20,3)&&t.size()==1,"no startup jitter");
    check(t.observe(250,780,20,4)&&t.size()==2,"motion acquired");
    check(!t.observe(255,770,20,4)&&!t.observe(255,770,20,3),"duplicate and backwards clock");
    check(t.observe(252,779,20,5)&&t.size()==2,"stationary jitter rejected");
    check(!t.observe(Float.NaN,20,10,6)&&!t.observe(200,1000,10,6)&&!t.observe(500,20,10,6),"cropped centers not clamped");
    check(!t.observe(20,20,0,6)&&!t.observe(20,20,Float.NaN,6),"invalid radius");
    float[] points=t.snapshot();
    check(points.length==4&&points[0]==.5f&&points[1]==.8f&&points[2]==.5f&&points[3]==.78f,"top-left normalized observations only");
    points[0]=0;check(t.snapshot()[0]==.5f,"snapshot detached");
    check(!t.align(500,1000,0,pose(.015f,0))&&t.size()==0,"cumulative displacement clears path");
    t=seeded();check(!t.align(500,1000,0,pose(0,.7))&&t.size()==0,"angular drift clears path");
    t=seeded();check(!t.align(500,1000,2,pose(0,0))&&t.size()==0,"rotation invalidates even at same size");
    t=seeded();check(!t.align(504,1000,0,pose(0,0))&&t.size()==0,"width change");
    t=seeded();check(!t.align(500,998,0,pose(0,0))&&t.size()==0,"height change");
    t=seeded();
    for(int i=1;i<BallTrail.MAX_POINTS;i++)t.observe(250,785-3*i,4,i+1);
    check(t.size()==BallTrail.MAX_POINTS&&!t.observe(25,25,4,BallTrail.MAX_POINTS+1),"bounded trail");
    t.reset();check(t.snapshot().length==0&&!t.observe(1,2,3,4),"discard on reset");
    System.out.println("PASS: "+checks+" fixed-camera image-plane trail checks; synthetic only");
  }
}
