package app.playpark.parkcaddy;

import java.util.Arrays;
import java.util.Locale;

/**
 * Calibrates one multiplicative distance factor on a level test lane.
 * A ray is a user sighting, not an automatically tracked landmark. Repeated
 * local depth readings test ground stability. A second independent sighting
 * from a translated camera checks placement before the marker is accepted.
 * All ray geometry is in the current map. Only raw, origin-centred distances
 * (active scale removed) enter the fit. The 5 m mark is never used to fit it.
 */
final class ReferenceDistance {
  private static final int[] MARKS={1,3,5};
  static final int REQUIRED=StableHeight.MIN_SAMPLES;
  private static final long SPACING=(StableHeight.MIN_DURATION_MS+REQUIRED-2)/(REQUIRED-1);
  private static final float MIN=.92f, MAX=1.08f;
  private static final String PREPARE="흰 점이 보이면 1 m 표식의 바닥을 누르세요";
  private final float[] raw=new float[3], readings=new float[REQUIRED];
  private int index,n,segment;
  private float active,result,bearingX,bearingZ;
  private long lastDepth,lastSeen,firstSeen;
  private Ray ray;
  private boolean done;
  private String message;

  ReferenceDistance(){reset();}
  int target(){return done?0:MARKS[index];}
  int count(){return n;}
  boolean collecting(){return ray!=null&&n<REQUIRED;}
  boolean confirming(){return ray!=null&&n==REQUIRED;}
  boolean complete(){return done;}
  boolean passed(){return done&&Float.isFinite(result);}
  String hint(){return message;}
  float factor(){return result;}
  float markerX(){return ray==null?Float.NaN:ray.x;}
  float markerY(){return ray==null?Float.NaN:ray.y;}
  float markerZ(){return ray==null?Float.NaN:ray.z;}
  float measured(int metres){
    for(int i=0;i<MARKS.length;i++)if(metres==MARKS[i])return raw[i];
    return Float.NaN;
  }

  void reset(){
    index=n=0;ray=null;done=false;active=result=Float.NaN;lastDepth=lastSeen=firstSeen=0;
    Arrays.fill(raw,Float.NaN);message=PREPARE;
  }

  void retry(){
    if(done)reset();
    else redo("현재 표식 관측 취소");
  }

  private boolean waitFor(String text){message=text;return false;}
  private boolean redo(String reason){
    ray=null;n=0;
    return waitFor(reason+" · "+target()+" m를 다시 누르세요");
  }
  private boolean ready(TerrainMap map){
    if(map==null)return waitFor("지면을 비춰 추적을 복구하세요");
    if(Float.isFinite(active)&&(map.segment!=segment||map.scale!=active)){
      reset();return waitFor("기준 변경 · 1 m부터 다시 시작하세요");
    }
    if(map.verifying||map.depthTimestamp<=0)
      return waitFor("시작 지면과 표식을 천천히 비춰 주세요");
    if(!(map.scale>=MIN&&map.scale<=MAX))return waitFor("기존 거리 보정값을 확인하세요");
    return true;
  }

  private static final class Ray {
    final float cx,cy,cz,sx,sz;
    float x,y,z;
    long seen;
    Ray(TerrainMap m,float rx,float ry,float rz){
      cx=m.cx;cy=m.cy;cz=m.cz;sx=rx/-ry;sz=rz/-ry;
      x=cx+cy*sx;z=cz+cy*sz;
    }
    float distance(){return (float)Math.hypot(x,z);}
  }

  // Intersect the original sighting with a locally fitted, gravity-aligned
  // patch. Never count a frame just because distant cells have been updated.
  private boolean locate(TerrainMap map,Ray r){
    float x=r.x,z=r.z;
    float y=0;
    SurfaceFit.Sample s=null;
    for(int k=0;k<2;k++){
      if(!(Math.abs(Math.hypot(x,z)/map.scale/target()-1)<=.18))
        return waitFor("출발점에서 잰 "+target()+" m 표식의 바닥을 누르세요");
      s=map.fit.at(x,z);
      if(s==null)return waitFor(target()+" m 주변 지면을 좌우로 더 스캔하세요");
      if(Math.abs(s.height)>.03f||Math.hypot(s.dx,s.dz)>.035||s.error>.02f)
        return waitFor("평평하고 단단한 바닥에서 표식을 다시 확인하세요");
      double t=(r.cy-s.height-s.dx*(r.cx-x)-s.dz*(r.cz-z))/(1+s.dx*r.sx+s.dz*r.sz);
      if(!(t>0&&Math.abs(t-r.cy)<=.032))return waitFor("표식의 바닥을 더 아래로 비춰 주세요");
      float px=(float)(r.cx+t*r.sx),pz=(float)(r.cz+t*r.sz);
      double change=Math.hypot(px-x,pz-z);
      x=px;y=(float)(r.cy-t);z=pz;
      if(change<.005)break;
      if(k==1)return waitFor("지면 흔들림 · 같은 표식을 천천히 비춰 주세요");
    }
    int ix=TerrainMath.gridIndex(x),iz=TerrainMath.gridIndex(z);
    long seen=0;
    for(int i=ix-1;i<=ix+1;i++)for(int j=iz-1;j<=iz+1;j++){
      float a=TerrainMath.gridMeters(i),b=TerrainMath.gridMeters(j);
      if(Math.hypot(a-x,b-z)>.30||map.seen(i,j)<=seen)continue;
      // An isolated bad cell excluded by the robust plane cannot by itself
      // count as new evidence merely because it has the newest timestamp.
      RangeOverlay.Sample point=map.height(a,b);
      if(point!=null&&point.state==1&&Math.abs(point.height-y-s.dx*(a-x)-s.dz*(b-z))<.014f)
        seen=map.seen(i,j);
    }
    if(seen<=0)return waitFor("표식 주변에 새 깊이 관측이 필요합니다");
    r.x=x;r.y=y;r.z=z;r.seen=seen;return true;
  }

  boolean tap(TerrainMap map,float rx,float ry,float rz){
    if(done||!ready(map)||collecting())return false;
    if(!(map.cy>.4f&&map.cy<2.5f&&ry<-.07*Math.hypot(rx,rz))||!Float.isFinite(ry))
      return waitFor("카메라를 낮춰 표식의 바닥을 누르세요");
    Ray hit=new Ray(map,rx,ry,rz);
    if(!locate(map,hit))return false;
    if(map.depthTimestamp<=lastDepth||hit.seen<=lastSeen)
      return waitFor("표식에 새 깊이가 잡히면 다시 누르세요");
    if(index>0&&(hit.x*bearingX+hit.z*bearingZ)<.9986*hit.distance())
      return waitFor("1 m 표식과 일직선인 "+target()+" m 지점을 누르세요");
    if(confirming()){
      if(hit.seen-lastSeen>StableHeight.WINDOW_MS)return redo("관측 시간 초과");
      if(Math.hypot(hit.cx-ray.cx,hit.cz-ray.cz)/Math.max(1f,active)<StableHeight.MIN_BASELINE_M)
        return waitFor("휴대폰을 옆으로 10 cm 옮기고 같은 표식을 누르세요");
      float central=readings[n/2];
      if(Math.hypot(hit.x-ray.x,hit.z-ray.z)>.03*target()*active
          ||Math.abs(hit.distance()/active-central)>.03*target())
        return redo("두 위치가 3% 넘게 다릅니다");
      raw[index]=(central+hit.distance()/active)*.5f;
      if(index==0){
        float len=(float)Math.hypot(hit.x+ray.x,hit.z+ray.z);
        bearingX=(hit.x+ray.x)/len;bearingZ=(hit.z+ray.z)/len;
      }
      lastSeen=hit.seen;lastDepth=map.depthTimestamp;
      ray=null;n=0;index++;
      if(index==MARKS.length)finish();
      else message=target()+" m 표식을 비추고 바닥을 누르세요";
      return true;
    }
    segment=map.segment;active=map.scale;
    ray=hit;lastSeen=hit.seen;lastDepth=map.depthTimestamp;n=0;
    message=target()+" m 표식을 보며 휴대폰을 옆으로 10 cm 옮기세요";
    return true;
  }

  boolean observe(TerrainMap map){
    if(done||!Float.isFinite(active)||!ready(map)||!collecting()||map.depthTimestamp<=lastDepth)return false;
    lastDepth=map.depthTimestamp;
    if(!locate(map,ray))return false;
    if(ray.seen<=lastSeen)return waitFor(target()+" m 표식을 보며 휴대폰을 좌우로 옮기세요");
    if(n>0&&ray.seen-lastSeen<SPACING)return false;
    if(n>0&&ray.seen-firstSeen>StableHeight.WINDOW_MS)n=0;
    if(n==0)firstSeen=ray.seen;
    lastSeen=ray.seen;readings[n++]=ray.distance()/active;
    if(n==REQUIRED){
      Arrays.sort(readings);
      if(readings[n-1]-readings[0]>.024f*target()
          ||readings[n-2]-readings[1]>.014f*target())
        return redo("거리 흔들림이 큽니다");
      message="옆으로 10 cm 옮긴 자리에서 "+target()+" m 표식을 다시 누르세요";
    }else message=target()+" m 지면 확인 "+n+"/"+REQUIRED+" · 표식을 계속 비춰 주세요";
    return true;
  }

  private void finish(){
    done=true;
    float a=1/raw[0],b=3/raw[1];
    if(Math.abs(a-b)>.025f){
      message="1 m와 3 m의 배율이 다릅니다 · 줄자로 다시 확인하세요";return;
    }
    // A fixed marking error matters more at 1 m. Bound its influence with
    // the consistency test, then give the longer training mark more weight.
    float candidate=.25f*a+.75f*b;
    if(candidate<MIN-1e-6f||candidate>MAX+1e-6f){
      message="보정 한도 ±8% 초과 · 평지에서 기준을 다시 잡으세요";return;
    }
    candidate=Math.min(MAX,Math.max(MIN,candidate)); // float roundoff only
    float before=Math.abs(active*raw[2]/5-1),after=Math.abs(candidate*raw[2]/5-1);
    if(Math.abs(candidate-active)<.012f){
      if(Math.abs(raw[0]*active-1)<=.025f&&Math.abs(raw[1]*active/3-1)<=.02f&&before<=.02f){
        result=active;message="차이가 작아 기존 배율을 유지합니다";
      }else message="표식별 오차가 다릅니다 · 줄자로 다시 확인하세요";
      return;
    }
    if(after>.02f||before-after<.005f){
      message="5 m 검증 불충분 · 세 표식 위치를 확인하고 다시 측정하세요";return;
    }
    result=candidate;
    message=String.format(Locale.KOREA,"5 m 확인 통과 · 거리를 %.1f%% %s",Math.abs(result/active-1)*100,result<active?"줄입니다":"늘립니다");
  }
}
