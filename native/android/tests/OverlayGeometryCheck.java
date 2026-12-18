package app.playpark.parkcaddy;
import java.util.HashSet;

public final class OverlayGeometryCheck {
  static int count;
  static void check(boolean ok){if(!ok)throw new AssertionError("overlay #"+count);count++;}
  public static void main(String[] args){
    HashSet<Integer> keys=new HashSet<>();
    for(int i=-120;i<=120;i++)for(int j=-120;j<=120;j++)
      if(!keys.add(OverlayGeometry.key(i,j)))throw new AssertionError("grid collision");
    for(int radius:new int[]{5,30,80}){
      for(int yaw=0;yaw<360;yaw+=5){
        double angle=Math.toRadians(yaw);
        float dx=(float)Math.cos(angle),dz=(float)Math.sin(angle);
        float[] p=OverlayGeometry.marker(.24f,.42f,dx*.4f,dz*.4f,radius);
        check(p!=null&&Math.abs(Math.hypot(p[0],p[1])-radius)<1e-4);
        check((p[0]-.24f)*dx+(p[1]-.42f)*dz>0);
      }
    }
    check(OverlayGeometry.marker(8,0,1,0,5)==null);
    check(OverlayGeometry.marker(8,0,-1,0,5)[0]==5);
    check(OverlayGeometry.marker(0,0,0,0,30)==null);
    check(OverlayGeometry.marker(0,0,Float.NaN,0,30)==null);
    for(int i=0;i<16;i++)check(Integer.bitCount(OverlayGeometry.triangles(i))==Math.max(0,Integer.bitCount(i)-2));
    check(OverlayGeometry.visible(24,1,30)&&!OverlayGeometry.visible(24,1,6));
    check(OverlayGeometry.visible(120,0,30)&&!OverlayGeometry.visible(120,1,30));
    check(OverlayGeometry.live(false,true,false,100,200,3100));
    check(!OverlayGeometry.live(true,true,false,100,200,3100));
    check(!OverlayGeometry.live(false,true,true,100,200,3100));
    check(!OverlayGeometry.live(false,true,false,100,200,3101));
    check(!OverlayGeometry.live(false,true,false,200,100,3101));
    check(OverlayGeometry.continuous(1,0,.05f));
    check(OverlayGeometry.continuous(1,1,-.2f));
    check(!OverlayGeometry.continuous(1,0,.2f));
    check(!OverlayGeometry.continuous(1,1,.26f));
    check(!OverlayGeometry.continuous(1,0,Float.NaN));
    check(OverlayGeometry.continuous(4,0,-.5f));
    check(OverlayGeometry.frontFacing(1,0,0,1,1,0,0,-1));
    check(OverlayGeometry.frontFacing(0,1,1,0,0,-1,1,0));
    check(!OverlayGeometry.frontFacing(1,0,0,1,1,0,0,1));
    check(!OverlayGeometry.frontFacing(1,0,0,1,1,0,1,0));
    check(OverlayGeometry.guideCandidate(0,-12,1,301));
    check(!OverlayGeometry.guideCandidate(0,-14,1,100));
    check(!OverlayGeometry.guideCandidate(0,-12,1,302));
    check(!OverlayGeometry.guideCandidate(1,-10,5,6));
    check(!OverlayGeometry.guideCandidate(2,-10,-1,6));
    check(Float.isNaN(OverlayGeometry.planeMedian(new float[]{1,2},2)));
    check(Float.isNaN(OverlayGeometry.planeMedian(new float[]{1,2,Float.NaN},3)));
    check(OverlayGeometry.planeMedian(new float[]{.9f,.02f,.01f,0},3)==.02f);
    check(Math.abs(OverlayGeometry.planeMedian(new float[]{-.01f,-.05f,-.02f,.90f},4)+.015f)<1e-6f);
    System.out.println("OverlayGeometryCheck PASS "+count);
  }
}
