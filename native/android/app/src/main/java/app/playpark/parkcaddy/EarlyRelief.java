package app.playpark.parkcaddy;

import java.util.Arrays;

/**
 * GL-thread display hints only. Never add these values to the terrain, cache,
 * calibration, slope fit, labels, or forecast. The input has already passed
 * the selected raw depth confidence and per-frame spread gates.
 */
final class EarlyRelief {
  static final long MAX_AGE_MS=450;
  private static final float NONE=Float.NaN;
  // Match the three observed grid bands. Skip bins rounded onto a coarser
  // boundary if they do not lie on that band's lattice. No snapping or filling.
  private static final int R1=RangePolicy.LIMITS[0],R2=RangePolicy.LIMITS[1],R3=RangePolicy.LIMITS[2];
  private static final int S1=RangePolicy.STEPS[0],S2=RangePolicy.STEPS[1],S3=RangePolicy.STEPS[2];
  private static final int W1=2*(R1/S1)+1,W2=2*(R2/S2)+1,W3=2*(R3/S3)+1;
  private static final int OFFSET2=W1*W1,OFFSET3=OFFSET2+W2*W2,SIZE=OFFSET3+W3*W3;
  // No per-pixel or per-frame allocations or boxed key lookups. A sequence
  // number invalidates unsupported cells without clearing the grid each frame.
  private final int[] seen=new int[SIZE];
  private final float[] last=new float[SIZE],pair=new float[SIZE];
  private int frame;
  private long stamp,time,previousTime;

  static boolean eligible(StableHeight estimate){
    if(estimate==null||estimate.uncertain||estimate.observationCount()==0
        ||(estimate.published&&!estimate.valid()))return false;
    String reason=estimate.decision;
    return "insufficient_samples".equals(reason)||"insufficient_duration".equals(reason)
        ||"translation_required".equals(reason)||"accepted".equals(reason);
  }

  long expiresAt(){return previousTime>0?previousTime+MAX_AGE_MS:0;}
  void clear(){
    Arrays.fill(seen,0);
    frame=0;stamp=time=previousTime=0;
  }

  // Call even on an empty raw depth frame to break temporal continuity.
  // Timestamps are depth image nanoseconds, now is elapsedRealtime millis.
  void beginFrame(long depthTimestamp,long now){
    if(depthTimestamp<=stamp||now<=time)return;
    if(frame==Integer.MAX_VALUE)clear();
    previousTime=depthTimestamp-stamp<=MAX_AGE_MS*1000000L?time:0;
    stamp=depthTimestamp;time=now;frame++;
  }

  private static int spacing(int x,int z){
    if(x< -R3||x>R3||z< -R3||z>R3)return 0;
    int r=x*x+z*z;
    return r<=R1*R1?S1:r<=R2*R2?S2:r<=R3*R3?S3:0;
  }
  private static int index(int x,int z,int step){
    if(step==S1)return (z+R1)*W1+x+R1;
    if(step==0||x%step!=0||z%step!=0)return -1;
    if(step==S2)return OFFSET2+(z+R2)/step*W2+(x+R2)/step;
    return OFFSET3+(z+R3)/step*W3+(x+R3)/step;
  }

  // A missing, rejected or contradictory frame starts a new pair. Repeated
  // camera frames of the same raw depth image cannot advance the preview.
  void observe(int ix,int iz,float y,long depthTimestamp,long now){
    if(depthTimestamp!=stamp)beginFrame(depthTimestamp,now);
    if(frame==0||stamp!=depthTimestamp||now!=time)return;
    int k=index(ix,iz,spacing(ix,iz));
    if(k<0)return;
    if(!Float.isFinite(y)||Math.abs(y)>2){
      seen[k]=frame;last[k]=pair[k]=NONE;return;
    }
    if(seen[k]==frame)return;
    float before=last[k];
    pair[k]=frame>1&&seen[k]==frame-1&&Math.abs(before-y)<=StableHeight.MAX_MAD_M
        ?.5f*(before+y):NONE;
    last[k]=y;seen[k]=frame;
  }

  private float neighbor(int x,int z,int step){
    if(spacing(x,z)!=step)return NONE;
    int k=index(x,z,step);
    return k>=0&&seen[k]==frame?pair[k]:NONE;
  }

  // Returns NaN whenever support has lapsed. Each axis needs independent
  // neighboring evidence in both frames. Do not use an isolated local spike
  // or a vertical step to infer the surrounding surface.
  float height(int ix,int iz,long now){
    if(previousTime==0||now<time||now-previousTime>MAX_AGE_MS)return NONE;
    int step=spacing(ix,iz),k=index(ix,iz,step);
    if(k<0||seen[k]!=frame||!Float.isFinite(pair[k]))return NONE;
    float y=pair[k],limit=Math.min(.12f,.02f+.025f*step);
    float low=Float.POSITIVE_INFINITY,high=Float.NEGATIVE_INFINITY;
    int axes=0;
    for(int side=0;side<4;side++){
      int delta=(side&1)==0?step:-step;
      float h=side<2?neighbor(ix+delta,iz,step):neighbor(ix,iz+delta,step);
      if(!Float.isFinite(h))continue;
      if(Math.abs(h-y)>limit)return NONE;
      axes|=side<2?1:2;
      low=Math.min(low,h);high=Math.max(high,h);
    }
    return axes==3&&y>=low-StableHeight.MAX_MAD_M&&y<=high+StableHeight.MAX_MAD_M?y:NONE;
  }
}
