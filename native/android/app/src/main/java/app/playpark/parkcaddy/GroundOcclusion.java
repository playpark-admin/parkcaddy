package app.playpark.parkcaddy;

import java.util.Arrays;

/**
 * Short-lived visual occlusion evidence, confined to the renderer thread.
 * Both depths are positive camera-axis distances in the same units. The caller
 * supplies only high-confidence raw pixels, projected to this frame's NDC.
 * Missing, mixed and stale evidence leaves the underlying grid visible.
 */
final class GroundOcclusion {
  private static final int COLS=60,ROWS=96,SIZE=COLS*ROWS;
  static final long MAX_AGE_MS=140;
  private final int[] count=new int[SIZE];
  private final float[] minZ=new float[SIZE],maxZ=new float[SIZE];
  private final float[] sumX=new float[SIZE],sumY=new float[SIZE];
  private long stamp,at=-1;
  // Frozen transform for this depth image, not for the most recent UI redraw.
  // Map inputs are metric. Clip W already removes the calibration scale.
  private final float[] depthClip=new float[16];
  void begin(long stampNs,long nowMs,float[] mapToClip){
    begin(stampNs,nowMs);
    if(collecting)System.arraycopy(mapToClip,0,depthClip,0,16);
  }
  void addMap(float x,float y,float z,float rawDepth){
    float[] m=depthClip;
    float w=m[3]*x+m[7]*y+m[11]*z+m[15];
    if(!(w>.15f))return;
    add((m[0]*x+m[4]*y+m[8]*z+m[12])/w,
        (m[1]*x+m[5]*y+m[9]*z+m[13])/w,rawDepth);
  }
  boolean active(long now){
    return at>=0&&now>=at&&now-at<=MAX_AGE_MS;
  }
  boolean behind(float x,float y,float z,long now){
    float[] m=depthClip;
    float w=m[3]*x+m[7]*y+m[11]*z+m[15];
    return w>.15f&&hidden((m[0]*x+m[4]*y+m[8]*z+m[12])/w,
        (m[1]*x+m[5]*y+m[9]*z+m[13])/w,w,now);
  }
  private boolean collecting;

  void clear(){
    stamp=0;at=-1;collecting=false;
  }

  // The same Raw Depth timestamp must not increase support or renew a mask.
  void begin(long stampNs,long nowMs){
    collecting=stampNs>stamp&&nowMs>=0&&nowMs>=at;
    if(!collecting)return;
    stamp=stampNs;at=nowMs;
    Arrays.fill(count,0); // New observations own their bins, even after an empty frame.
  }

  private static boolean visible(float x,float y){
    return x>=-1&&x<=1&&y>=-1&&y<=1;
  }
  private static int bin(float x,int size){
    return Math.min(size-1,(int)((x+1)*(.5f*size)));
  }

  void add(float nx,float ny,float cameraDepthMeters){
    if(!collecting||!visible(nx,ny)||!(cameraDepthMeters>=.3f&&cameraDepthMeters<=30f))return;
    int k=bin(ny,ROWS)*COLS+bin(nx,COLS);
    if(count[k]==0){
      sumX[k]=nx;sumY[k]=ny;
      minZ[k]=maxZ[k]=cameraDepthMeters;
    }else{
      // A single ray, however many times supplied, is not a surface.
      if(count[k]==1&&sumX[k]==nx&&sumY[k]==ny)return;
      sumX[k]+=nx;sumY[k]+=ny;
      minZ[k]=Math.min(minZ[k],cameraDepthMeters);
      maxZ[k]=Math.max(maxZ[k],cameraDepthMeters);
    }
    count[k]++;
  }

  boolean hidden(float nx,float ny,float gridDepthMeters,long nowMs){
    if(at<0||nowMs<at||nowMs-at>MAX_AGE_MS||!visible(nx,ny)
        ||!Float.isFinite(gridDepthMeters)||gridDepthMeters<=0)return false;
    int col=bin(nx,COLS),row=bin(ny,ROWS);
    int x0=Math.max(0,col-1),x1=Math.min(COLS-1,col+1);
    int y0=Math.max(0,row-1),y1=Math.min(ROWS-1,row+1);
    float x=0,y=0,low=Float.POSITIVE_INFINITY,high=0;
    int support=0;
    for(int j=y0;j<=y1;j++)for(int i=x0;i<=x1;i++){
      int k=j*COLS+i,n=count[k];
      if(n==0)continue;
      // Look across bin boundaries but keep support within one bin radius.
      float dx=(sumX[k]-nx*n)*(.5f*COLS),dy=(sumY[k]-ny*n)*(.5f*ROWS);
      if(dx*dx+dy*dy>(float)n*n)continue;
      low=Math.min(low,minZ[k]);high=Math.max(high,maxZ[k]);
      if(high>=gridDepthMeters||high-low>Math.min(.12f,.035f+.02f*low))return false;
      support+=n;x+=sumX[k];y+=sumY[k];
    }
    if(support<2)return false;
    // Near the horizon even a small displacement can put ordinary turf in
    // front of a grid vertex. Require a larger gap for off-centre evidence.
    float offset=Math.abs(y/support-ny)+.25f*Math.abs(x/support-nx);
    float gap=Math.max(.075f,.04f*gridDepthMeters)
        +Math.min(.16f,offset*gridDepthMeters)*gridDepthMeters;
    return gridDepthMeters-high>gap;
  }
}
