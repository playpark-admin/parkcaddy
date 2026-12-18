package app.playpark.parkcaddy;
/** Synthetic regression evidence, not device accuracy or scan-time validation. */
public final class ScanPersistenceCheck {
  private static int checks;
  static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);checks++;}
  static FrameHeight slope(float offset){
    FrameHeight f=new FrameHeight(40,-40);
    for(int a=0;a<5;a++)for(int b=0;b<5;b++){
      float x=10+offset+(a-2)*.2f,z=-10+(b-2)*.2f;
      f.add(x,.1f+.25f*(x-10)+.15f*(z+10),z,220);
    }
    return f;
  }
  static void checkBaseline(){
    // Compare the incremental diameter to a brute force oracle, including
    // capacity eviction, partial expiry, and complete expiry.
    StableHeight estimate=new StableHeight();
    long[] times=new long[240]; float[][] poses=new float[times.length][3];
    java.util.Random random=new java.util.Random(18);
    long now=100; boolean matched=true;
    for(int i=0;i<times.length;i++){
      now+=i<90?42:i==155?5100:100+random.nextInt(210);
      times[i]=now;
      float[] p=poses[i];
      for(int k=0;k<3;k++)p[k]=random.nextFloat()-.5f;
      estimate.observe(0,now,p[0],p[1],p[2]);
      int first=Math.max(0,i-63);
      while(now-times[first]>5000)first++;
      float diameter2=0;
      for(int a=first;a<i;a++)for(int b=a+1;b<=i;b++){
        float d2=0;
        for(int k=0;k<3;k++){
          float d=poses[a][k]-poses[b][k];d2+=d*d;
        }
        diameter2=Math.max(diameter2,d2);
      }
      if(estimate.observationCount()!=i-first+1||
         estimate.lastBaseline!=(float)Math.sqrt(diameter2))matched=false;
    }
    check(matched,"incremental baseline equals full search across expiry and eviction");
  }
  static void checkPersistence(){
    CellObservation cell=new CellObservation();
    for(int i=0;i<8;i++)cell.observe(.10f,1000+i*200,i*.02f,1,0,3,false);
    check(!cell.cache.present&&!cell.estimate.valid()&&cell.estimate.observationCount()==8,
        "provisional reference accumulates evidence without publishing");
    check(cell.observe(.10f,2600,.16f,1,0,3,true)&&cell.cache.seen==2600,
        "confirmed reference admits qualifying evidence on a new frame");
    cell.observe(.32f,2800,0,1,0,3);
    check(cell.cache.seen==2600&&!cell.cache.disputed&&cell.cache.height==.10f,
        "transient spike does not publish or erase the previous height");
    for(int i=0;i<12;i++)cell.observe(.35f,3000+i*200,i*.02f,1,0,3,false);
    check(cell.cache.seen==2600&&cell.cache.height==.10f&&!cell.cache.disputed,
        "unconfirmed reference cannot replace an admitted or disputed level");
    cell.suspendLive();
    cell.observe(.1f,5200,.1f,1,0,3);
    check(cell.estimate.observationCount()==0,"suspension rejects replayed sample");
    for(int i=0;i<7;i++)cell.observe(.1f,5400+i*200,i*.02f,1,0,3);
    check(cell.cache.seen==6600,"fresh post-suspension evidence published");
    cell.observe(Float.NaN,12000,0,1,0,3);
    check(cell.estimate.valid()&&cell.estimate.observationCount()==7,
        "invalid input cannot reset the evidence window");
    for(int i=0;i<6;i++)cell.observe(.35f,12000+i*200,i*.02f,1,0,3);
    check(!cell.estimate.valid()&&cell.cache.seen==6600&&cell.cache.usable(13000),
        "expired evidence cannot contribute to a new interval");
    check(cell.observe(.35f,13200,.12f,1,0,3)&&cell.cache.height==.35f,
        "complete independent window replaces old level after absence");
    for(int i=0;i<7;i++)cell.observe(.39f,20000+i*200,i*.02f,1,0,3);
    check(cell.cache.height==.39f&&cell.cache.seen==21200,"stale level is not blended into a new window");
    cell.cache.accept(.5f,.05f,21200);
    check(cell.cache.height==.39f,"duplicate publication cannot overwrite evidence");
    cell.cache.accept(.5f,-.05f,21400);
    check(cell.cache.seen==21200,"invalid deadband cannot refresh evidence");
  }
  public static void main(String[] args){
    checkBaseline();
    checkPersistence();
    MeasurementPolicy normal=new MeasurementPolicy(false),strict=new MeasurementPolicy(true);
    FrameHeight f=slope(0);
    check(!normal.acceptsFrame(f.count,f.min,f.max),"real slope rejected by old raw spread");
    check(Math.abs(f.evaluate(normal)-.1f)<.0001f&&f.detrended,"slope residual accepted without wider noise gate");
    FrameHeight changedView=slope(.25f);
    check(Math.abs(changedView.mean()-.1f)>.05f,"changing visible region biases old mean");
    check(Math.abs(changedView.evaluate(normal)-.1f)<.0001f,"same grid-center height across views");
    FrameHeight oneSide=slope(.65f);
    check(Float.isNaN(oneSide.evaluate(normal))&&!oneSide.detrended,"one-sided plane cannot extrapolate to the center");
    FrameHeight corner=new FrameHeight(0,0);
    for(int a=-2;a<=4;a++)for(int b=-2;b<=4;b++)if(a+b>0)
      corner.add(a*.1f,a*.04f+b*.01f,b*.1f,220);
    check(Float.isNaN(corner.evaluate(normal))&&!corner.detrended,
        "a bounding box alone cannot support a center outside the sampled triangle");
    FrameHeight strip=new FrameHeight(0,0);
    for(int a=-2;a<=2;a++)for(int b=-2;b<=2;b++)
      strip.add(a*.003f,b*.06f,b*.2f,220);
    check(Float.isNaN(strip.evaluate(normal))&&!strip.detrended,
        "axis-aligned narrow strip cannot bypass the spatial support gate");
    FrameHeight noise=new FrameHeight(0,0);
    for(int a=0;a<5;a++)for(int b=0;b<5;b++)noise.add(a*.1f,((a+b)%2==0?.12f:-.12f),b*.1f,220);
    check(Float.isNaN(noise.evaluate(normal)),"noise is not mistaken for slope");
    FrameHeight wall=new FrameHeight(0,0);
    for(int a=0;a<5;a++)for(int b=0;b<5;b++)wall.add(a*.1f,a*.1f,b*.1f,220);
    check(Float.isNaN(wall.evaluate(normal)),"steep wall cannot use ground slope admission");
    FrameHeight line=new FrameHeight(0,0);
    for(int a=0;a<16;a++)line.add(a*.1f,a*.03f,a*.1f,220);
    check(Float.isNaN(line.evaluate(normal)),"collinear support cannot fit a free plane");
    FrameHeight small=new FrameHeight(0,0);small.add(0,.1f,0,220);
    check(Float.isNaN(small.evaluate(normal)),"one sample still rejected");
    small.add(.1f,.2f,.1f,220);
    check(Float.isFinite(small.evaluate(normal))&&!small.detrended,"small batch preserves original raw-spread gate");
    check(Float.isNaN(small.evaluate(strict)),"strict gate not weakened");
    FrameHeight overflow=new FrameHeight(0,0);
    for(int i=0;i<FrameHeight.CAPACITY+1;i++)overflow.add(i*.001f,i*.001f,i%5*.01f,220);
    check(Float.isNaN(overflow.evaluate(normal)),"overflow cannot hide untested residuals");
    CellObservation c=new CellObservation();
    for(int i=0;i<7;i++)c.observe(.1f,1000+i*200,.02f*i,1,0,10);
    check(c.estimate.valid()&&c.cache.present,"accepted cell has a snapshot");
    long accepted=c.cache.seen;c.suspendLive();
    check(!c.estimate.valid()&&c.cache.usable(5000)&&c.cache.seen==accepted,"suspension preserves display but not live evidence");
    for(int i=0;i<7;i++)c.observe(.1f,5000+i*200,.02f*i,1,0,10);
    check(c.estimate.valid(),"new live evidence must qualify independently");
    long conflictAt=0;float oldHeight=c.cache.height;
    for(int i=0;i<30;i++){
      long now=7000+i*200;c.observe(.35f,now,.02f*i,1,0,10);
      if(c.cache.disputed){conflictAt=now;break;}
    }
    check(conflictAt>0&&c.cache.present&&Math.abs(c.cache.height-oldHeight)<.001f,"conflict retains footprint without refreshing wrong height");
    for(int i=1;i<6;i++)c.observe(.35f,conflictAt+i*200,1+i*.02f,1,0,10);
    check(c.cache.disputed&&!c.estimate.valid(),"six replacement observations do not qualify");
    c.observe(.35f,conflictAt+1200,1.12f,1,0,10);
    check(c.estimate.valid()&&!c.cache.disputed&&Math.abs(c.cache.height-.35f)<.001f,"independent stable correction replaces old height");
    c.cache.rebase(.04f);
    check(Math.abs(c.cache.height+.04f-.35f)<.001f,"datum adjustment preserves world surface");
    check(ResumePolicy.mayRestoreHistoricalCells(500,true,true,.1f,0,0),"short tracking interruption can restore history");
    check(!ResumePolicy.mayRestoreHistoricalCells(10001,true,true,0,0,0),"long interruption cannot restore map");
    check(!ResumePolicy.mayRestoreHistoricalCells(500,true,true,.51f,0,0),"large displacement cannot restore map");
    check(!ResumePolicy.mayRestoreHistoricalCells(500,false,true,0,0,0),"untracked pose cannot restore map");
    check(!ResumePolicy.mayShowStoredCellsAfterPause(),"no unconditional current-reading reuse");
    check(StableHeight.MIN_SAMPLES==7&&StableHeight.MIN_DURATION_MS==1200&&StableHeight.MIN_BASELINE_M==.08f
        &&StableHeight.MAX_MAD_M==.025f&&normal.confidenceMin==180&&normal.frameSpreadMaxMeters==.12f,"original quality thresholds preserved");
    System.out.println("PASS: "+checks+" slope, retention, correction and fail-closed recovery checks; synthetic only");
  }
}
