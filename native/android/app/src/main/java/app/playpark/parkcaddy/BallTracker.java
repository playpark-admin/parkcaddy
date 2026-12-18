package app.playpark.parkcaddy;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Tap-seeded bright ball tracker for a steady phone. Only the measured image centroid
 * is returned. The velocity gate cannot generate a hit, or bridge a missed observation.
 * The caller owns the CPU image and closes it immediately after each call.
 */
final class BallTracker {
  static final class Hit {
    final float x,y,radius;
    private final int luma;
    Hit(float x,float y,float radius,int luma){
      this.x=x;this.y=y;this.radius=radius;this.luma=luma;
    }
  }

  private static final int HALF=80, SIDE=2*HALF+1;
  private static final long MAX_GAP_NS=180_000_000L;
  private static final int[] DX={100,92,71,38,0,-38,-71,-92,-100,-92,-71,-38,0,38,71,92};
  private static final int[] DY={0,38,71,92,100,92,71,38,0,-38,-71,-92,-100,-92,-71,-38};
  // Bounded, reusable component workspace. No image, camera handle or trajectory is held.
  private final boolean[] mask=new boolean[SIDE*SIDE];
  private final int[] queue=new int[SIDE*SIDE],histogram=new int[256];
  private Hit last;
  private int width,height;
  private long lastTime;
  private float vx,vy;
  private boolean hasVelocity;

  boolean active(){return last!=null;}
  void reset(){last=null;lastTime=0;width=height=0;vx=vy=0;hasVelocity=false;}

  Hit start(ByteBuffer y,int w,int h,int rowStride,int pixelStride,float tapX,float tapY,long timestampNs){
    reset();
    if(!Float.isFinite(tapX)||!Float.isFinite(tapY)||tapX<0||tapY<0||tapX>=w||tapY>=h)return null;
    return observe(y,w,h,rowStride,pixelStride,tapX,tapY,timestampNs);
  }
  Hit update(ByteBuffer y,int w,int h,int rowStride,int pixelStride,long timestampNs){
    if(last==null||timestampNs<=lastTime)return null;
    if(timestampNs-lastTime>MAX_GAP_NS||width!=w||height!=h){reset();return null;}
    return observe(y,w,h,rowStride,pixelStride,last.x,last.y,timestampNs);
  }
  private Hit observe(ByteBuffer y,int w,int h,int row,int stride,float x,float cy,long time){
    long span=(w-1L)*stride+1L;
    if(y==null||time<=0||w<9||h<9||stride<1||row<span||(h-1L)*row+span>y.remaining()){
      reset();return null;
    }
    float ms=last==null?0:(time-lastTime)*.000001f;
    int extent=last==null?HALF:Math.min(HALF,(int)Math.ceil(7+last.radius*(2.6f+.068f*ms)));
    int left=Math.max(0,Math.round(x)-extent),top=Math.max(0,Math.round(cy)-extent);
    int right=(int)Math.min(w-1L,(long)Math.round(x)+extent);
    int bottom=(int)Math.min(h-1L,(long)Math.round(cy)+extent);
    Hit hit;
    try {
      hit=detect(y,row,stride,left,top,right-left+1,bottom-top+1,x,cy,ms);
    } finally {
      Arrays.fill(mask,false);
      Arrays.fill(queue,0);
      Arrays.fill(histogram,0);
    }
    if(hit==null){reset();return null;}
    if(last!=null&&ms>=5){
      vx=(hit.x-last.x)/ms;vy=(hit.y-last.y)/ms;hasVelocity=true;
    }
    width=w;height=h;lastTime=time;last=hit;
    return hit;
  }
  private Hit detect(ByteBuffer y,int row,int stride,int left,int top,int w,int h,float x,float cy,float ms){
    int base=y.position()+top*row+left*stride;
    int samples=0;
    for(int j=0;j<h;j+=3)for(int i=0;i<w;i+=3){
      histogram[y.get(base+j*row+i*stride)&255]++;samples++;
    }
    int median=0,needed=(samples+1)/2;
    while(median<255&&(needed-=histogram[median])>0)median++;
    int threshold=Math.max(135,median+Math.max(22,(235-median)*4/10));
    if(threshold>255)return null;
    // One-pixel inactive border prevents horizontal wrap and rejects clipped components.
    for(int j=1;j<h-1;j++)for(int i=1;i<w-1;i++)
      mask[j*w+i]=(y.get(base+j*row+i*stride)&255)>=threshold;
    Hit found=null;
    for(int p=w+1;p<w*(h-1);p++){
      if(!mask[p])continue;
      int minX=w,maxX=0,minY=h,maxY=0,sumX=0,sumY=0,n=1;
      queue[0]=p;mask[p]=false;
      for(int k=0;k<n;k++){
        int index=queue[k],px=index%w,py=index/w;
        minX=Math.min(minX,px);maxX=Math.max(maxX,px);
        minY=Math.min(minY,py);maxY=Math.max(maxY,py);
        sumX+=px;sumY+=py;
        if(mask[index-1]){mask[index-1]=false;queue[n++]=index-1;}
        if(mask[index+1]){mask[index+1]=false;queue[n++]=index+1;}
        if(mask[index-w]){mask[index-w]=false;queue[n++]=index-w;}
        if(mask[index+w]){mask[index+w]=false;queue[n++]=index+w;}
      }
      if(n<24||n>3700||minX<=1||minY<=1||maxX>=w-2||maxY>=h-2)continue;
      int bw=maxX-minX+1,bh=maxY-minY+1;
      float fill=(float)n/(bw*bh);
      if(Math.min(bw,bh)<Math.max(bw,bh)*.72f||fill<.58f||fill>.91f)continue;
      float radius=(float)Math.sqrt(n/Math.PI),mx=(float)sumX/n,my=(float)sumY/n;
      float dx=left+mx-x,dy=top+my-cy;
      if(last==null){
        if(Math.hypot(dx,dy)>1+.9f*radius)continue;
      }else{
        if(Math.abs(radius-last.radius)>1+.24f*last.radius)continue;
        if(Math.hypot(dx,dy)>3+last.radius*(.6f+.068f*ms))continue;
        if(hasVelocity&&Math.hypot(vx,vy)*ms>last.radius*.8f
            &&Math.hypot(dx-vx*ms,dy-vy*ms)>3+last.radius*(.85f+.024f*ms))continue;
      }
      int inside=0,outside=0,clear=0;
      for(int j=0;j<16;j++){
        int ox=Math.round(mx+DX[j]*radius*.014f),oy=Math.round(my+DY[j]*radius*.014f);
        if(ox<0||ox>=w||oy<0||oy>=h){clear=0;break;}
        int ix=Math.round(mx+DX[j]*radius*.0065f),iy=Math.round(my+DY[j]*radius*.0065f);
        int inner=y.get(base+iy*row+ix*stride)&255,outer=y.get(base+oy*row+ox*stride)&255;
        if(inner>=threshold&&inner-outer>=25)clear++;
        inside+=inner;outside+=outer;
      }
      if(clear<13||inside-outside<16*35)continue;
      int brightness=inside/16;
      if(last!=null&&Math.abs(brightness-last.luma)>45)continue;
      if(found!=null)return null; // Ambiguous association, require a new tap.
      found=new Hit(left+mx,top+my,radius,brightness);
    }
    return found;
  }
}
