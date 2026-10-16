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
   check(!new MeasurementPolicy(false).acceptsDepth(30,255),"no relaxed depth gate");
   System.out.println("PASS: 16 range/level/guide checks; not field accuracy validation");
 }
}
