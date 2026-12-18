package app.playpark.parkcaddy;

import java.util.Arrays;

/** Start-centred transect. The graph always shows admitted terrain, even if the
 * user separately chooses a hypothetical constant grade for a rolling line. */
final class PlanningProfile {
  final float[] distances, heights;
  final int[] states; // 0 missing, 1 current, 2 previous
  final float[] cross;
  final int span;
  final boolean manual;
  final float rise;
  RollForecast.Result route;
  final int available;
  final boolean complete;

  PlanningProfile(TerrainMap map,float dx,float dz,int span,int mass,int turf,
      boolean manual,float rise,float lateralGrade,boolean calculate){
    this.span=span;this.manual=manual;this.rise=rise;
    int n=span>10?4:5;
    distances=new float[n+1];heights=new float[n+1];cross=new float[n];states=new int[n+1];
    Arrays.fill(heights,Float.NaN);Arrays.fill(cross,Float.NaN);
    heights[0]=0;states[0]=1;
    int count=0;
    for(int i=1;i<=n;i++){
      float d=distances[i]=span*i/(float)n,x=dx*d,z=dz*d;
      SurfaceFit.Sample sample=map.fit.at(x,z);
      if(sample!=null){
        heights[i]=sample.height;states[i]=1;
        float transverse=sample.dz*dx-sample.dx*dz;
        cross[i-1]=Math.abs(transverse)>sample.gradeError?transverse:0;
        count++;
      }else{
        RangeOverlay.Sample h=map.height(x,z);
        if(h!=null){heights[i]=h.height;states[i]=h.state;}
      }
    }
    available=count;complete=count==n;
    if(!calculate)return;
    if(manual){
      float[] y=new float[n+1],g=new float[n];
      for(int i=1;i<=n;i++)y[i]=rise*distances[i]/span;
      Arrays.fill(g,lateralGrade);
      route=RollForecast.solve(distances,y,g,mass,turf);
    }else if(complete){
      // Average adjacent transverse grades. The first segment uses its
      // first supported grade because the reference itself defines zero only.
      for(int i=n-1;i>0;i--)cross[i]=(cross[i]+cross[i-1])*.5f;
      route=RollForecast.solve(distances,heights,cross,mass,turf);
    }
  }

  float routeHeight(float along){
    if(manual)return rise*along/span;
    int n=cross.length;
    float t=Math.max(0,Math.min(n,n*along/span));
    int i=Math.min(n-1,(int)t);
    return heights[i]+(t-i)*(heights[i+1]-heights[i]);
  }
  static int[] ranges(int span){
    if(span>10)return new int[]{50,75,100};
    return span==10?new int[]{2,6,10}:new int[]{1,3,5};
  }
}
