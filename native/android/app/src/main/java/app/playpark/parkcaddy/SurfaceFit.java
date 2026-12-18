package app.playpark.parkcaddy;

import java.util.Arrays;
import java.util.HashMap;

/**
 * Scene-local regression over distinct, admitted map cells. Input axes are
 * gravity-aligned map X/Z in metres, never screen coordinates. The caller
 * must make a new instance on a datum change and supply only live cells.
 * A fit is an estimate, not another observation or evidence for a later fit.
 */
final class SurfaceFit {
  private static final int MIN_CELLS=9;
  static final class Sample {
    final float height,dx,dz,error,gradeError;
    final int count;
    Sample(double h,double x,double z,double noise,double uncertainty,int n) {
      height=(float)h; dx=(float)x; dz=(float)z;
      error=(float)noise; gradeError=(float)uncertainty; count=n;
    }
    // Conservative visibility gate, not a calibrated accuracy interval.
    boolean downhill(){return Math.hypot(dx,dz)>gradeError;}
  }

  private static final class Point {
    final float x,z,y,mad;
    int next;
    Point(float x,float z,float h,float scatter){this.x=x;this.z=z;y=h;mad=scatter;}
  }

  private final HashMap<Integer,Point> points=new HashMap<>();
  // 2 m tiles, built once at first query on a dense scene. Empty/sparse scenes
  // pay no tile allocation. Chain indices double as the previous scan order,
  // so summation and all borderline admission tests stay bit-for-bit unchanged.
  private static final int TILES=32, INDEX_MIN=192;
  private int[] heads, matches;
  private Point[] ordered;
  private boolean indexed;

  private static int tile(double coord) {
    return Math.max(0,Math.min(TILES-1,(int)Math.floor(coord*.5)+TILES/2));
  }
  private void index(){
    if(heads==null)heads=new int[TILES*TILES];
    Arrays.fill(heads,-1);
    if(ordered==null||ordered.length<points.size())ordered=new Point[points.size()];
    int i=0;
    for(Point p:points.values()){
      int key=tile(p.x)*TILES+tile(p.z);
      p.next=heads[key];heads[key]=i;ordered[i++]=p;
    }
    indexed=true;
  }
  void add(float x,float z,float height,float scatter,boolean fresh) {
    if(!fresh||!Float.isFinite(height)||Math.abs(height)>2||!Float.isFinite(scatter)
        ||scatter<0||scatter>StableHeight.MAX_MAD_M||!Float.isFinite(x)||!Float.isFinite(z)
        ||Math.abs(x)>32||Math.abs(z)>32)return;
    // Identical grid locations cannot multiply the statistical support.
    int key=TerrainMath.gridIndex(x)*1021+TerrainMath.gridIndex(z);
    points.put(key,new Point(x,z,height,scatter));
    indexed=false;
  }

  Sample[] profile(float dirX,float dirZ,float[] meters){
    if(meters==null)return new Sample[0];
    Sample[] out=new Sample[meters.length];
    double len=Math.hypot(dirX,dirZ);
    if(!Double.isFinite(len)||len<1e-6)return out;
    for(int i=0;i<meters.length;i++){
      double d=meters[i];
      if(d>0&&d<=30)out[i]=at((float)(dirX/len*d),(float)(dirZ/len*d));
    }
    return out;
  }

  // Scratch is confined to the querying thread. No per-fit neighbour objects.
  private Point[] nearby=new Point[48];
  private double[] weights=new double[48],scratch=new double[48];
  private int n,used;
  private double h,gx,gz,minor,sumWeights;
  private float x,z;

  private void ensureSpace(){
    if(n<nearby.length)return;
    nearby=Arrays.copyOf(nearby,2*n);
    weights=new double[2*n];scratch=new double[2*n];
    if(matches!=null)matches=Arrays.copyOf(matches,2*n);
  }
  private void gather(double radius){
    double bound=radius*radius;
    if(points.size()<INDEX_MIN){
      for(Point p:points.values()){
        double a=p.x-x,b=p.z-z;
        if(a*a+b*b>bound)continue;
        ensureSpace();nearby[n++]=p;
      }
      return;
    }
    if(!indexed)index();
    if(matches==null)matches=new int[nearby.length];
    // Pad only the coarse search to cover the float subtraction used by
    // the original exact test at tile edges. Never expand the fit radius.
    double pad=radius+1e-5;
    int xmax=tile(x+pad),zmax=tile(z+pad),zmin=tile(z-pad);
    for(int i=tile(x-pad);i<=xmax;i++)for(int j=zmin;j<=zmax;j++){
      for(int k=heads[i*TILES+j];k!=-1;k=ordered[k].next){
        Point p=ordered[k];
        double a=p.x-x,b=p.z-z;
        if(a*a+b*b>bound)continue;
        ensureSpace();matches[n++]=k;
      }
    }
    Arrays.sort(matches,0,n);
    for(int i=0;i<n;i++)nearby[i]=ordered[matches[i]];
  }

  Sample at(float targetX,float targetZ){
    double distance=Math.hypot(targetX,targetZ);
    if(!Double.isFinite(distance)||distance>30.0001||points.size()<MIN_CELLS)return null;
    x=targetX;z=targetZ;n=0;
    double pitch=TerrainMath.GRID_METERS*RangePolicy.step((float)distance);
    double radius=3.25*pitch;
    gather(radius);
    if(n<MIN_CELLS)return null;
    for(int i=0;i<n;i++)weights[i]=base(nearby[i]);
    // Bounded robust iteration: recenter on the median residual, progressively
    // downweight isolated anomalies, then exclude them before the final fit.
    for(int k=0;k<4;k++){
      if(!plane(pitch))return null;
      for(int i=0;i<n;i++)scratch[i]=residual(nearby[i]);
      h+=median(n);
      for(int i=0;i<n;i++)scratch[i]=Math.abs(residual(nearby[i]));
      double width=Math.max(.009,2.5*1.4826*median(n));
      if(k==3)width=Math.min(.035,Math.max(.014,width*1.4));
      for(int i=0;i<n;i++){
        Point p=nearby[i];
        double u=residual(p)/width;
        weights[i]=k==3?(Math.abs(u)<=1?base(p):0):base(p)/(1+u*u);
      }
    }
    if(!plane(pitch)||used*5<4*n||!surrounded(pitch)||Math.abs(h)>2||Math.hypot(gx,gz)>.7)return null;

    int m=0;double squares=0;
    for(int i=0;i<n;i++)if(weights[i]>0){
      Point p=nearby[i]; double e=residual(p);
      scratch[m++]=Math.abs(e); squares+=e*e;
    }
    double rms=Math.sqrt(squares/(m-3));
    double scatter=1.4826*median(m);
    if(rms>.018||scatter>.016)return null;
    if(!agreesLocally(true,gx,pitch)||!agreesLocally(false,gz,pitch))return null;
    m=0;
    for(int i=0;i<n;i++)if(weights[i]>0)scratch[m++]=nearby[i].mad;
    double noise=Math.max(.004,Math.max(Math.max(rms,scatter),1.4826*median(m)));
    // Weakest spatial axis governs arrow visibility. Temporal noise can be
    // shared by neighbouring cells, so cap the effective independent count.
    double effective=Math.min(20,sumWeights);
    double gradeError=Math.max(.008,3*noise/Math.sqrt(effective*minor));
    return new Sample(h,gx,gz,noise,gradeError,used);
  }

  // A straight kerb can produce a statistically significant plane even
  // though the ground on both sides is level. Compare it with the median
  // change over ONE cell. A single seam cannot dominate these differences.
  private boolean agreesLocally(boolean alongX,double grade,double pitch){
    double predicted=grade*pitch;
    if(Math.abs(predicted)<.002)return true;
    int m=0,step=TerrainMath.gridIndex((float)pitch);
    for(int i=0;i<n;i++)if(weights[i]>0){
      Point a=nearby[i];
      int ix=TerrainMath.gridIndex(a.x),iz=TerrainMath.gridIndex(a.z);
      Point b=points.get((ix+(alongX?step:0))*1021+iz+(alongX?0:step));
      if(b==null||Math.abs(residual(b))>.035)continue;
      double u=b.x-x,v=b.z-z;
      if(u*u+v*v<=3.25*3.25*pitch*pitch)scratch[m++]=b.y-a.y;
    }
    if(m<7)return true;
    double typical=median(m);
    for(int i=0;i<m;i++)scratch[i]=Math.abs(scratch[i]-typical);
    double spread=1.4826*median(m);
    return Math.abs(predicted-typical)<=Math.max(.002,Math.max(.60*Math.abs(predicted),1.5*spread));
  }

  private static double base(Point p){
    double t=p.mad/.012;
    return 1/(1+t*t);
  }
  private double median(int size){
    Arrays.sort(scratch,0,size);
    return .5*(scratch[(size-1)/2]+scratch[size/2]);
  }
  private double residual(Point p){return p.y-h-gx*(p.x-x)-gz*(p.z-z);}

  // Weighted normal equations about the local centroid. The smallest
  // eigenvalue rejects a narrow strip regardless of the camera azimuth.
  private boolean plane(double pitch){
    double sx=0,sz=0,sy=0,xx=0,zz=0,xz=0,xy=0,zy=0,sw=0;
    used=0;
    for(int i=0;i<n;i++){
      double w=weights[i];if(w<=0)continue;
      Point p=nearby[i];double a=p.x-x,b=p.z-z;
      sw+=w;sx+=a*w;sz+=b*w;sy+=p.y*w;
      xx+=w*a*a;zz+=w*b*b;xz+=w*a*b;xy+=w*a*p.y;zy+=w*b*p.y;
      used++;
    }
    if(used<MIN_CELLS||sw<1e-8)return false;
    sx/=sw;sz/=sw;sy/=sw;
    xx=xx/sw-sx*sx;zz=zz/sw-sz*sz;xz=xz/sw-sx*sz;xy=xy/sw-sx*sy;zy=zy/sw-sz*sy;
    minor=.5*(xx+zz-Math.hypot(xx-zz,2*xz));sumWeights=sw;
    if(minor<.38*pitch*pitch||minor<.075*(xx+zz))return false;
    double det=xx*zz-xz*xz;
    gx=(xy*zz-zy*xz)/det;gz=(zy*xx-xy*xz)/det;h=sy-gx*sx-gz*sz;
    return true;
  }

  // No extrapolation across view borders, unobserved holes, or cells that
  // contradict the fit. Directions must surround the query in two dimensions.
  private boolean surrounded(double pitch){
    boolean close=false;int m=0;
    for(int i=0;i<n;i++){
      Point p=nearby[i];double a=p.x-x,b=p.z-z;
      double d2=a*a+b*b;
      if(d2<=.52*pitch*pitch){
        if(weights[i]<=0)return false;
        close=true;
      }
      if(weights[i]>0&&d2>1e-10)scratch[m++]=Math.atan2(a,b);
    }
    if(!close||m<3)return false;
    Arrays.sort(scratch,0,m);
    double gap=scratch[0]+2*Math.PI-scratch[m-1];
    for(int i=1;i<m;i++)gap=Math.max(gap,scratch[i]-scratch[i-1]);
    return gap<=Math.PI+1e-6;
  }
}
