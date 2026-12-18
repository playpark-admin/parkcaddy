package app.playpark.parkcaddy;

/** Synthetic marker tests only. They do not establish outdoor accuracy. */
public final class ReferenceDistanceCheck {
  private static int checks;
  private static void check(boolean state,String reason){
    if(!state)throw new AssertionError(reason);
    checks++;
  }
  private static boolean close(float a,float b){return Math.abs(a-b)<.00001f;}
  private static TerrainMap map(float scale,long ms,float cx,float cy,int segment,
      float y,float grade,boolean old,boolean verifying){
    TerrainMap m=new TerrainMap(new float[16],cx,cy,0,verifying,segment);
    m.scale=scale;m.depthTimestamp=ms*1000000L;
    for(int i=-3;i<=3;i++)for(int j=1;j<=24;j++){
      float h=y+grade*TerrainMath.gridMeters(i);
      if(old)m.previous(i,-j,h,.01f);
      else m.add(i,-j,h,.002f);
      m.observed(i,-j,ms);
    }
    return m;
  }
  private static TerrainMap flat(float scale,long ms,float x){
    return map(scale,ms,x,1f,7,0,0,false,false);
  }
  private static boolean tap(ReferenceDistance r,TerrainMap map,float distance){
    return r.tap(map,-map.cx,-map.cy,-distance*map.scale);
  }
  private static void marker(ReferenceDistance r,int metres,float scale,float ratio,long start){
    float distance=metres/ratio;
    check(r.target()==metres&&tap(r,flat(scale,start,0),distance),"first tap "+metres+" "+r.hint());
    check(r.collecting()&&!r.confirming()&&r.count()==0&&close(r.markerZ(),-scale*distance),"locked ray");
    for(int i=1;i<=ReferenceDistance.REQUIRED;i++){
      TerrainMap m=flat(scale,start+i*250,.015f*i);
      check(r.observe(m)&&r.count()==i,"new surface "+i+" "+r.hint());
      check(!r.observe(m)&&r.count()==i,"duplicate "+i);
    }
    check(!r.collecting()&&r.confirming()&&r.target()==metres,"second sighting due");
    check(!tap(r,flat(scale,start+2000,.02f),distance)&&r.confirming(),"no repeat at same position");
    check(!tap(r,flat(scale,start+2100,.079f),distance)&&r.confirming(),"8 cm minimum even below unit scale");
    check(tap(r,flat(scale,start+2250,.12f),distance)&&close(r.measured(metres),distance),
        "confirmation "+metres+" "+r.hint());
  }
  private static ReferenceDistance run(float active,float a,float b,float held){
    ReferenceDistance r=new ReferenceDistance();
    marker(r,1,active,a,1000);marker(r,3,active,b,5000);
    check(!r.complete()&&Float.isNaN(r.factor()),"validation mandatory");
    marker(r,5,active,held,9000);
    check(r.complete()&&r.target()==0&&!r.collecting()&&!r.confirming(),"finished");
    return r;
  }
  private static void reject(ReferenceDistance r){
    check(!r.passed()&&Float.isNaN(r.factor())&&!r.hint().isEmpty(),"reject bad calibration");
  }
  public static void main(String[] args){
    ReferenceDistance r=new ReferenceDistance();
    check(r.target()==1&&!r.passed()&&!r.complete()&&Float.isNaN(r.measured(1))
        &&Float.isNaN(r.markerZ())&&Float.isNaN(r.factor()),"empty state");
    check(!r.tap(null,0,-1,-1)&&!r.tap(flat(1,1000,0),0,0,-1)
        &&!r.tap(flat(1,1000,0),Float.NaN,-1,-1),"invalid rays");
    check(!tap(r,map(1,1000,0,1,7,0,0,true,false),1),"history excluded");
    check(!tap(r,map(1,1000,0,1,7,0,0,false,true),1),"verifying excluded");
    check(!tap(r,map(1,1000,0,1,7,.05f,0,false,false),1),"uneven lane");
    check(!tap(r,map(1,1000,0,1,7,0,.06f,false,false),1),"steep cross-slope");
    check(!tap(r,flat(1,1000,0),2)&&!r.collecting(),"wrong mark");
    check(!tap(r,flat(1.2f,1000,0),1),"invalid active scale");
    TerrainMap initial=flat(1,1000,0);
    check(tap(r,initial,1)&&!tap(r,initial,1)&&r.count()==0,"taps do not fill time window");
    initial.depthTimestamp+=250000000L;initial.observed(0,-20,1250);
    check(!r.observe(initial)&&r.count()==0,"far cells cannot advance a local observation");
    check(!r.observe(flat(1,1250,0))&&r.count()==0,"duplicate depth despite new local time");
    check(r.observe(flat(1,1500,0))&&r.count()==1,"fresh local time");
    check(!r.observe(flat(1,1510,0))&&r.count()==1,"dense burst insufficient");
    check(r.observe(flat(1,7000,0))&&r.count()==1,"old window expired");
    check(!r.observe(map(1,7250,0,1,8,0,0,false,false))&&!r.collecting()&&r.count()==0,"segment reset");

    check(tap(r,flat(1,1000,0),1),"restart");
    check(!r.observe(flat(.99f,1250,0))&&!r.collecting(),"scale reset");
    check(tap(r,flat(1,1000,0),1),"restart before mismatch");
    for(int i=1;i<=7;i++)r.observe(flat(1,1000+i*250,.02f*i));
    check(!tap(r,flat(1,3000,.12f),1.06f)&&!r.collecting()&&!r.confirming()
        &&r.target()==1&&Float.isNaN(r.measured(1)),"mismatched marker requires redo");

    r.reset();
    check(r.tap(map(1,1000,0,1,7,.02f,0,false,false),0,-.98f,-1)&&close(r.markerZ(),-1)&&close(r.markerY(),.02f),
        "ray intersects local elevation instead of assuming zero");
    for(int i=1;i<=7;i++)r.observe(map(1,1000+i*250,.01f*i,1,7,
        i%2==0?-.015f:.015f,0,false,false));
    check(!r.collecting()&&!r.confirming()&&r.target()==1,"excessive temporal spread");
    r.reset();
    marker(r,1,1,1,1000);
    check(!r.tap(flat(1,5000,0),.4f,-1,-3)&&r.target()==3&&!r.collecting(),"marks must align");
    check(tap(r,flat(1,5050,0),3),"start next mark");
    r.retry();check(!r.collecting()&&r.target()==3&&close(r.measured(1),1),"retry keeps previous mark");
    check(!r.observe(map(1,5250,0,1,8,0,0,false,false))&&r.target()==1,"lost anchor between marks");

    r=run(1,1.04f,1.04f,1.04f);
    check(r.passed()&&close(r.factor(),1.04f),"correct short measurement");
    r.retry();check(!r.passed()&&r.target()==1&&Float.isNaN(r.measured(1)),"retry resets terminal state");
    r=run(1,.94f,.94f,.94f);
    check(r.passed()&&close(r.factor(),.94f),"correct long measurement");
    r=run(1.04f,.97f,.97f,.97f);
    check(r.passed()&&close(r.factor(),.97f),"absolute scale after prior correction");
    r=run(1.04f,1.04f,1.04f,1.04f);
    check(r.passed()&&close(r.factor(),1.04f),"retain validated active factor");
    r=run(1,1.005f,1.004f,1.01f);
    check(r.passed()&&r.factor()==1,"noise no-op");
    r=run(1,1.04f,1.04f,1.05f);
    check(r.passed()&&close(r.factor(),1.04f),"held out mark does not change fit");
    check(close(run(1,.92f,.92f,.92f).factor(),.92f)
        &&close(run(1,1.08f,1.08f,1.08f).factor(),1.08f),"bounds inclusive");
    reject(run(1,1.09f,1.09f,1.09f));reject(run(1,.91f,.91f,.91f));
    reject(run(1,1.03f,.99f,1.005f));reject(run(1,1.04f,1.04f,1.08f));
    reject(run(1,1.02f,1.02f,1.01f));reject(run(1,1,1,.97f));
    reject(run(1,1.01f,1.01f,1.026f));
    System.out.println("ReferenceDistanceCheck PASS ("+checks+" checks)");
  }
}
