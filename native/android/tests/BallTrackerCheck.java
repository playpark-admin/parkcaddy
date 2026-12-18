package app.playpark.parkcaddy;

import java.nio.ByteBuffer;

/** Synthetic image checks only. No camera frames or real-world accuracy assumptions. */
public final class BallTrackerCheck {
  private static final int W=260,H=210,STRIDE=2,ROW=W*STRIDE+31,OFFSET=17;
  private static final long T=1_000_000_000L,DT=33_000_000L;
  private static int checks;
  private static final BallTracker tracker=new BallTracker();
  private static ByteBuffer image(int background){
    ByteBuffer y=ByteBuffer.allocateDirect(OFFSET+(H-1)*ROW+(W-1)*STRIDE+1);
    y.position(OFFSET);
    for(int j=0;j<H;j++)for(int i=0;i<W;i++)
      y.put(OFFSET+j*ROW+i*STRIDE,(byte)(background+(j*5+i*3)%9));
    return y;
  }
  private static ByteBuffer disk(ByteBuffer y,int x,int cy,int r,int luma){
    for(int i=-r;i<=r;i++)for(int j=-r;j<=r;j++)
      if(i*i+j*j<=r*r&&x+i>=0&&x+i<W&&cy+j>=0&&cy+j<H)
        y.put(OFFSET+(cy+j)*ROW+(x+i)*STRIDE,(byte)luma);
    return y;
  }
  private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);checks++;}
  private static BallTracker.Hit start(ByteBuffer y){
    return tracker.start(y,W,H,ROW,STRIDE,120,88,T);
  }
  private static BallTracker.Hit update(ByteBuffer y,long timestamp){
    return tracker.update(y,W,H,ROW,STRIDE,timestamp);
  }
  public static void main(String[] args){
    ByteBuffer frame=disk(image(66),122,90,12,216);
    BallTracker.Hit hit=start(frame.asReadOnlyBuffer());
    check(hit!=null&&Math.abs(hit.x-122)<.1&&Math.abs(hit.y-90)<.1&&Math.abs(hit.radius-12)<.5,"seed from padded Y plane");
    check(update(frame,T)==null&&tracker.active(),"duplicate is not a measurement");
    check(update(frame,T-1)==null&&tracker.active(),"out of order frame");
    check(update(frame,T+DT)!=null&&frame.position()==OFFSET,"stationary and position unchanged");
    for(int i=1;i<=6;i++){
      hit=update(disk(image(80+i),122+10*i,90-3*i,12-i,216-i),T+DT*(i+1));
      check(hit!=null&&hit.x==122+10*i&&hit.y==90-3*i,"observed shrinking ball");
    }
    check(update(image(72),T+8*DT)==null&&!tracker.active(),"no extrapolation on missing point");
    check(update(frame,T+9*DT)==null,"cannot silently re-acquire");
    check(start(image(235))==null,"bright uniform background");
    check(start(disk(image(170),120,88,8,193))==null,"weak contrast");
    check(start(disk(image(60),120,88,1,232))==null,"tiny highlight");
    check(start(disk(image(60),148,88,9,225))==null,"tap not on target");
    ByteBuffer line=image(55);
    for(int j=84;j<=92;j++)for(int i=65;i<180;i++)line.put(OFFSET+j*ROW+i*STRIDE,(byte)232);
    check(start(line)==null,"line or club rejection");
    ByteBuffer square=image(70);
    for(int j=78;j<=98;j++)for(int i=110;i<=130;i++)square.put(OFFSET+j*ROW+i*STRIDE,(byte)226);
    check(start(square)==null,"square rejection");
    check(start(frame)!=null,"explicit re-seed");
    ByteBuffer pair=disk(disk(image(70),102,90,12,215),142,90,12,215);
    check(update(pair,T+DT)==null&&!tracker.active(),"equally plausible targets");
    start(frame);
    check(update(disk(image(70),173,90,12,220),T+DT)==null&&!tracker.active(),"jump outside association gate");
    start(frame);
    check(update(frame,T+200_000_000L)==null&&!tracker.active(),"stale frame");
    start(frame);
    check(tracker.update(frame,W-1,H,ROW,STRIDE,T+DT)==null&&!tracker.active(),"size change invalidates");
    check(tracker.start(frame,W,H,ROW,STRIDE,Float.NaN,88,T)==null,"invalid tap");
    check(tracker.start(frame,W,H,ROW,STRIDE,W,88,T)==null,"offscreen tap");
    check(tracker.start(frame,W,H,ROW,STRIDE,120,88,0)==null,"invalid time");
    check(tracker.start(frame,W,H,ROW+1,STRIDE,120,88,T)==null,"short buffer");
    check(tracker.start(frame,W,H,W,STRIDE,120,88,T)==null,"overlapping rows");
    check(tracker.start(frame,W,H,ROW,0,120,88,T)==null,"invalid stride");
    check(start(null)==null,"no image");
    check(tracker.start(disk(image(40),0,80,10,230),W,H,ROW,STRIDE,0,80,T)==null,"clipped target");
    check(start(disk(image(60),120,88,3,210))!=null,"small valid ball");
    check(start(disk(image(60),120,88,34,210))!=null,"near ball");
    start(frame);tracker.reset();check(!tracker.active()&&update(frame,T+DT)==null,"reset clears seed");
    System.out.println("PASS: "+checks+" synthetic bright-ball tracking checks; no field validation");
  }
}
