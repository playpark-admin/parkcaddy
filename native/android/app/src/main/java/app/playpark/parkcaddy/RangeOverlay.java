package app.playpark.parkcaddy;
/** Metric reference geometry, optionally draped over admitted local terrain. */
final class RangeOverlay {
  static float roll(float upX,float upY) {
    if(!Float.isFinite(upX)||!Float.isFinite(upY)||Math.hypot(upX,upY)<.15) return Float.NaN;
    return (float)Math.toDegrees(Math.atan2(upX,upY));
  }
  static float[] project(float[] m,float x,float y,float z) {
    float w=m[3]*x+m[7]*y+m[11]*z+m[15];
    if(!Float.isFinite(w)||w<.15f)return null;
    float px=(m[0]*x+m[4]*y+m[8]*z+m[12])/w,py=(m[1]*x+m[5]*y+m[9]*z+m[13])/w;
    if(!Float.isFinite(px)||!Float.isFinite(py)||Math.abs(px)>1.3f||Math.abs(py)>1.3f)return null;
    return new float[]{px,py};
  }
  static String label(int meters,boolean far) {
    return far?meters+"m 추정 · 평면 가정":meters+"m 관측 범위 · 보장 아님";
  }
  static int[] radii() {
    // Three fixed display guides, independent of the depth-observation range.
    return new int[]{5,30,80};
  }
  static final class Sample {
    final float height;final int state; // 1=current admitted, 2=historical; null=unknown.
    Sample(float h,int s){height=h;state=s;}
  }
  interface Heights { Sample at(int ix,int iz); }
  // Interpolate only inside a fully observed cell. Never extrapolate a near slope to 80m.
  static Sample terrain(float x,float z,int step,Heights heights) {
    if(!Float.isFinite(x)||!Float.isFinite(z)||step<=0)return null;
    float spacing=TerrainMath.GRID_METERS*step;
    int ix=(int)Math.floor(x/spacing)*step,iz=(int)Math.floor(z/spacing)*step;
    float u=(x-TerrainMath.gridMeters(ix))/spacing,v=(z-TerrainMath.gridMeters(iz))/spacing;
    float sum=0;int state=1;
    for(int a=0;a<=1;a++)for(int b=0;b<=1;b++){
      float weight=(a==0?1-u:u)*(b==0?1-v:v);if(weight<.000001f)continue;
      Sample point=heights.at(ix+a*step,iz+b*step);
      if(point==null||!Float.isFinite(point.height)||(point.state!=1&&point.state!=2))return null;
      sum+=weight*point.height;if(point.state==2)state=2;
    }
    return new Sample(sum,state);
  }
  // Labels may separate for legibility; their leaders still point to true projected positions.
  static float[] labelCenters(float[] anchors,float top,float bottom,float gap) {
    if(anchors.length==0)return new float[0];
    if(bottom-top<gap*(anchors.length-1))throw new IllegalArgumentException("Label lane too small");
    float[] out=anchors.clone();
    for(int i=0;i<out.length;i++)out[i]=Math.max(i==0?top:out[i-1]+gap,Math.min(bottom,out[i]));
    if(out[out.length-1]>bottom){
      out[out.length-1]=bottom;
      for(int i=out.length-2;i>=0;i--)out[i]=Math.min(out[i],out[i+1]-gap);
    }
    return out;
  }
}
