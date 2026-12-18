package app.playpark.parkcaddy;

/** Geometry in the locked, gravity-aligned ground frame. No camera or Android dependencies. */
final class OverlayGeometry {
  private OverlayGeometry() {}
  static int key(int ix,int iz){ return (ix << 16) | (iz & 0xffff); }

  // Intersect the viewing azimuth through the moving camera with a circle centered
  // at the original measurement position. The forward solution may not exist.
  static float[] marker(float x,float z,float dx,float dz,float radius) {
    double length=Math.hypot(dx,dz);
    if(!(length>.015)||!Double.isFinite(length)||!(radius>0))return null;
    double ux=dx/length,uz=dz/length;
    double along=x*ux+z*uz,cross=x*uz-z*ux;
    double det=radius*(double)radius-cross*cross;
    if(!(det>=0))return null;
    double root=Math.sqrt(det), t=-along-root;
    if(t<0)t=-along+root;
    if(!(t>=0)||!Double.isFinite(t))return null;
    return new float[]{(float)(x+ux*t),(float)(z+uz*t)};
  }

  // A ball, shoe or riser should not be joined to turf by stretching a patch
  // over a discontinuity. Apply the same geometric limit along the diagonal.
  static boolean continuous(int dx,int dz,float deltaHeight) {
    float limit=TerrainMath.GRID_METERS*FrameHeight.MAX_SLOPE;
    return (dx!=0||dz!=0)&&deltaHeight*deltaHeight<=limit*limit*(dx*dx+dz*dz);
  }
  // Clip space Y points up. A visible patch faces the camera on its upper side.
  static boolean frontFacing(int bx,int bz,int cx,int cz,float ux,float uy,float vx,float vy){
    return (bx*cz-bz*cx)*(ux*vy-uy*vx)<0;
  }
  static boolean guideCandidate(int ix,int iz,long at,long now){
    return at>=0&&now>=at&&now-at<=300&&ix%2==0&&iz%2==0&&visible(ix,iz,3);
  }

  // Signed comparison in metres. The reference plane is not external ground truth.
  static float planeMedian(float[] offsets,int count){
    if(count<3||count>offsets.length)return Float.NaN;
    for(int i=0;i<count;i++)if(!Float.isFinite(offsets[i]))return Float.NaN;
    java.util.Arrays.sort(offsets,0,count);
    return .5f*(offsets[(count-1)/2]+offsets[count/2]);
  }
  // Corners are A(0,0) B(1,0) C(0,1) D(1,1). Current and saved
  // surfaces are separate. Never connect two diagonals across a missing cell.
  static int triangles(int mask) {
    switch(mask){
      case 7:return 1;   // ABC
      case 11:return 2;  // ABD
      case 13:return 4;  // ACD
      case 14:return 8;  // BCD
      case 15:return 9;
      default:return 0;
    }
  }

  // A node can round across a spacing boundary. Keep it visible if the
  // center is inside the selected range; never fabricate a substitute cell.
  static boolean visible(int ix,int iz,int meters){
    int r=Math.round(meters/TerrainMath.GRID_METERS);
    return ix*ix+iz*iz<=r*r;
  }

  static boolean live(boolean verifying,boolean valid,boolean disputed,long seen,long lastDepth,long now){
    return !verifying&&valid&&!disputed&&ScanProgress.fresh(seen,now)&&ScanProgress.fresh(lastDepth,now);
  }
}
