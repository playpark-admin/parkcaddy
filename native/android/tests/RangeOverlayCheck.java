package app.playpark.parkcaddy;
public final class RangeOverlayCheck {
 static void check(boolean value,String name){if(!value)throw new AssertionError(name);}
 public static void main(String[] args){
   check(RangeOverlay.roll(0,1)==0,"level");
   check(Math.abs(RangeOverlay.roll(.5f,.8660254f)-30)<.01,"roll sign");
   check(Math.abs(RangeOverlay.roll(-.5f,.8660254f)+30)<.01,"reverse roll");
   check(Float.isNaN(RangeOverlay.roll(0,0)),"vertical ambiguity");
   check(Float.isNaN(RangeOverlay.roll(Float.NaN,1)),"invalid pose");
   float[] m=new float[16];m[0]=m[5]=1;m[11]=-1;
   check(RangeOverlay.project(m,0,0,1)==null,"behind camera");
   check(RangeOverlay.project(m,0,0,-.1f)==null,"near clipping");
   check(RangeOverlay.project(m,100,0,-1)==null,"offscreen");
   check(RangeOverlay.project(m,0,0,-60)!=null,"far reference geometry");
   check(RangeOverlay.label(60,true).contains("추정"),"far disclaimer");
   check(RangeOverlay.label(6,false).contains("보장 아님"),"range disclaimer");
   ScanGuide g=new ScanGuide();
   ScanProgress shown=ScanProgress.measuring(9,4,2,8,.1f,1400,"accepted",true,0);
   check(g.update(shown,true,true,true,12,45,0,.1f,1000).phase==ScanGuide.Phase.SHOWING,"peripheral cells visible");
   ScanProgress missing=ScanProgress.measuring(0,0,0,0,0,0,"",false,15000);
   ScanGuide.State help=new ScanGuide().update(missing,true,true,true,12,45,0,0,15000);
   check(help.action==ScanGuide.Action.REOBSERVE&&help.reason.equals("observation_help"),"timeout not masked");
   check(!help.showReadings,"no fabricated readings");
   check(new ScanGuide().update(shown,false,true,false,12,45,0,0,1000).phase!=ScanGuide.Phase.SHOWING,"tracking loss");
   check(new MeasurementPolicy(false).acceptsDepth(30,255)&&!new MeasurementPolicy(false).acceptsDepth(30.01f,255),"30m limit");
   int[] rings=RangeOverlay.radii();
   check(java.util.Arrays.equals(rings,new int[]{5,30,80}),"only 5m 30m 80m guide geometry");
   rings[0]=10;
   check(RangeOverlay.radii()[0]==5,"guide list cannot be mutated across frames");
   // Known pinhole geometry: camera 1m above a flat plane, looking horizontally.
   // A common reference-height/AR scale error can move BOTH rings by a factor two.
   float[] p=new float[16];p[0]=.8f;p[5]=1;p[11]=-1;p[13]=-1;
   check(Math.abs(RangeOverlay.project(p,0,0,-6)[1]+1f/6)<.00001,"1m camera / 6m ground");
   check(Math.abs(RangeOverlay.project(p,0,0,-30)[1]+1f/30)<.00001,"1m camera / 30m ground");
   float[] wrong=p.clone();wrong[13]=-2;
   check(Math.abs(RangeOverlay.project(wrong,0,0,-6)[1]-RangeOverlay.project(p,0,0,-3)[1])<.00001,"height bias mimics half-distance 6m");
   check(Math.abs(RangeOverlay.project(wrong,0,0,-30)[1]-RangeOverlay.project(p,0,0,-15)[1])<.00001,"height bias mimics half-distance 30m");
   // An observed slope updates the elevation, but never extrapolates through missing cells.
   RangeOverlay.Sample slope=RangeOverlay.terrain(.125f,-.125f,1,
       (ix,iz)->new RangeOverlay.Sample(TerrainMath.gridMeters(ix)*.1f+TerrainMath.gridMeters(iz)*.2f,1));
   check(slope!=null&&Math.abs(slope.height+.0125f)<.00001&&slope.state==1,"bilinear local slope");
   check(RangeOverlay.terrain(.125f,-.125f,1,(ix,iz)->ix==0?null:new RangeOverlay.Sample(1,1))==null,"missing corner stays reference");
   check(RangeOverlay.terrain(0,-30,8,(ix,iz)->null)==null,"no distant slope extrapolation");
   check(RangeOverlay.terrain(0,0,1,(ix,iz)->ix==0&&iz==0?new RangeOverlay.Sample(.2f,1):null).height==.2f,"exact node needs no artificial neighbors");
   check(RangeOverlay.terrain(.125f,.125f,1,(ix,iz)->new RangeOverlay.Sample(.2f,ix==0?2:1)).state==2,"cached surface remains historical");
   check(RangeOverlay.terrain(.125f,.125f,1,(ix,iz)->new RangeOverlay.Sample(Float.NaN,1))==null,"invalid height rejected");
   float[] projected=RangeOverlay.project(p,0,slope.height,-6);
   check(projected!=null&&projected[1]!=RangeOverlay.project(p,0,0,-6)[1],"height actually changes projection");
   // Pitch changes physical projection, never a fixed screen gap.
   float[] tilted=p.clone();double angle=Math.toRadians(25);
   tilted[5]=(float)Math.cos(angle);tilted[9]=-(float)Math.sin(angle);tilted[13]=-(float)Math.cos(angle);
   tilted[7]=-(float)Math.sin(angle);tilted[11]=-(float)Math.cos(angle);tilted[15]=(float)Math.sin(angle);
   float flatGap=RangeOverlay.project(p,0,0,-80)[1]-RangeOverlay.project(p,0,0,-30)[1];
   float tiltedGap=RangeOverlay.project(tilted,0,0,-80)[1]-RangeOverlay.project(tilted,0,0,-30)[1];
   check(Math.abs(flatGap-tiltedGap)>.0001f,"pitch updates range spacing");
   float[] anchors={101,102,103};
   float[] labels=RangeOverlay.labelCenters(anchors,20,200,23);
   check(labels[1]-labels[0]>=23&&labels[2]-labels[1]>=23,"compressed labels spread only in lane");
   check(anchors[0]==101&&anchors[2]==103,"leaders retain actual anchors");
   float[] packed=RangeOverlay.labelCenters(new float[]{195,198,199},20,200,23);
   check(packed[0]>=20&&packed[2]<=200&&packed[1]-packed[0]>=23,"right lane stays in bounds");
   check(RangeOverlay.labelCenters(new float[0],20,30,23).length==0,"empty scene");
   System.out.println("PASS: range steps, observed surface, history, projection and label layout; not field accuracy validation");
 }
}
