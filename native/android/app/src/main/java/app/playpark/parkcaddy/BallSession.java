package app.playpark.parkcaddy;

import android.media.Image;
import com.google.ar.core.Camera;
import com.google.ar.core.Coordinates2d;
import com.google.ar.core.Frame;
import com.google.ar.core.Pose;
import com.google.ar.core.TrackingState;
import com.google.ar.core.exceptions.NotYetAvailableException;

/** GL-thread only. No images leave this method; points are measured screen positions. */
final class BallSession {
  private static final String IDLE="폰을 고정한 뒤 밝은 공을 누르세요";
  private static final String RETAP="폰을 다시 고정하고 공을 누르세요";
  private final BallTracker tracker=new BallTracker();
  private final BallTrail trail=new BallTrail();
  private final float[] pose=new float[7],tap=new float[2],seed=new float[2];
  private final float[] imagePoints=new float[4],viewPoints=new float[4];
  private boolean pending;
  private long lastFrame,lastImage,waitStart;
  private String message=IDLE;

  void reset(){
    tracker.reset();trail.reset();pending=false;lastFrame=lastImage=waitStart=0;message=IDLE;
  }
  void tap(float viewX,float viewY){
    reset();
    if(!Float.isFinite(viewX)||!Float.isFinite(viewY))return;
    tap[0]=viewX;tap[1]=viewY;pending=true;message="공 확인 중 · 폰 고정";
  }
  String hint(){return message;}
  float[] snapshot(){return trail.snapshot();}

  private void discard(){reset();message=RETAP;}
  private void stop(){
    tracker.reset();pending=false;
    message=trail.size()>1?"관측 종료 · 새 공을 누르세요":"밝은 공의 중심을 다시 누르세요";
    if(trail.size()<2)trail.reset();
  }
  void update(Frame f,int width,int height,int rotation){
    if(!pending&&!tracker.active()&&trail.size()==0)return;
    try{
      Camera camera=f.getCamera();
      if(camera.getTrackingState()!=TrackingState.TRACKING){discard();return;}
      Pose p=camera.getPose();p.getTranslation(pose,0);p.getRotationQuaternion(pose,3);
      if((lastFrame!=0&&f.hasDisplayGeometryChanged())||!trail.align(width,height,rotation,pose)){
        discard();return;
      }
      // Completed traces still require pose checks, but do not require more CPU images.
      if(!pending&&!tracker.active())return;
      long now=f.getTimestamp();
      if(now<=0||now<lastFrame){discard();return;}
      if(now==lastFrame)return;
      lastFrame=now;
      if(waitStart==0)waitStart=now;
      if(now-waitStart>(pending?450_000_000L:180_000_000L)){stop();return;}
      if(pending){
        if(tap[0]<0||tap[1]<0||tap[0]>=width||tap[1]>=height){discard();return;}
        f.transformCoordinates2d(Coordinates2d.VIEW,tap,Coordinates2d.IMAGE_PIXELS,seed);
      }
      try(Image image=f.acquireCameraImage()){
        long stamp=image.getTimestamp();
        if(stamp<=lastImage)return;
        lastImage=stamp;
        Image.Plane plane=image.getPlanes()[0];
        BallTracker.Hit hit=pending
            ?tracker.start(plane.getBuffer(),image.getWidth(),image.getHeight(),plane.getRowStride(),
                plane.getPixelStride(),seed[0],seed[1],stamp)
            :tracker.update(plane.getBuffer(),image.getWidth(),image.getHeight(),plane.getRowStride(),
                plane.getPixelStride(),stamp);
        if(hit==null){stop();return;}
        pending=false;waitStart=now;
        imagePoints[0]=hit.x;imagePoints[1]=hit.y;
        imagePoints[2]=hit.x+hit.radius;imagePoints[3]=hit.y;
        f.transformCoordinates2d(Coordinates2d.IMAGE_PIXELS,imagePoints,Coordinates2d.VIEW,viewPoints);
        float radius=(float)Math.hypot(viewPoints[2]-viewPoints[0],viewPoints[3]-viewPoints[1]);
        if(!trail.observe(viewPoints[0],viewPoints[1],radius,stamp)){stop();return;}
        message=trail.size()==1?"공 확인 · 폰을 고정하세요":"공 이동 관측 중 · 폰 고정";
      }
    }catch(NotYetAvailableException e){
      // A short CPU image gap contributes no point. Timeout is measured on the AR frame clock.
      message="카메라 영상 대기 · 폰 고정";
    }catch(RuntimeException e){
      // Losing an optional trace must never cancel terrain rendering.
      discard();
    }
  }
}
