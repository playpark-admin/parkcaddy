package app.playpark.parkcaddy;

import android.opengl.Matrix;
import java.util.*;

/** UI-thread target in gravity-aligned map coordinates. Never a screen-space trail. */
final class ShotPlan {
  TerrainMap map;
  PlanningProfile profile;
  boolean manual,enabled=true,aimed;
  int span=5,grams=90,turf=1;
  float dx,dz,rise,lateralGrade;
  private int segment=Integer.MIN_VALUE;
  private boolean directional;
  private final float[] inverse=new float[16],ray=new float[4],clip=new float[4];
  final ArrayList<TerrainHudView.RangeLine> lines=new ArrayList<>(3);

  void clear(){aimed=false;manual=false;rise=lateralGrade=0;profile=null;lines.clear();}
  void change(int distance){
    if(distance!=span){span=distance;clear();}
    update(map);
  }
  private boolean direction(float u,float v){
    if(map==null||map.verifying||!Matrix.invertM(inverse,0,map.matrix,0))return false;
    clip[0]=2*u-1;clip[1]=1-2*v;clip[2]=0;clip[3]=1;
    Matrix.multiplyMV(ray,0,inverse,0,clip,0);
    if(!(ray[3]>0))return false;
    float x=ray[0]/ray[3]-map.cx,z=ray[2]/ray[3]-map.cz;
    float[] at=OverlayGeometry.marker(map.cx,map.cz,x,z,span);
    if(at==null)return false;
    dx=at[0]/span;dz=at[1]/span;
    return Float.isFinite(dx)&&Float.isFinite(dz);
  }
  boolean aim(float u,float v){
    if(!direction(u,v))return false;
    aimed=true;update(map);return true;
  }
  void update(TerrainMap next){
    map=next;profile=null;lines.clear();directional=false;
    if(next==null||next.verifying)return;
    if(segment!=Integer.MIN_VALUE&&segment!=next.segment)clear();
    segment=next.segment;
    directional=aimed||direction(.5f,.5f);
    if(!directional)return;
    profile=new PlanningProfile(next,dx,dz,span,grams,turf,manual,rise,lateralGrade,enabled&&aimed);
    for(int r:PlanningProfile.ranges(span)){
      float x=dx*r,z=dz*r;
      RangeOverlay.Sample h=next.height(x,z);
      float[] p=RangeOverlay.project(next.matrix,x,h==null?0:h.height,z);
      if(p!=null&&Math.abs(p[0])<1&&Math.abs(p[1])<1)
        lines.add(new TerrainHudView.RangeLine(r,p[0],p[1],h==null?0:h.state));
    }
  }
  String hint(){
    if(!directional)return "전방 지면을 비춰 주세요";
    if(!enabled)return aimed?"홀 방향 고정 · 예상선 꺼짐":"중앙 방향 · 예상선 꺼짐";
    if(!aimed)return span+" m 방향 설정 · 깃대 밑을 탭하세요";
    if(profile.route!=null)return (manual?"입력 경사":"관측 경사")+" · 구름 예상 "+String.format(Locale.KOREA,"%.1f m/s",profile.route.speed);
    if(!manual&&!profile.complete)return span>10?"원거리 미측정 · 예상에서 경사 입력":"경사 "+profile.available+"/5구간 · 더 스캔하거나 경사 입력";
    return "경사가 커서 예상선을 계산할 수 없어요";
  }
}
