package app.playpark.parkcaddy;

import java.util.HashMap;

/** Per-pose snapshot. Only admitted observations are used to fit gradients.
 * Stored heights may be displayed separately but never enter a live fit. */
final class TerrainMap {
  final float[] matrix;
  final float cx,cy,cz;
  final boolean verifying;
  final int segment;
  // Only a newly accepted live measurement may advance the reference wizard.
  float scale=1f;
  // Both poses refer to the same starting plane. The difference is camera motion.
  float initialCameraHeight=Float.NaN;
  boolean hasTerrain(){return !points.isEmpty();}
  String cameraLabel(){
    if(verifying||!Float.isFinite(initialCameraHeight)||!Float.isFinite(cy))return "";
    int start=Math.round(initialCameraHeight*100),now=Math.round(cy*100),diff=now-start;
    return "폰 높이   처음 "+start+"  →  지금 "+now+" cm   ("+(diff>0?"+":"")+diff+")";
  }
  long depthTimestamp;
  private final HashMap<Integer,Long> ticks=new HashMap<>();
  void observed(int ix,int iz,long seen){
    if(!verifying&&seen>0)ticks.put(OverlayGeometry.key(ix,iz),seen);
  }
  long seen(int ix,int iz){
    int key=OverlayGeometry.key(ix,iz);
    RangeOverlay.Sample h=points.get(key);
    return h!=null&&h.state==1?ticks.getOrDefault(key,0L):0L;
  }
  final SurfaceFit fit=new SurfaceFit();
  private final HashMap<Integer,RangeOverlay.Sample> points=new HashMap<>();
  private final RangeOverlay.Heights lookup=(ix,iz)->points.get(OverlayGeometry.key(ix,iz));
  TerrainMap(float[] transform,float x,float y,float z,boolean verifying,int segment){
    matrix=transform.clone();cx=x;cy=y;cz=z;this.verifying=verifying;this.segment=segment;
  }
  void add(int ix,int iz,float height,float mad){
    if(verifying||!Float.isFinite(height))return;
    points.put(OverlayGeometry.key(ix,iz),new RangeOverlay.Sample(height,1));
    fit.add(TerrainMath.gridMeters(ix),TerrainMath.gridMeters(iz),height,mad,true);
  }
  void previous(int ix,int iz,float height,float band){
    if(verifying||!Float.isFinite(height)||!Float.isFinite(band))return;
    points.putIfAbsent(OverlayGeometry.key(ix,iz),new RangeOverlay.Sample(height,2));
  }
  RangeOverlay.Sample height(float x,float z){
    float r=(float)Math.hypot(x,z);
    if(!Float.isFinite(r)||r>30.0001f||verifying)return null;
    return RangeOverlay.terrain(x,z,RangePolicy.step(r),lookup);
  }
}
