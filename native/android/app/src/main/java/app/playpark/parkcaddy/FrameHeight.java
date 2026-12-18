package app.playpark.parkcaddy;

/** One spatial depth batch. Removes supported ground slope, NOT measurement noise. */
final class FrameHeight {
  static final int MIN_PLANE_POINTS=12, CAPACITY=512;
  static final float MAX_SLOPE=.7f;
  final int ix,iz;
  int count;
  float min=Float.POSITIVE_INFINITY,max=Float.NEGATIVE_INFINITY;
  double sumX,sumZ,sumY,sumXX,sumZZ,sumXZ,sumXY,sumZY,sumConfidence;
  // Most distant bins are sparse. Allocate additional point space only as needed.
  private float[] points=new float[12];
  boolean detrended;
  float residualSpread=Float.NaN;
  float height=Float.NaN,match=Float.NaN;
  // Sparse support near a bin edge can shift height when the viewpoint changes.
  // It may pass the original per-cell gate but cannot calibrate another cell.
  boolean centeredForAlignment(){
    if(detrended)return residualSpread<=.06f;
    if(count<4||max-min>.04f)return false;
    return Math.hypot(sumX/count-TerrainMath.gridMeters(ix),
        sumZ/count-TerrainMath.gridMeters(iz))<=.05;
  }
  FrameHeight(int x,int z){ix=x;iz=z;}
  void add(float x,float y,float z,int confidence){
    if(!Float.isFinite(x)||!Float.isFinite(y)||!Float.isFinite(z))return;
    count++;min=Math.min(min,y);max=Math.max(max,y);
    sumX+=x;sumZ+=z;sumY+=y;sumXX+=(double)x*x;sumZZ+=(double)z*z;
    sumXZ+=(double)x*z;sumXY+=(double)x*y;sumZY+=(double)z*y;sumConfidence+=confidence;
    if(count<=CAPACITY){
      int offset=(count-1)*3;
      if(offset+3>points.length)points=java.util.Arrays.copyOf(points,Math.min(CAPACITY*3,Math.max(48,points.length*2)));
      points[offset]=x;points[offset+1]=y;points[offset+2]=z;
    }
  }
  float mean(){return count==0?Float.NaN:(float)(sumY/count);}
  float averageConfidence(){return count==0?0:(float)(sumConfidence/count);}
  float evaluate(MeasurementPolicy policy){
    detrended=false;residualSpread=Float.NaN;
    if(count>=MIN_PLANE_POINTS&&count<=CAPACITY){
      double mx=sumX/count,mz=sumZ/count,my=sumY/count;
      double xx=sumXX-sumX*mx,zz=sumZZ-sumZ*mz,xz=sumXZ-sumX*mz;
      double xy=sumXY-sumX*my,zy=sumZY-sumZ*my,det=xx*zz-xz*xz;
      // A trace-based condition bound catches thin strips in every orientation,
      // including strips parallel to a grid axis (where xz can be zero).
      double trace=xx+zz;
      if(xx>.0001&&zz>.0001&&det>.0125*trace*trace){
        double sx=(xy*zz-zy*xz)/det,sz=(zy*xx-xy*xz)/det;
        float cx=TerrainMath.gridMeters(ix),cz=TerrainMath.gridMeters(iz);
        if(Math.hypot(sx,sz)<=MAX_SLOPE&&supportsCenter(cx,cz)){
          float low=Float.POSITIVE_INFINITY,high=Float.NEGATIVE_INFINITY;
          for(int i=0;i<count;i++){
            int p=i*3;
            float residual=(float)(points[p+1]-my-sx*(points[p]-mx)-sz*(points[p+2]-mz));
            low=Math.min(low,residual);high=Math.max(high,residual);
          }
          residualSpread=high-low;
          if(policy.acceptsFrame(count,low,high)){
            // Compare the SAME grid location across views, not changing visible-pixel means.
            float result=(float)(my+sx*(cx-mx)+sz*(cz-mz));
            if(Float.isFinite(result)&&Math.abs(result)<=2){detrended=true;return result;}
          }
        }
      }
    }
    return policy.acceptsFrame(count,min,max)?mean():Float.NaN;
  }

  // The center is in the convex hull iff the rays to the samples do not fit
  // in any open semicircle. Track both angle extremes around the first ray
  // with cross products, avoiding a per-cell sort or polygon allocation.
  private boolean supportsCenter(float cx,float cz){
    double ax=0,az=0,loX=0,loZ=0,hiX=0,hiZ=0;
    for(int i=0;i<count*3;i+=3){
      double x=(double)points[i]-cx,z=(double)points[i+2]-cz;
      if(x==0&&z==0)return true;
      if(i==0){ax=loX=hiX=x;az=loZ=hiZ=z;continue;}
      double side=ax*z-az*x;
      if(side==0&&ax*x+az*z<0)return true;
      if(side>0&&hiX*z-hiZ*x>0){hiX=x;hiZ=z;}
      if(side<0&&loX*z-loZ*x<0){loX=x;loZ=z;}
      double cross=loX*hiZ-loZ*hiX;
      if(cross<0||(cross==0&&loX*hiX+loZ*hiZ<0))return true;
    }
    return false;
  }
}
