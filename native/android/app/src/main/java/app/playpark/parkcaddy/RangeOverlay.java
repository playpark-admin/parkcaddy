package app.playpark.parkcaddy;
/** Display geometry only, never measured terrain. */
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
}
