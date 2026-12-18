package app.playpark.parkcaddy;

/** Raw Depth uses GPU texture intrinsics scaled to its size; depth is axial mm. */
final class DepthGeometry {
  static float[] unproject(int x, int y, int millimeters,
      float fx, float fy, float cx, float cy) {
    float[] point=new float[3];
    unproject(x,y,millimeters,fx,fy,cx,cy,point);
    return point;
  }
  static void unproject(int x,int y,int millimeters,float fx,float fy,float cx,float cy,float[] point) {
    float d=millimeters*.001f;
    point[0]=(x-cx)*d/fx;point[1]=-(y-cy)*d/fy;point[2]=-d;
  }
}
