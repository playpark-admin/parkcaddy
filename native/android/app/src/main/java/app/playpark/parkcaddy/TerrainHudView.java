package app.playpark.parkcaddy;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import java.util.*;

/** Screen-space rendering only. A Scene owns the projected positions for exactly one camera pose. */
final class TerrainHudView extends View {
  static final class Node {
    final int ix,iz,step;
    final float x,y,height,deadband,cameraMeters;
    final boolean known,uncertain,saved,pending;
    // Computed on the GL thread before publication. No mutable depth buffer is shared.
    boolean guide,hidden,blockedX,blockedZ,blockedFace;
    float previewHeight=Float.NaN;
    float visualHeight(){return preview()?previewHeight:height;}
    boolean preview(){return pending&&!uncertain&&!known&&!saved&&Float.isFinite(previewHeight);}
    Node(int ix,int iz,float x,float y,float h,boolean known,boolean uncertain,boolean saved,
        float deadband,int step,float cameraMeters,boolean pending){
      this.ix=ix;this.iz=iz;this.x=x;this.y=y;this.height=h;this.known=known;
      this.uncertain=uncertain;this.saved=saved;this.deadband=deadband;this.step=step;
      this.cameraMeters=cameraMeters;this.pending=pending;
    }
    boolean measured(){return known&&!uncertain;}
    int state(){return measured()?(saved?2:1):preview()?3:0;}
  }
  static final class RangeLine {
    final int meters,state;
    final float x,y;
    RangeLine(int m,float x,float y,int state){meters=m;this.x=x;this.y=y;this.state=state;}
  }
  static final class Scene {
    final HashMap<Integer,Node> nodes;
    final float roll;
    final List<RangeLine> lines;
    TerrainMap map;
    boolean previewVisible,liveVisible;
    long previewUntil;
    void expirePreview(){
      if(!previewVisible)return;
      for(Node n:nodes.values())n.previewHeight=Float.NaN;
      previewVisible=false;
    }
    // Display-only centerline. Never enter terrain.fit, the graph or shot calculation.
    private final RangeOverlay.Heights previewLine=this::displaySample;
    private RangeOverlay.Sample displaySample(int ix,int iz){
      Node a=nodes.get(OverlayGeometry.key(ix,iz));
      if(a==null||a.uncertain||a.saved||(!a.preview()&&!a.measured()))return null;
      return new RangeOverlay.Sample(a.visualHeight(),1);
    }
    Scene(List<Node> input){this(input,Float.NaN,Collections.emptyList());}
    Scene(List<Node> input,float roll,List<RangeLine> lines){
      this.roll=roll;this.lines=lines;
      nodes=new HashMap<>(input.size()*4/3+1);
      // Each lattice coordinate belongs to at most one observation.
      for(Node n:input){
        if(nodes.putIfAbsent(OverlayGeometry.key(n.ix,n.iz),n)!=null)continue;
        if(Math.abs(n.x)<=1&&Math.abs(n.y)<=1){
          previewVisible|=n.preview();
          liveVisible|=n.measured()&&!n.saved;
        }
      }
    }
    // Avoid joining across an object even if it falls between two grid vertices.
    // Test along each positive edge once. Both adjoining faces share that edge.
    private static boolean blocked(GroundOcclusion f,Node a,Node b,long now){
      if(b==null||b.state()!=a.state())return false;
      float x=TerrainMath.gridMeters(a.ix),z=TerrainMath.gridMeters(a.iz),h=a.visualHeight();
      float dx=TerrainMath.gridMeters(b.ix-a.ix),dz=TerrainMath.gridMeters(b.iz-a.iz);
      float dh=b.visualHeight()-h;
      for(float t=.25f;t<1;t+=.25f)
        if(f.behind(x+t*dx,h+t*dh,z+t*dz,now))return true;
      return false;
    }
    void mask(GroundOcclusion f,long now){
      if(!f.active(now))return;
      for(Node a:nodes.values()){
        if(a.state()==0&&!a.guide)continue;
        a.hidden=f.behind(TerrainMath.gridMeters(a.ix),a.visualHeight(),TerrainMath.gridMeters(a.iz),now);
        if(a.state()==0||a.hidden)continue;
        Node b=neighbor(a,1,0),c=neighbor(a,0,1);
        a.blockedX=blocked(f,a,b,now);
        a.blockedZ=blocked(f,a,c,now);
        if(b!=null&&c!=null&&a.state()==b.state()&&a.state()==c.state())
          a.blockedFace=blocked(f,b,c,now);
        else a.blockedFace=blocked(f,a,neighbor(a,1,1),now);
      }
    }
    Node neighbor(Node n,int dx,int dz){
      Node p=nodes.get(OverlayGeometry.key(n.ix+dx*n.step,n.iz+dz*n.step));
      return p!=null&&n.step==p.step?p:null;
    }
  }

  interface Tap { void at(float x,float y); }
  ReferenceDistance ruler;
  final ShotPlan plan=new ShotPlan();
  private Tap tap;
  private float touchX,touchY;
  private final StickyLabels sticky=new StickyLabels();
  private Scene scene=new Scene(Collections.emptyList());
  int topInset,bottomInset;
  boolean grid=true,heat=true,reference,largeLabels;
  private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path path=new Path();
  private final ArrayList<RectF> exclusions=new ArrayList<>();
  private final float d;
  private final DashPathEffect dash;
  private int arrows;
  int previewPainted;
  boolean previewVisible(){return ruler==null&&(grid||heat)&&scene.previewVisible&&scene.map!=null&&!scene.map.verifying;}
  boolean liveVisible(){return scene.liveVisible;}
  // Reuse three stroke weights for each state. The density follows perspective.
  private final Path[] strokes=new Path[9];
  private static final float[] WIDTHS={1.12f,.89f,.69f};
  private static final int[] COLORS={0xfffff057,0xb171d0ed,0xe8fff294};
  private final DashPathEffect sketchDash,routeDash;

  TerrainHudView(Context c){
    super(c);d=getResources().getDisplayMetrics().density;
    for(int i=0;i<strokes.length;i++)strokes[i]=new Path();
    sketchDash=new DashPathEffect(new float[]{5*d,3*d},0);
    routeDash=new DashPathEffect(new float[]{7*d,8*d},0);
    dash=new DashPathEffect(new float[]{3*d,3*d},0);
    paint.setTypeface(Typeface.DEFAULT_BOLD);paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeJoin(Paint.Join.ROUND);
  }
  void enableTap(Tap handler){
    tap=handler;setClickable(handler!=null);
    setContentDescription(handler==null?null:"방향을 고정하려면 깃대 아래를 누르세요");
  }
  @Override public boolean onTouchEvent(MotionEvent e){
    if(tap==null)return false;
    if(e.getActionMasked()==MotionEvent.ACTION_UP){
      touchX=e.getX();touchY=e.getY();performClick();
    }
    return true;
  }
  @Override public boolean performClick(){
    super.performClick();
    if(tap==null)return false;
    tap.at(touchX,touchY);return true;
  }
  void resetLabels(){sticky.clear();}
  private final Runnable expire=()->{
    if(scene.previewUntil>0&&scene.previewUntil<=android.os.SystemClock.elapsedRealtime()){
      scene.expirePreview();invalidate();
    }
  };
  void setScene(Scene s){
    if(scene.previewVisible)removeCallbacks(expire);
    scene=s;
    if(s.previewVisible&&s.previewUntil>0){
      long left=s.previewUntil-android.os.SystemClock.elapsedRealtime();
      if(left<=0)s.expirePreview();else postDelayed(expire,left);
    }
    plan.update(s.map);invalidate();
  }
  private float x(Node n){return (1+n.x)*getWidth()*.5f;}
  private float y(Node n){return (1-n.y)*getHeight()*.5f;}
  private float sp(float size){
    return android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,size,getResources().getDisplayMetrics());
  }
  private void ink(int color,float stroke){
    paint.setColor(color);paint.setPathEffect(null);
    paint.setStyle(stroke>0?Paint.Style.STROKE:Paint.Style.FILL);
    if(stroke>0)paint.setStrokeWidth(stroke*d);
  }
  @Override protected void onDraw(Canvas canvas){
    super.onDraw(canvas);
    exclusions.clear();arrows=0;previewPainted=0;
    if(scene.map!=null&&scene.map.verifying){drawLevel(canvas);return;}
    canvas.save();
    canvas.clipRect(0,topInset,getWidth(),getHeight()-Math.max(0,bottomInset-15*d));
    if(ruler!=null){
      for(Node a:scene.nodes.values()){
        if(!a.measured()||a.saved)continue;
        ink(0xde184039,0);canvas.drawCircle(x(a),y(a),2.2f*d,paint);
        ink(0xfff4ffcb,0);canvas.drawCircle(x(a),y(a),1.5f*d,paint);
      }
      if(scene.map!=null&&(ruler.collecting()||ruler.confirming())){
        float[] q=RangeOverlay.project(scene.map.matrix,ruler.markerX(),ruler.markerY(),ruler.markerZ());
        if(q!=null){
          float x=getWidth()*(1+q[0])/2,y=getHeight()*(1-q[1])/2;
          ink(0xcc09281c,5);canvas.drawCircle(x,y,15*d,paint);
          ink(0xffdeff45,2.5f);canvas.drawCircle(x,y,15*d,paint);
          ink(0xfff7fff3,0);canvas.drawCircle(x,y,2*d,paint);
        }
      }
      drawLevel(canvas);
      canvas.restore();return;
    }
    if(heat)for(Node a:scene.nodes.values())if(a.state()!=0)surface(canvas,a);
    if(grid){
      for(Path p:strokes)p.rewind();
      for(Node a:scene.nodes.values()){
        if(a.hidden||a.state()==0)continue;
        if(!a.blockedX)edge(a,scene.neighbor(a,1,0));
        if(!a.blockedZ)edge(a,scene.neighbor(a,0,1));
      }
      // Keep observed yellow lines above the lighter provisional and historical marks.
      for(int state=3;state>0;state--)for(int band=2;band>=0;band--)
        strokeMesh(canvas,strokes[(state-1)*3+band],state,band);
    }
    if(grid||heat)for(Node a:scene.nodes.values()){
      if(a.hidden)continue;
      if(a.measured()){
        if(grid)flow(canvas,a);
        mark(canvas,a);
      }else if(a.preview()){
        previewPainted++;
        if(grid){
          float radius=radiusDp(a.cameraMeters);
          ink(0xefFFF99A,.63f);canvas.drawCircle(x(a),y(a),radius*d,paint);
        }else mark(canvas,a);
      }else if(grid&&reference&&a.guide){
        // Never draw the missing height as a zero-height surface.
        ink(0x9fc8d1d0,0);canvas.drawCircle(x(a),y(a),1.05f*d,paint);
      }
    }
    drawLevel(canvas);
    drawRanges(canvas);
    drawRoute(canvas);
    if((grid||heat)&&scene.map!=null&&scene.map.hasTerrain()){
      drawCross(canvas);
      // With a forecast, the chart and range lines take priority over floating labels.
      if(plan.profile==null||plan.profile.route==null)drawLabels(canvas);
    }
    canvas.restore();
  }
  private int tint(float h,float band,int state){
    if(!Float.isFinite(h))return Color.TRANSPARENT;
    boolean old=state==2,early=state==3;
    if(Math.abs(h)<=band)return old?0x096cabbf:early?0x1037dccc:0x1732dfbd;
    float k=(float)Math.sqrt(Math.min(1,Math.abs(h)/.5f));
    return Color.argb(Math.round(old?24+24*k:early?50+38*k:69+48*k),
        h>0?255:0,Math.round(h>0?162-113*k:166-111*k),h>0?8:255);
  }
  private static int bit(Node n,int state,int bit){return n!=null&&n.state()==state?bit:0;}
  private void surface(Canvas canvas,Node a){
    int state=a.state();
    Node b=scene.neighbor(a,1,0),c=scene.neighbor(a,0,1),e=scene.neighbor(a,1,1);
    int t=OverlayGeometry.triangles(1|bit(b,state,2)|bit(c,state,4)|bit(e,state,8));
    if((t&1)!=0)triangle(canvas,a,b,c);
    if((t&2)!=0)triangle(canvas,a,b,e);
    if((t&4)!=0)triangle(canvas,a,c,e);
    // The lower-right corner owns BCD, including the case where A is absent.
    Node top=scene.neighbor(a,0,-1),left=scene.neighbor(a,-1,0);
    if(bit(top,state,1)+bit(left,state,1)==2)triangle(canvas,a,top,left);
  }
  private void triangle(Canvas canvas,Node a,Node b,Node c){
    if(!joined(a,b)||!joined(b,c)||!joined(c,a)
        ||!OverlayGeometry.frontFacing(b.ix-a.ix,b.iz-a.iz,c.ix-a.ix,c.iz-a.iz,
            b.x-a.x,b.y-a.y,c.x-a.x,c.y-a.y))return;
    // A diagonal can be shared by both triangles. Inspect the same cell on both passes.
    Node corner=scene.nodes.get(OverlayGeometry.key(Math.min(a.ix,Math.min(b.ix,c.ix)),
        Math.min(a.iz,Math.min(b.iz,c.iz))));
    if(corner!=null&&corner.blockedFace)return;
    float h=(a.visualHeight()+b.visualHeight()+c.visualHeight())/3;
    float band=Math.max(a.deadband,Math.max(b.deadband,c.deadband));
    h=relative(h,(a.ix+b.ix+c.ix)/3f,(a.iz+b.iz+c.iz)/3f,a.state());
    int color=tint(h,band,a.state());
    if(color==Color.TRANSPARENT)return;
    path.rewind();path.moveTo(x(a),y(a));path.lineTo(x(b),y(b));path.lineTo(x(c),y(c));path.close();
    ink(color,0);canvas.drawPath(path,paint);
  }
  private float relative(float h,float ix,float iz,int state){
    if(plan.span>10)return h;
    if(plan.profile==null)return Float.NaN;
    float along=TerrainMath.GRID_METERS*(ix*plan.dx+iz*plan.dz);
    RangeOverlay.Sample center=along>0?plan.map.height(plan.dx*along,plan.dz*along):null;
    if(state==3&&along>0){
      if(center==null||center.state!=1)center=RangeOverlay.terrain(plan.dx*along,plan.dz*along,
          RangePolicy.step(along),scene.previewLine);
      return center==null?Float.NaN:h-center.height;
    }
    return center!=null&&center.state==state?h-center.height:Float.NaN;
  }
  private static boolean joined(Node a,Node b){
    if(b==null||a.hidden||b.hidden||a.state()==0||a.state()!=b.state())return false;
    if(a.ix==b.ix&&(a.iz<b.iz?a:b).blockedZ)return false;
    if(a.iz==b.iz&&(a.ix<b.ix?a:b).blockedX)return false;
    return OverlayGeometry.continuous(a.ix-b.ix,a.iz-b.iz,a.visualHeight()-b.visualHeight());
  }
  private void edge(Node a,Node b){
    if(!joined(a,b))return;
    float r=(a.cameraMeters+b.cameraMeters)*.5f;
    int band=r<2.5f?0:r<5.5f?1:2;
    Path out=strokes[(a.state()-1)*3+band];
    out.moveTo(x(a),y(a));out.lineTo(x(b),y(b));
  }
  private void strokeMesh(Canvas canvas,Path lines,int state,int band){
    if(lines.isEmpty())return;
    float width=WIDTHS[band]*(state==1?1:.86f);
    DashPathEffect effect=state==1?null:state==2?dash:sketchDash;
    // Subtle, concentric contrast edge for bright ground. Never a displaced shadow.
    ink(state==1?0x810e241d:0x500e241d,width+(band==0?.73f:.53f));
    paint.setPathEffect(effect);canvas.drawPath(lines,paint);
    ink(COLORS[state-1],width);paint.setPathEffect(effect);canvas.drawPath(lines,paint);
  }
  private static float radiusDp(float meters){
    return .72f+1.05f/(1+.18f*meters*meters);
  }
  private void mark(Canvas canvas,Node a){
    float r=radiusDp(a.cameraMeters)*d;
    if(heat&&!grid){
      float delta=relative(a.visualHeight(),a.ix,a.iz,a.state());
      if(!Float.isFinite(delta))return;
      ink(tint(delta,a.deadband,a.state()),0);canvas.drawCircle(x(a),y(a),r*2.2f,paint);
      return;
    }
    ink(0x84082523,0);canvas.drawCircle(x(a),y(a),r+.38f*d,paint);
    ink(a.saved?0xAB92D7E4:0xFFF9FFEA,0);
    canvas.drawCircle(x(a),y(a),r,paint);
  }
  private void flow(Canvas canvas,Node a){
    if(a.saved||Math.floorMod(a.ix,a.step*5)!=0||Math.floorMod(a.iz,a.step*4)!=0)return;
    if(plan.map==null||arrows>=8||x(a)<0||x(a)>getWidth()||y(a)<topInset||y(a)>getHeight()-bottomInset)return;
    arrows++;
    float mx=TerrainMath.gridMeters(a.ix),mz=TerrainMath.gridMeters(a.iz);
    SurfaceFit.Sample s=plan.map.fit.at(mx,mz);
    if(s==null||!s.downhill())return;
    float slope=(float)Math.hypot(s.dx,s.dz);
    float[] low=RangeOverlay.project(plan.map.matrix,mx-.4f*s.dx/slope,a.height-.4f*slope,mz-.4f*s.dz/slope);
    if(low==null)return;
    float dx=(low[0]-a.x)*getWidth()/2,dy=(a.y-low[1])*getHeight()/2,length=(float)Math.hypot(dx,dy);
    if(length<12*d)return;
    float ex=x(a)+dx*.6f,ey=y(a)+dy*.6f,u=dx/length*d,v=dy/length*d;
    ink(0x91001C1A,3);canvas.drawLine(ex-11*u,ey-11*v,ex,ey,paint);
    ink(0xFCFFFFFF,1.65f);canvas.drawLine(ex-11*u,ey-11*v,ex,ey,paint);
    canvas.drawLine(ex-5*u+3*v,ey-5*v-3*u,ex,ey,paint);
    canvas.drawLine(ex-5*u-3*v,ey-5*v+3*u,ex,ey,paint);
  }
  private void drawLevel(Canvas canvas){
    float roll=scene.roll;
    if(!Float.isFinite(roll))return;
    float cx=getWidth()/2f,cy=topInset+13*d;
    ink(0xCA092728,0);canvas.drawRoundRect(cx-45*d,cy-11*d,cx+45*d,cy+11*d,11*d,11*d,paint);
    ink(0x8078A89F,1);canvas.drawLine(cx-36*d,cy,cx,cy,paint);
    double angle=Math.toRadians(roll);
    float dx=(float)Math.cos(angle)*15*d,dy=(float)Math.sin(angle)*15*d;
    ink(Math.abs(roll)<3?0xFFBEFE85:0xFFFFC459,1.6f);
    canvas.drawLine(cx-18*d-dx,cy-dy,cx-18*d+dx,cy+dy,paint);
    ink(Color.WHITE,0);paint.setTextAlign(Paint.Align.CENTER);paint.setTextSize(11*d);
    canvas.drawText(Math.round(roll)+"°",cx+21*d,cy+4*d,paint);
  }
  private void drawRanges(Canvas canvas){
    float top=topInset+28*d,bottom=getHeight()-bottomInset;
    ArrayList<RangeLine> visible=new ArrayList<>(3);
    for(RangeLine l:scene.map==null?scene.lines:plan.lines){
      float y=(1-l.y)*getHeight()/2;
      if(y>=top&&y<=bottom)visible.add(l);
    }
    if(visible.isEmpty())return;
    visible.sort((a,b)->Float.compare(b.y,a.y));
    float[] anchors=new float[visible.size()];
    for(int i=0;i<anchors.length;i++)anchors[i]=(1-visible.get(i).y)*getHeight()/2;
    float h=26*d,right=getWidth()-12*d;
    paint.setTextSize(11*d);paint.setTextAlign(Paint.Align.RIGHT);
    float left=right-paint.measureText("100 m  평면")-18*d;
    if(bottom-top<h*anchors.length)return;
    float[] centers=RangeOverlay.labelCenters(anchors,top+h/2,bottom-h/2,h);
    for(int i=0;i<anchors.length;i++){
      RangeLine l=visible.get(i);
      float y=anchors[i],cy=centers[i],px=(1+l.x)*getWidth()/2f;
      float start=px+Math.min(12*d,Math.max(0,left-px)),end=Math.max(px,left-16*d);
      int color=l.state==1?0xFFBDFF86:l.state==2?0xFFABDDEB:Color.WHITE;
      path.rewind();path.moveTo(start,y);path.lineTo(end,y);path.lineTo(left,cy);
      ink(0x80052326,2.7f);canvas.drawPath(path,paint);
      ink(color,1.15f);if(l.state==0)paint.setPathEffect(dash);
      canvas.drawPath(path,paint);
      ink(color,0);canvas.drawCircle(start,y,2.5f*d,paint);
      RectF box=new RectF(left,cy-11*d,right,cy+11*d);exclusions.add(box);
      exclusions.add(new RectF(start,y-3*d,left,y+3*d));
      ink(0xE00B2524,0);canvas.drawRoundRect(box,7*d,7*d,paint);
      ink(color,0);
      canvas.drawText(l.meters+" m  "+(l.state==1?"관측":l.state==2?"이전":"평면"),right-9*d,cy+4*d,paint);
    }
  }
  private boolean overlaps(float x,float y,float w,float h){
    for(RectF box:exclusions)if(box.intersects(x-w/2,y-h,x+w/2,y+4*d))return true;
    return false;
  }
  private void drawLabels(Canvas canvas){
    float size=sp(largeLabels?15:11);
    paint.setTextSize(size);paint.setTextAlign(Paint.Align.CENTER);
    float w=paint.measureText("이전 30.0 m  −200 cm")+14*d,h=size*1.55f+5*d;
    ArrayList<Node> visible=new ArrayList<>();
    for(Node n:scene.nodes.values()){
      if(!n.measured()||n.hidden)continue;
      if(plan.profile!=null&&plan.span<=10&&TerrainMath.distance(n.ix,n.iz)>plan.span+.05f)continue;
      float x=x(n),y=y(n);
      if(x>w/2+5*d&&x<getWidth()-w/2-5*d&&y>topInset+30*d+h&&y<getHeight()-bottomInset-6*d&&!overlaps(x,y,w,h))visible.add(n);
    }
    int count=visible.size();
    if(count==0)return;
    float[] distances=new float[count],xs=new float[count],ys=new float[count];
    boolean[] known=new boolean[count];String[] keys=new String[count];
    for(int i=0;i<count;i++){
      Node n=visible.get(i);distances[i]=TerrainMath.distance(n.ix,n.iz);
      xs[i]=x(n)/getWidth();ys[i]=y(n)/getHeight();known[i]=!n.saved;keys[i]=n.ix+":"+n.iz;
    }
    float dx=(w+6*d)/getWidth(),dy=(h+10*d)/getHeight();
    int[] picks=GridDisplayPolicy.select(distances,xs,ys,known,dx,dy);
    for(int i:sticky.select(keys,xs,ys,picks,dx,dy)){
      Node n=visible.get(i);
      float x=x(n),y=y(n)-4*d;
      int cm=Math.round(n.height*100);
      String label=(n.saved?"이전 ":"")+String.format(Locale.KOREA,"%.1f m",distances[i])+"   "+(cm>0?"+":"")+cm+" cm";
      float half=paint.measureText(label)/2+7*d;
      if(overlaps(x,y+4*d,2*half+10*d,h+12*d))continue;
      ink(n.saved?0xCD17333B:0xE4092525,0);
      canvas.drawRoundRect(x-half,y-h,x+half,y,7*d,7*d,paint);
      ink(n.saved?0xFFBBDEE6:0xFFFAFFF6,0);
      canvas.drawText(label,x,y-h/2-(paint.ascent()+paint.descent())*.5f,paint);
    }
  }
  private void drawRoute(Canvas canvas){
    PlanningProfile p=plan.profile;
    if(!plan.enabled||!plan.aimed||p==null)return;
    RollForecast.Result route=p.route;
    if(route==null)return;
    int last=route.forward.length-1;
    path.rewind();
    boolean pen=false;
    float[] end=null;
    for(int i=0;i<=last;i=Math.min(last,i+3)){
      float f=route.forward[i],l=route.lateral[i];
      float x=plan.dx*f-plan.dz*l,z=plan.dz*f+plan.dx*l;
      float h=p.routeHeight(f)+(p.manual?plan.lateralGrade:p.cross[Math.min(p.cross.length-1,(int)(f*p.cross.length/p.span))])*l;
      float[] q=RangeOverlay.project(plan.map.matrix,x,h,z);
      if(q==null)pen=false;
      else{
        float u=(1+q[0])*getWidth()/2,v=(1-q[1])*getHeight()/2;
        if(pen)path.lineTo(u,v);else path.moveTo(u,v);
        pen=true;
        if(i==last)end=new float[]{u,v};
      }
      if(i==last)break;
    }
    DashPathEffect dots=routeDash;
    ink(0xff092421,5);paint.setPathEffect(dots);canvas.drawPath(path,paint);
    ink(0xfffff731,2.6f);paint.setPathEffect(dots);canvas.drawPath(path,paint);
    if(end!=null){
      float x=end[0],y=end[1];
      ink(0xff082424,5);canvas.drawCircle(x,y,8*d,paint);
      ink(0xfffff731,2);canvas.drawCircle(x,y,8*d,paint);
      exclusions.add(new RectF(x-12*d,y-12*d,x+12*d,y+12*d));
    }
  }
  private void drawCross(Canvas c){
    if(plan.profile==null||plan.span>10)return;
    float dist=plan.span==5?3:6;
    float x=dist*plan.dx,z=dist*plan.dz;
    SurfaceFit.Sample center=plan.map.fit.at(x,z);
    if(center==null)return;
    paint.setTextSize(sp(largeLabels?15:12));paint.setTextAlign(Paint.Align.CENTER);
    for(int side:new int[]{-1,1}){
      float width=dist*.21f*side;
      float a=x-width*plan.dz,b=z+width*plan.dx;
      SurfaceFit.Sample sample=plan.map.fit.at(a,b);
      if(sample==null)continue;
      float[] q=RangeOverlay.project(plan.map.matrix,a,sample.height,b);
      if(q==null)continue;
      float px=(1+q[0])*getWidth()/2,py=(1-q[1])*getHeight()/2;
      int cm=Math.round((sample.height-center.height)*100);
      String label=(cm>0?"+":"")+cm+" cm";
      float box=paint.measureText(label)+16*d,ht=paint.getTextSize()+10*d,base=py-19*d;
      if(px<box/2||px>getWidth()-box/2||py<topInset+52*d+ht||py>getHeight()-bottomInset)continue;
      if(overlaps(px,base,box,ht))base=py-44*d;
      if(overlaps(px,base,box,ht)||base-ht<topInset+24*d)continue;
      ink(0xfff8fff7,1);c.drawLine(px,py,px,base,paint);
      ink(0xfff8fff7,0);c.drawCircle(px,py,2.5f*d,paint);
      RectF r=new RectF(px-box/2,base-ht,px+box/2,base);
      exclusions.add(r);
      int bg=Math.abs(cm)<=100*(center.error+sample.error)?0xec143933:cm>0?0xf3d63709:0xf4094ec7;
      ink(bg,0);c.drawRoundRect(r,10*d,10*d,paint);
      ink(Color.WHITE,0);c.drawText(label,px,r.centerY()-(paint.ascent()+paint.descent())/2,paint);
    }
  }
}
