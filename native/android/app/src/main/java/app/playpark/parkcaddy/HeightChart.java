package app.playpark.parkcaddy;

import android.content.Context;
import android.graphics.*;
import android.view.View;
import java.util.Locale;

/** The chart has no synthetic elevation fallback. Unknown samples always break the line. */
final class HeightChart extends View {
  ShotPlan plan;
  private Shader palette;
  private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final float d;
  private boolean open;
  boolean large;
  private static final int LIME=0xffdcff3e,WHITE=0xfff7fff7,FOG=0xffbcd3cb;
  public HeightChart(Context c){
    super(c);d=getResources().getDisplayMetrics().density;
    paint.setTypeface(Typeface.DEFAULT_BOLD);
    setOnClickListener(v->{open=!open;requestLayout();refresh();});
    setVisibility(GONE);
  }
  @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
    super.onSizeChanged(w,h,oldW,oldH);
    palette=new LinearGradient(106*d,0,Math.max(107*d,w-52*d),0,new int[]{0xff0054ff,0xff06dbff,0xfff7fff5,0xffffbc42,0xffff4000},null,Shader.TileMode.CLAMP);
  }
  void refresh(){
    setVisibility(plan.profile==null||plan.map==null||!plan.map.hasTerrain()&&!plan.manual?GONE:VISIBLE);
    if(getVisibility()==GONE)return;
    setContentDescription("전방 높이 "+(open?"접기":"펼치기"));
    invalidate();
  }
  @Override protected void onMeasure(int w,int h){
    float room=getResources().getDisplayMetrics().heightPixels/d;
    setMeasuredDimension(MeasureSpec.getSize(w),Math.round(d*(open?(room<660?152:178):84)));
  }
  private void text(Canvas c,String s,float x,float y,int size,int color,Paint.Align alignment){
    paint.setColor(color);paint.setTextSize(size*d);paint.setTextAlign(alignment);c.drawText(s,x,y*d,paint);
  }
  private void line(Canvas c,float x,float y,float u,float v,float width,int color){
    paint.setStrokeWidth(width*d);paint.setColor(color);c.drawLine(x,y*d,u,v*d,paint);
  }
  private String value(PlanningProfile p,int i){
    if(p.states[i]==0)return "—";
    float h=p.heights[i];
    return (p.states[i]==2?"이전 ":"")+(i==0?"0":p.span>10?String.format(Locale.KOREA,"%+.1f",h):
        (Math.round(100*h)>0?"+":"")+Math.round(100*h));
  }
  @Override protected void onDraw(Canvas c){
    super.onDraw(c); PlanningProfile p=plan.profile;if(p==null)return;
    float w=getWidth(),base=getHeight()/d;
    Paint.Align left=Paint.Align.LEFT,right=Paint.Align.RIGHT,mid=Paint.Align.CENTER;
    if(plan.span>10){
      text(c,"티오프",3*d,24,14,WHITE,left);
      text(c,"지면 구름 · 비행 제외",61*d,24,11,FOG,left);
      text(c,plan.span+" m",w-5*d,24,14,LIME,right);
    }else{
      text(c,"좌우 굴곡",3*d,16,13,WHITE,left);
      text(c,(plan.span==5?3:6)+" m 중앙 대비",3*d,31,10,FOG,left);
      text(c,"−50",100*d,23,12,WHITE,right);
      float a=106*d,b=w-52*d;
      if(b>a){
        paint.setShader(palette);
        c.drawRoundRect(a,13*d,b,24*d,6*d,6*d,paint);paint.setShader(null);
        line(c,(a+b)/2,10,(a+b)/2,27,2,WHITE);
      }
      text(c,"+50 cm",w-3*d,23,12,WHITE,right);
    }
    line(c,0,38,w,38,1,0x44d4f2df);
    text(c,"전방 높이",3*d,66,14,WHITE,left);
    int last=p.states.length-1;
    String unit=p.span>10?"m":"cm";
    String caption=open?"출발점 기준 · "+unit:p.states[last]==0?p.span+" m 미측정":p.span+" m  "+value(p,last)+" "+unit;
    text(c,caption,70*d,66,12,open?FOG:LIME,left);
    text(c,open?"접기  ⌄":"펼치기  ⌃",w-4*d,66,12,WHITE,right);
    if(!open)return;
    float lo=0,hi=0;
    for(float h:p.heights)if(Float.isFinite(h)){lo=Math.min(lo,h);hi=Math.max(hi,h);}
    float gap=Math.max(hi-lo,p.span>10?.5f:.05f);
    float lastX=0,lastY=0;
    for(int i=0;i<=last;i++){
      float x=21*d+(w-42*d)*i/last,y=92+(hi-p.heights[i])*(base-122)/gap;
      int color=p.states[i]==2?0xff93d8fa:p.states[i]==1?WHITE:FOG;
      if(p.states[i]!=0){
        line(c,x,y,x,base-24,.8f,0x609ec1ac);
        if(i>0&&p.states[i-1]==p.states[i])line(c,lastX,lastY,x,y,2,p.states[i]==2?color:LIME);
        paint.setColor(color);c.drawCircle(x,y*d,3*d,paint);
        lastX=x;lastY=y;
      }
      text(c,value(p,i),x,p.states[i]==0?base-41:y-8,large?14:11,color,mid);
      text(c,i==0?"출발":(p.distances[i]==(int)p.distances[i]?Integer.toString((int)p.distances[i]):Float.toString(p.distances[i]))+" m",
          x,base-7,large?13:11,color,mid);
    }
  }
}
