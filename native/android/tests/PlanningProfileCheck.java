package app.playpark.parkcaddy;

import java.util.Arrays;

/** Regression checks for map evidence, bearing and forecast isolation. Synthetic terrain only. */
public final class PlanningProfileCheck {
  private static int checks;
  private static void check(boolean ok,String reason){
    if(!ok)throw new AssertionError(reason);
    checks++;
  }
  private static boolean close(float a,float b){return Math.abs(a-b)<.0001f;}
  private static TerrainMap empty(boolean verifying){return new TerrainMap(new float[16],0,1,0,verifying,42);}
  private static PlanningProfile plan(TerrainMap map,int range){
    return new PlanningProfile(map,0,-1,range,90,1,false,0,0,true);
  }
  private static TerrainMap plane(int gap,boolean historical,boolean verifying,float cross){
    TerrainMap map=empty(verifying);
    for(int i=-5;i<=5;i++)for(int j=1;j<=23;j++){
      float h=.25f*(i*cross+j*.03f);
      if(j==gap*4)continue;
      if(historical)map.previous(i,-j,h,.05f);
      else map.add(i,-j,h,.002f);
    }
    return map;
  }
  public static void main(String[] args){
    PlanningProfile unknown=plan(empty(false),5);
    check(!unknown.complete&&unknown.available==0&&unknown.route==null,"no terrain");
    check(unknown.states[0]==1&&unknown.heights[0]==0&&unknown.states[1]==0
        &&Float.isNaN(unknown.heights[1])&&Float.isNaN(unknown.cross[0]),"origin only");

    TerrainMap history=plane(0,true,false,.02f);
    PlanningProfile old=plan(history,5);
    check(!old.complete&&old.route==null&&old.available==0&&history.fit.at(0,-3)==null,
        "retained heights do not become live slopes");
    check(old.states[3]==2&&close(old.heights[3],.09f)&&Float.isNaN(old.cross[2]),"historical graph");
    history.add(0,-12,.11f,.002f);
    history.previous(0,-12,.8f,.05f);
    PlanningProfile one=plan(history,5);
    check(one.states[3]==1&&close(one.heights[3],.11f)&&one.available==0&&one.route==null,
        "one new direct measurement replaces old graph value only");

    TerrainMap pending=plane(0,false,true,.02f);
    pending.previous(0,-4,.04f,.05f);
    PlanningProfile held=plan(pending,5);
    check(held.available==0&&held.route==null&&held.states[1]==0,"verification blocks observations");
    TerrainMap right=plane(0,false,false,.02f);
    PlanningProfile p=plan(right,5);
    check(p.complete&&p.available==5&&p.route!=null&&p.distances[5]==5,"supported 5m forecast");
    for(int i=1;i<=5;i++)
      check(p.states[i]==1&&close(p.cross[i-1],.02f)&&close(p.heights[i],.03f*i),"5m grades "+i);
    check(close(p.routeHeight(3.5f),.105f),"height between admitted points");
    int k=p.route.forward.length/2;
    check(p.route.lateral[k]>0&&close(p.route.forward[k],2.5f),"right high aims right");
    PlanningProfile l=plan(plane(0,false,false,-.02f),5);
    check(l.route!=null&&close(p.route.lateral[k],-l.route.lateral[k]),"mirror");
    TerrainMap rotated=empty(false);
    for(int i=-5;i<=5;i++)for(int j=1;j<=23;j++)rotated.add(j,i,.25f*(i*.02f+j*.03f),.002f);
    PlanningProfile turned=new PlanningProfile(rotated,1,0,5,90,1,false,0,0,true);
    check(turned.complete&&turned.route!=null&&close(turned.route.lateral[k],p.route.lateral[k]),
        "quarter-turn bearing preserves right and forward");
    PlanningProfile off=new PlanningProfile(right,0,-1,5,90,1,false,0,0,false);
    check(off.complete&&off.route==null&&close(off.heights[3],p.heights[3]),"hidden line retains graph");

    TerrainMap gap=plane(3,false,false,.02f);
    PlanningProfile hole=plan(gap,5);
    check(!hole.complete&&hole.states[3]==0&&Float.isNaN(hole.heights[3])&&hole.route==null,"missing row");
    gap.previous(0,-12,.09f,.05f);
    PlanningProfile mixed=plan(gap,5);
    check(!mixed.complete&&mixed.states[3]==2&&Float.isNaN(mixed.cross[2])&&mixed.route==null,
        "no historical bridge");
    check(plan(right,10).route==null,"short patch cannot support long view");
    PlanningProfile automatic=plan(right,100);
    check(automatic.route==null&&!automatic.complete&&automatic.states[4]==0,"no camera extrapolation");
    PlanningProfile tee=new PlanningProfile(empty(false),0,-1,100,90,1,true,1.4f,-.018f,true);
    check(tee.manual&&!tee.complete&&tee.available==0&&tee.route!=null&&tee.route.lateral[100]<0,
        "100 m hypothetical ground roll");
    check(tee.states[4]==0&&Float.isNaN(tee.heights[4])&&Float.isNaN(tee.cross[0])
        &&close(tee.routeHeight(75),1.05f),"manual line never populates measured graph");
    check(Arrays.equals(PlanningProfile.ranges(5),new int[]{1,3,5})
        &&Arrays.equals(PlanningProfile.ranges(10),new int[]{2,6,10})
        &&Arrays.equals(PlanningProfile.ranges(100),new int[]{50,75,100}),"guide distances");
    System.out.println("PASS: "+checks+" planning profile checks (synthetic only)");
  }
}