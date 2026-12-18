package app.playpark.parkcaddy;
public final class ReferenceRefinementCheck {
 static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
 static void checkAcquisition(){
   ReferenceWindow.Candidates<String> votes=new ReferenceWindow.Candidates<>();
   for(int i=0;i<9;i++)votes.add("bench",1,false);
   votes.add("paving",2,false);votes.add(new String("paving"),3,false);
   check("paving".equals(votes.choose(null,false)),"repeated ray not counted twice");
   votes.add("start",4,true);
   check("start".equals(votes.choose("paving",true)),"support below player wins");
   votes.add("start2",3,true);votes.add("start2",4,true);
   check("start".equals(votes.choose(new String("start"),true)),"same logical plane survives wrapper and hit order changes");
   check(votes.choose("lost",true)==null,"brief occlusion cannot switch plane");
   check("start2".equals(votes.choose("lost",false)),"new candidate after occlusion");
   ReferenceWindow w=new ReferenceWindow();
   check(w.beginAttempt(0)&&!w.beginAttempt(119)&&w.beginAttempt(120),"ray query throttle");
   check(!w.add(0,120)&&w.keepCandidate(470)&&!w.keepCandidate(471),"bounded candidate hold");
   w.clear();
   for(int i=0;i<13;i++)check(!w.add(.02f,120*i),"actual window duration must reach 1500 ms");
   check(w.add(.02f,1560),"120 ms camera cadence can complete");
   for(int i=14;i<1000;i++)check(w.add(.02f,i*120),"fixed capacity rolling window");
   check(w.observationCount(999*120)==12,"UI capped at 12");
   w.clear();
   for(int i=0;i<12;i++){
     float cameraX=i*.02f;
     float worldShift=i*.03f;
     float support=ReferenceRefinement.planeHeight(0,0,cameraX,worldShift-cameraX*.2f,0,.2f,1,0);
     check(w.add(support-worldShift,1000+i*150)==(i==11),"anchored slope under world drift");
   }
   check(Math.abs(w.median())<.00001,"fixed start unaffected by phone slide");
 }
 public static void main(String[] args){
   checkAcquisition();
   ReferenceRefinement r=new ReferenceRefinement();
   check(r.observe(.02f,1000)==ReferenceRefinement.State.READY,"small residual not rebased");
   for(int i=0;i<11;i++)check(r.observe(.05f,2000+i*150)==ReferenceRefinement.State.VERIFYING,"wait full reference samples");
   check(r.observe(.05f,3650)==ReferenceRefinement.State.APPLY&&Math.abs(r.correction-.05f)<.001,"stable correction");
   r.clear();for(int i=0;i<12;i++)r.observe(-.05f,5000+i*120);
   check(r.state!=ReferenceRefinement.State.APPLY,"12 samples without 1.5sec insufficient");
   check(r.observe(-.05f,6600)==ReferenceRefinement.State.APPLY&&r.correction<0,"negative correction");
   r.clear();for(int i=0;i<10;i++)r.observe(.05f,10000+i*150);
   check(r.observe(.05f,14000)!=ReferenceRefinement.State.APPLY,"gap resets");
   check(r.observe(.2f,15000)==ReferenceRefinement.State.RESET_REQUIRED,"large correction refused");
   check(r.observe(Float.NaN,16000)==ReferenceRefinement.State.RESET_REQUIRED,"invalid refused");
   check(r.observe(0,17000)==ReferenceRefinement.State.READY&&r.correction==0,"recovered datum");
   r.clear();for(int i=0;i<24;i++)r.observe(i%2==0?.04f:.09f,20000+i*150);
   check(r.state==ReferenceRefinement.State.VERIFYING,"unstable plane not corrected");
   check(!r.needsGuidance(23999)&&r.needsGuidance(24000),"extended verification has actionable fallback");
   check(r.unavailable()==ReferenceRefinement.State.VERIFYING,"missing plane cannot validate uncertain datum");
   for(int i=0;i<11;i++)check(r.observe(.07f,25000+i*150)==ReferenceRefinement.State.VERIFYING,"missing evidence discards only correction samples");
   check(r.observe(.07f,26650)==ReferenceRefinement.State.APPLY,"recover from unstable plane");
   check(r.observe(.19f,27000)==ReferenceRefinement.State.RESET_REQUIRED&&
       r.unavailable()==ReferenceRefinement.State.RESET_REQUIRED,"lost plane cannot bypass reset");
   check(r.observe(.01f,28000)==ReferenceRefinement.State.READY&&!r.needsGuidance(31000),"recovered original anchor");
   check(r.observe(.04f,29000)==ReferenceRefinement.State.VERIFYING&&
       r.observe(.02f,29150)==ReferenceRefinement.State.READY&&r.correction==0,"transient offset never rebased");
   for(int i=0;i<11;i++)r.observe(-.06f,30000+i*150);
   for(int i=0;i<20;i++)check(r.unavailable()==ReferenceRefinement.State.VERIFYING,"missing frames never counted");
   check(r.observe(-.06f,31800)==ReferenceRefinement.State.APPLY,"same support survives a short gap");
   r.clear();
   for(int i=0;i<11;i++)r.observe(-.06f,32000+i*150);
   r.changedPlane();
   check(r.observe(-.06f,33650)==ReferenceRefinement.State.VERIFYING,"plane change requires fresh observations");
   check(Math.abs(ReferenceRefinement.planeHeight(1,2,0,0,0,.1f,1,.2f)+.5f)<.001,"plane height at fixed origin preserves slope");
   check(Float.isNaN(ReferenceRefinement.planeHeight(0,0,0,0,0,1,0,0)),"vertical rejected");
   MeasurementPolicy normal=new MeasurementPolicy(false),strict=new MeasurementPolicy(true);
   check(normal.acceptsDepth(30,180)&&!normal.acceptsDepth(30.01f,255),"30m boundary");
   check(!normal.acceptsDepth(20,179)&&!strict.acceptsDepth(20,209),"confidence unchanged at far distance");
   check(!normal.acceptsFrame(1,0,0)&&!normal.acceptsFrame(2,0,.121f),"frame gates unchanged");
   check(StableHeight.MIN_SAMPLES==7&&StableHeight.MIN_DURATION_MS==1200&&StableHeight.MIN_BASELINE_M==.08f,"temporal gates unchanged");
   System.out.println("PASS: reference revalidation, bounded correction, 30m input and unchanged quality gates");
 }
}
