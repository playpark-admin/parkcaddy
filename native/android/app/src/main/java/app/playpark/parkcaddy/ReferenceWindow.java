package app.playpark.parkcaddy;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

/** Multiple observations of one tracked plane; no scene-wide slope subtraction. */
final class ReferenceWindow {
 private static final int REQUIRED=12, INTERVAL_MS=120, MIN_SPAN_MS=1500, MAX_GAP_MS=1000;
 // At 120 ms intervals 12 observations span just 1.32 s. Keep enough timestamps
 // to verify the duration of the actual stable window, even after a noisy start.
 private static final int CAPACITY=Math.max(REQUIRED,(MIN_SPAN_MS+INTERVAL_MS-1)/INTERVAL_MS+1);
 private final float[] heights=new float[CAPACITY],sorted=new float[CAPACITY];
 private final long[] times=new long[CAPACITY];
 private int count;
 private long lastAttempt=-1;
 // A newly created anchor can need more than one camera frame to start tracking.
 // This grants time to start only. A paused anchor never supplies observations.
 static boolean keepStart(boolean tracking,boolean stopped,long ageMs,int samples,
                          float dx,float dz,float scale){
   if(stopped||ageMs<0||!Float.isFinite(scale)||scale<=0)return false;
   if(samples==0&&ageMs>MAX_GAP_MS)return false;
   if(!tracking)return samples==0;
   return (dx*dx+dz*dz)*Math.max(1,scale*scale)<=.25f;
 }
 void clear(){count=0;lastAttempt=-1;}
 boolean beginAttempt(long now){
  if(lastAttempt>=0&&now-lastAttempt<INTERVAL_MS)return false;
  lastAttempt=now;
  return true;
 }
 boolean keepCandidate(long now){
  return count>0&&now>=times[count-1]&&now-times[count-1]<=350;
 }
 boolean add(float height,long now){
  if(!Float.isFinite(height))return false;
  if(count>0&&now-times[count-1]<INTERVAL_MS)return false;
  if(count>0&&(now-times[count-1]>MAX_GAP_MS||Math.abs(height-median())>.06f))count=0;
  int drop=0;
  while(count-drop>=REQUIRED&&now-times[drop+1]>=MIN_SPAN_MS)drop++;
  if(drop>0){
   count-=drop;
   System.arraycopy(heights,drop,heights,0,count);
   System.arraycopy(times,drop,times,0,count);
  }
  times[count]=now;heights[count++]=height;
  System.arraycopy(heights,0,sorted,0,count);
  Arrays.sort(sorted,0,count);
  return count>=REQUIRED&&now-times[0]>=MIN_SPAN_MS&&sorted[count-2]-sorted[1]<=.03f;
 }
 int observationCount(long now){
  if(count==0)return 0;
  long age=now-times[count-1];
  return age>=0&&age<=MAX_GAP_MS?Math.min(REQUIRED,count):0;
 }
 float median(){return count==0?0:sorted[count/2];}

 /** One vote per distinct ray per logical plane, never one time sample per hit. */
 static final class Candidates<T> {
  private static final class Support {int rays; boolean underOrigin;}
  private final Map<T,Support> votes=new LinkedHashMap<>();
  void add(T plane,int ray,boolean underOrigin){
   Support support=votes.get(plane);
   if(support==null){support=new Support();votes.put(plane,support);}
   support.rays|=1<<ray;
   support.underOrigin|=underOrigin;
  }
  T choose(T previous,boolean holdIfMissing){
   T best=null;
   int bestScore=0;
   for(Map.Entry<T,Support> vote:votes.entrySet()){
    Support support=vote.getValue();
    // Prefer a floor below the start to a distant table or another raised surface.
    int score=(support.underOrigin?32:0)+(vote.getKey().equals(previous)?16:0)
        +Integer.bitCount(support.rays);
    if(score>bestScore){best=vote.getKey();bestScore=score;}
   }
   if(previous!=null&&holdIfMissing&&!votes.containsKey(previous))return null;
   return best;
  }
 }
}
