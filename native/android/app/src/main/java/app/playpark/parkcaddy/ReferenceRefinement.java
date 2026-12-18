package app.playpark.parkcaddy;

/** Rechecks the SAME tracked reference plane; never fits the visible terrain flat. */
final class ReferenceRefinement {
  enum State { READY, VERIFYING, APPLY, RESET_REQUIRED }
  private final ReferenceWindow window=new ReferenceWindow();
  State state=State.READY;
  float correction;
  private long checkingSince=-1;
  void clear(){window.clear();state=State.READY;correction=0;checkingSince=-1;}
  /** A missed frame is not a new sample. add() enforces the gap on the next valid hit. */
  State unavailable(){
    correction=0;
    if(state==State.APPLY)state=State.VERIFYING;
    return state;
  }
  void changedPlane(){
    window.clear();
    unavailable();
  }
  boolean needsGuidance(long now){
    return state==State.VERIFYING&&checkingSince>=0&&now-checkingSince>=4000;
  }
  State observe(float delta,long now) {
    correction=0;
    if(!Float.isFinite(delta)||Math.abs(delta)>.15f){
      window.clear();checkingSince=-1;return state=State.RESET_REQUIRED;
    }
    if(Math.abs(delta)<=.03f){clear();return state;}
    if(checkingSince<0)checkingSince=now;
    if(window.add(delta,now)){
      correction=window.median();return state=State.APPLY;
    }
    return state=State.VERIFYING;
  }
  static float planeHeight(float x,float z,float px,float py,float pz,float nx,float ny,float nz){
    if(!Float.isFinite(x)||!Float.isFinite(z)||!Float.isFinite(px)||!Float.isFinite(py)
        ||!Float.isFinite(pz)||!Float.isFinite(nx)||!Float.isFinite(ny)||!Float.isFinite(nz)||ny<.5f)return Float.NaN;
    return py-(nx*(x-px)+nz*(z-pz))/ny;
  }
}
