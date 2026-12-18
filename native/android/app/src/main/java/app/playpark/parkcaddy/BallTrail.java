package app.playpark.parkcaddy;

import java.util.Arrays;

/** Image coordinates are meaningful only while the original phone pose and crop hold. */
final class BallTrail {
  static final int MAX_POINTS=256;
  private static final double MIN_ROTATION_DOT=Math.cos(Math.toRadians(.6)*.5);
  private final float[] pose=new float[7]; // translation followed by quaternion xyzw
  private final float[] points=new float[2*MAX_POINTS];
  private int width,height,rotation,count;
  private float seedRadius;
  private long lastTime;

  void reset(){
    width=height=rotation=count=0;lastTime=0;seedRadius=0;
    Arrays.fill(points,0);Arrays.fill(pose,0);
  }

  // Compare against the original pose, not the last update, to catch cumulative drift.
  boolean align(int w,int h,int r,float[] p){
    if(w<=0||h<=0||p==null||p.length<7){reset();return false;}
    double norm=0,original=0,dot=0,shift=0;
    for(int i=0;i<7;i++){
      if(!Float.isFinite(p[i])){reset();return false;}
      if(i<3){double diff=p[i]-pose[i];shift+=diff*diff;}
      else {norm+=(double)p[i]*p[i];original+=(double)pose[i]*pose[i];dot+=(double)p[i]*pose[i];}
    }
    if(Math.abs(norm-1)>.01){reset();return false;}
    if(width==0){
      width=w;height=h;rotation=r;System.arraycopy(p,0,pose,0,7);
    }else if(w!=width||h!=height||r!=rotation||shift>.012*.012
        ||Math.abs(dot)<MIN_ROTATION_DOT*Math.sqrt(norm*original)){
      reset();return false;
    }
    return true;
  }

  // True also includes an observed but stationary point. Never invent a new coordinate.
  boolean observe(float x,float y,float radius,long time){
    if(width==0||!Float.isFinite(x)||!Float.isFinite(y)||!Float.isFinite(radius)
        ||x<0||y<0||x>=width||y>=height||radius<=0||time<=lastTime||count>=MAX_POINTS)return false;
    lastTime=time;
    if(count==0)seedRadius=radius;
    else{
      float dx=x-points[2*count-2]*width,dy=y-points[2*count-1]*height;
      // Starting requires larger displacement than sampling an already moving ball.
      float minSide=Math.min(width,height);
      double threshold=count==1?Math.max(.016*minSide,.70*seedRadius):Math.max(.004*minSide,.25*radius);
      if(Math.hypot(dx,dy)<threshold)return true;
    }
    points[2*count]=x/width;points[2*count+1]=y/height;
    count++;return true;
  }
  int size(){return count;}
  float[] snapshot(){return Arrays.copyOf(points,2*count);}
}
