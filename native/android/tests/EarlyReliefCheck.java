package app.playpark.parkcaddy;

/** Pure Java tests of the provisional color path. No real-world accuracy claim. */
public final class EarlyReliefCheck {
  private static int count;
  private static void check(boolean condition,String name){
    if(!condition)throw new AssertionError(name);
    count++;
  }
  private static void patch(EarlyRelief e,int x,int z,int step,float y,long at){
    long ts=at*1000000L;
    e.observe(x,z,y,ts,at);
    e.observe(x+step,z,y+.01f,ts,at);
    e.observe(x,z+step,y-.01f,ts,at);
  }
  private static void missing(EarlyRelief e,int x,int z,long time,String why){
    check(Float.isNaN(e.height(x,z,time)),why);
  }
  private static void close(float expected,float actual,String why){
    check(Math.abs(actual-expected)<.0001f,why);
  }
  public static void main(String[] args){
    EarlyRelief e=new EarlyRelief();
    missing(e,4,-6,1000,"no recording");
    patch(e,4,-6,1,.06f,1000);
    patch(e,4,-6,1,.06f,1000);
    missing(e,4,-6,1000,"one raw depth frame");
    patch(e,4,-6,1,.08f,1100);
    close(.07f,e.height(4,-6,1100),"two current observations");
    missing(e,5,-6,1100,"missing support across grid width");
    missing(e,5,-5,1100,"no interpolation");
    missing(e,4,-6,1099,"reversed clock");
    missing(e,4,-6,1451,"first observation too old");
    patch(e,4,-6,1,.06f,900);
    close(.07f,e.height(4,-6,1100),"ignore reordered raw frame");
    e.beginFrame(1200000000L,1200);
    missing(e,4,-6,1200,"empty next depth");
    patch(e,4,-6,1,.08f,1300);
    missing(e,4,-6,1300,"new pair after missing frame");
    patch(e,4,-6,1,.08f,1400);
    close(.08f,e.height(4,-6,1400),"recovery");
    e.clear();
    patch(e,4,-6,1,.08f,1500);
    missing(e,4,-6,1500,"anchor change");
    patch(e,4,-6,1,.3f,1600);
    missing(e,4,-6,1600,"temporal jump");
    patch(e,4,-6,1,.3f,1700);
    close(.3f,e.height(4,-6,1700),"coherent new surface");
    e.observe(4,-6,Float.NaN,1700000000L,1700);
    missing(e,4,-6,1700,"rejected batch veto");
    patch(e,4,-6,1,.3f,1800);
    missing(e,4,-6,1800,"veto blocks next pair");
    patch(e,4,-6,1,.3f,2400);
    missing(e,4,-6,2400,"long gap");
    e.clear();
    patch(e,4,-6,1,.3f,1000);
    e.observe(4,-6,.3f,1000000000L,1100);
    missing(e,4,-6,1100,"reused depth timestamp with new clock");
    e.observe(4,-6,.3f,2200000000L,1150);
    e.observe(5,-6,.3f,2200000000L,1150);
    e.observe(4,-5,.3f,2200000000L,1150);
    missing(e,4,-6,1150,"source clock gap");
    e.clear();
    for(int at=1000;at<=1200;at+=100){
      patch(e,0,-8,1,-.085f,at);
      e.observe(-1,-8,.22f,at*1000000L,at);
      e.observe(1,-7,-.2f,at*1000000L,at);
      e.observe(3,-6,-.1f,at*1000000L,at);
      e.observe(4,-6,-.1f,at*1000000L,at);
      e.observe(5,-6,-.1f,at*1000000L,at);
      patch(e,8,-8,1,.12f,at);
      e.observe(8,-7,Float.POSITIVE_INFINITY,at*1000000L,at);
      patch(e,11,-9,1,2.1f,at);
      patch(e,1,-15,1,.12f,at);
      e.observe(12,-8,.03f,at*1000000L,at);
      patch(e,-4,-40,4,-.32f,at);
      patch(e,8,-104,8,.67f,at);
      patch(e,-8,-120,8,.10f,at);
      patch(e,5,-111,8,.12f,at);
    }
    missing(e,0,-8,1200,"edge discontinuity");
    missing(e,1,-7,1200,"outlier versus both neighbors");
    missing(e,4,-6,1200,"support on a line");
    missing(e,8,-8,1200,"nonfinite side");
    missing(e,11,-9,1200,"height exceeds physical limit");
    close(.12f,e.height(1,-15,1200),"positive");
    close(-.32f,e.height(-4,-40,1200),"negative medium distance");
    close(.67f,e.height(8,-104,1200),"large spacing");
    missing(e,-8,-120,1200,"outside measured grid");
    missing(e,5,-111,1200,"non-grid coordinate");
    missing(e,Integer.MIN_VALUE,Integer.MAX_VALUE,1200,"out of range input");
    e.clear();
    for(int at=1000;at<=1100;at+=100)for(int z=-120;z<=120;z++)
      for(int x=-120;x<=120;x++){
        int step=RangePolicy.step(TerrainMath.distance(x,z));
        if(x%step==0&&z%step==0&&TerrainMath.distance(x,z)<=30)
          e.observe(x,z,(x+z)*.001f,at*1000000L,at);
      }
    for(int z=-120;z<=120;z++)for(int x=-120;x<=120;x++){
      float h=e.height(x,z,1100);
      if(Float.isFinite(h))close((x+z)*.001f,h,"no collisions between bands");
    }
    StableHeight s=new StableHeight();
    check(!EarlyRelief.eligible(s),"empty estimate");
    check(!s.observe(.02f,1000,0,0,0)&&EarlyRelief.eligible(s),"input for display only");
    check(!s.observe(.02f,1200,.01f,0,0)&&EarlyRelief.eligible(s)&&!s.valid(),"not yet published");
    for(int i=2;i<7;i++)s.observe(.02f,1000+i*200,.02f*i,0,0);
    check(s.valid()&&EarlyRelief.eligible(s),"published neighbor");
    s.observe(.4f,2400,.15f,0,0);
    check(!EarlyRelief.eligible(s),"recent outlier");
    s.observe(.02f,9000,0,0,0);
    check(!EarlyRelief.eligible(s),"revalidation required");
    s.reset();
    for(int i=0;i<7;i++)s.observe(i%2==0?.3f:0,1000+i*200,.02f*i,0,0);
    check(!EarlyRelief.eligible(s),"unstable temporal filter");
    s.reset();
    for(int i=0;i<7;i++)s.observe(.02f,1000+i*200,.02f*i,0,0,false);
    check(!EarlyRelief.eligible(s),"datum verification");
    System.out.println("PASS: "+count+" synthetic early-relief freshness, coherence, band and isolation checks");
  }
}
