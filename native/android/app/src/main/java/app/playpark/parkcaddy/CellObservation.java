package app.playpark.parkcaddy;

/** Separate retained display, current evidence, and independently qualified corrections. */
class CellObservation {
  StableHeight estimate=new StableHeight();
  final ObservationCache cache=new ObservationCache();
  private StableHeight correction;
  private long lastSample=-1;

  boolean observe(float y,long now,float x,float vertical,float z,float distance){
    return observe(y,now,x,vertical,z,distance,true);
  }

  boolean observe(float y,long now,float x,float vertical,float z,float distance,boolean allowPublish){
    if(now<=0||now<=lastSample||!Float.isFinite(y)||!Float.isFinite(x)||!Float.isFinite(vertical)
        ||!Float.isFinite(z)||!Float.isFinite(distance)||distance<0)return false;
    // After an absence the whole live window is independent evidence. Retain
    // the historical snapshot separately, never blend it into a new datum
    // or require a second full window just because the old level differed.
    if(lastSample>=0&&now-lastSample>StableHeight.WINDOW_MS)suspendLive();
    lastSample=now;
    boolean accepted=estimate.observe(y,now,x,vertical,z,allowPublish);
    if(estimate.uncertain){
      if(allowPublish)cache.disputed=true;
      if(correction==null)correction=new StableHeight();
      if(correction.observe(y,now,x,vertical,z,allowPublish)){
        estimate=correction;correction=null;accepted=true;
      }
    }else correction=null;
    if(accepted)cache.accept(estimate.y,estimate.deadband(distance),estimate.seen);
    return accepted;
  }
  // Keep the input watermark so a replayed frame cannot start a fresh window.
  void suspendLive(){estimate.reset();correction=null;}
}
