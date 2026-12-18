package app.playpark.parkcaddy;

/** A display snapshot of an admitted observation, NEVER fresh measurement evidence. */
final class ObservationCache {
  static final long MAX_AGE_MS=600000;
  float height,deadband;long seen;boolean present,rebased,disputed;
  void accept(float y,float band,long at){
    if(!Float.isFinite(y)||!Float.isFinite(band)||band<0||at<=seen)return;
    height=y;deadband=band;seen=at;present=true;rebased=false;disputed=false;
  }
  boolean usable(long now){return present&&now>=seen&&now-seen<=MAX_AGE_MS;}
  void clear(){present=rebased=disputed=false;}
  void rebase(float delta){
    if(!present||!Float.isFinite(delta))return;
    height-=delta;rebased=true; // Anchor rises by delta, so world position is preserved.
  }
}
