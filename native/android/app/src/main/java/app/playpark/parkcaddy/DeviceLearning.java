package app.playpark.parkcaddy;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.CRC32;

/**
 * Learns only a CHANGE in vertical bias between two views of the same ground.
 * It never assigns a true height or derives a metric distance from camera pitch.
 * One vote per disjoint pair of depth timestamps. Raw samples stay in RAM only.
 */
final class DeviceLearning {
  private static final int TRAIN=12, TEST=6, MIN_CELLS=12;
  private static final int HALF=24, SIDE=2*HALF+1, LIMIT=SIDE*SIDE;
  private static final float MAX_COEFF=.08f, MAX_CHANGE=.020f;
  private static final String VERSION="pitch1";
  private final float scale;
  private float current,previous,candidate;
  private int total,trained,checked,ascend,descend,worse,reverted,won;
  private double xx,xy,rawError,nextError,currentError,win;
  // No serialized positions, timestamps, cell heights, camera poses or identifiers.
  private final float[] base=new float[LIMIT],diff=new float[LIMIT],scratch=new float[LIMIT];
  private final int[] keys=new int[LIMIT];
  private final boolean[] visited=new boolean[LIMIT];
  private long timestamp,firstAt;
  private float pitch,firstPitch;
  private int count;
  private boolean first,collecting,waiting;
  DeviceLearning(float scale){this.scale=scale;}

  static float distanceScale(boolean enabled,float value){
    return enabled&&value>=.92f&&value<=1.08f?value:1f;
  }
  static void toMetric(float[] vector,float scale){
    vector[0]*=scale;vector[1]*=scale;vector[2]*=scale;
  }
  // Model maps metric grid coordinates to AR world coordinates. Keep its translation.
  static void inverseBasis(float[] model,float scale){
    for(int i=0;i<12;i++)model[i]/=scale;
  }
  static float baselineFactor(float scale){return 1/Math.max(1,scale);}

  int reversions(){return reverted;}
  // This state deliberately does not include the aggregate regression statistics.
  void interrupt(){waiting=collecting=false;}
  void begin(long depthTimestamp,long now,float sinPitch){
    collecting=false;
    if(depthTimestamp<=timestamp)return;
    timestamp=depthTimestamp;
    if(now<0||!Float.isFinite(sinPitch)||sinPitch<0||sinPitch>1){interrupt();return;}
    if(waiting&&(now<firstAt||now-firstAt>2800))waiting=false;
    first=!waiting;pitch=sinPitch;
    if(first){
      firstAt=now;firstPitch=pitch;
      Arrays.fill(base,Float.NaN);
    }else{
      float dp=Math.abs(pitch-firstPitch);
      if(now-firstAt<350||dp<.10f||dp>.48f)return;
    }
    count=0;Arrays.fill(visited,false);collecting=true;
  }
  // Call once per accepted, centered and live raw bin. No corrected height is read.
  void raw(int ix,int iz,float height){
    if(!collecting||!Float.isFinite(height)||Math.abs(height)>2||ix< -HALF||ix>HALF||iz< -HALF||iz>HALF)return;
    int r=ix*ix+iz*iz;
    if(r<4||r>HALF*HALF)return;
    int key=(iz+HALF)*SIDE+ix+HALF;
    if(visited[key])return;
    visited[key]=true;
    if(first){base[key]=height;count++;return;}
    if(!Float.isFinite(base[key]))return;
    keys[count]=key;diff[count++]=height-base[key];
  }
  boolean finish(){
    if(!collecting)return false;
    collecting=false;
    if(first){waiting=count>=MIN_CELLS;return false;}
    waiting=false;
    if(count<MIN_CELLS)return false;
    System.arraycopy(diff,0,scratch,0,count);Arrays.sort(scratch,0,count);
    float center=scratch[count/2];
    if(Math.abs(center)>.045f)return false;
    double sx=0,sz=0,sxx=0,szz=0,sxz=0;
    int n=0;
    for(int i=0;i<count;i++){
      if(Math.abs(diff[i]-center)>.015f)continue;
      double x=keys[i]%SIDE-HALF,z=keys[i]/SIDE-HALF;
      sx+=x;sz+=z;sxx+=x*x;szz+=z*z;sxz+=x*z;
      scratch[n++]=diff[i];
    }
    if(n<MIN_CELLS||4*n<3*count)return false;
    double vx=sxx/n-sx*sx/(n*n),vz=szz/n-sz*sz/(n*n),cov=sxz/n-sx*sz/(n*n);
    // Grid units are 25 cm. Reject a thin strip, including diagonal arrangements.
    if(vx*vz-cov*cov<=.52*(vx+vz))return false;
    Arrays.sort(scratch,0,n);
    compare(pitch-firstPitch,scratch[n/2]);
    return true;
  }
  // Validation must charge the full raw error wherever deployment would abstain.
  private static double heldOutError(float coefficient,float x,float y){
    float d=coefficient*x;
    return Math.abs(d)>MAX_CHANGE||Math.abs(y-d)>.018f?Math.abs(y):Math.abs(y-d);
  }
  private void compare(float x,float y){
    total=Math.min(100000000,total+1);
    double raw=Math.abs(y),used=Math.abs(y-current*x);
    if(current!=0){
      worse=used>raw+.002?worse+1:0;
      if(worse>=4){
        // Prefer the preceding validated model only if it helps on this comparison.
        current=Math.abs(y-previous*x)<raw?previous:0;
        previous=0;worse=0;win=0;reverted++;resetRound();return;
      }
    }
    if(x>0)ascend++;else descend++;
    if(trained<TRAIN){
      xx+=x*x;xy+=x*y;trained++;
      if(trained==TRAIN){
        double estimate=xy/xx;
        if(ascend<3||descend<3||Math.abs(estimate)>MAX_COEFF||Math.abs(estimate)<.008){
          resetRound();return;
        }
        candidate=(float)estimate;
        ascend=descend=0;
      }
      return;
    }
    // No changes to candidate on the next six unseen pairs.
    checked++;
    double trial=heldOutError(candidate,x,y);
    rawError+=raw;nextError+=trial;currentError+=Math.min(raw,heldOutError(current,x,y));
    if(trial<raw)won++;
    if(checked<TEST)return;
    if(ascend>=2&&descend>=2&&won>=5&&nextError<=.80*rawError
        &&rawError-nextError>=.001*TEST&&nextError+.0005*TEST<currentError){
      previous=current;current=candidate;worse=0;win=(rawError-nextError)/TEST;
    }
    resetRound();
  }
  private void resetRound(){
    trained=checked=ascend=descend=won=0;
    xx=xy=rawError=nextError=currentError=0;candidate=0;
  }
  // Only adjust a qualified re-observation relative to its own original view.
  // A conflicting view remains an unmodified input to the normal dispute gates.
  float correct(float raw,float matched,float pitch0,float pitch1){
    if(current==0||!Float.isFinite(matched)||!Float.isFinite(raw)
        ||!(pitch0>=0&&pitch0<=1&&pitch1>=0&&pitch1<=1))return raw;
    float x=pitch1-pitch0;
    if(Math.abs(x)<.10f||Math.abs(x)>.48f)return raw;
    float change=current*x,delta=raw-matched;
    if(Math.abs(change)>MAX_CHANGE||Math.abs(delta)>.055f||Math.abs(delta-change)>.018f
        ||Math.abs(delta-change)>=Math.abs(delta)||Math.abs(raw-change)>2)return raw;
    return raw-change;
  }

  private static String checksum(String body){
    CRC32 checksum=new CRC32();checksum.update(body.getBytes(StandardCharsets.UTF_8));
    return Long.toHexString(checksum.getValue());
  }
  String serialize(){
    String body=VERSION+"|"+scale+"|"+total+"|"+trained+"|"+checked+"|"+ascend+"|"+descend
        +"|"+worse+"|"+reverted+"|"+won+"|"+current+"|"+previous+"|"+candidate+"|"+xx
        +"|"+xy+"|"+rawError+"|"+nextError+"|"+currentError+"|"+win;
    return body+"|"+checksum(body);
  }
  private static DeviceLearning read(String state){
    if(state==null||state.length()>640)return null;
    try{
      String[] f=state.split("\\|",-1);
      if(f.length!=20||!VERSION.equals(f[0])||!checksum(state.substring(0,state.lastIndexOf('|'))).equals(f[19]))return null;
      float scale=Float.parseFloat(f[1]);if(distanceScale(true,scale)!=scale)return null;
      DeviceLearning m=new DeviceLearning(scale);
      m.total=Integer.parseInt(f[2]);m.trained=Integer.parseInt(f[3]);m.checked=Integer.parseInt(f[4]);
      m.ascend=Integer.parseInt(f[5]);m.descend=Integer.parseInt(f[6]);m.worse=Integer.parseInt(f[7]);
      m.reverted=Integer.parseInt(f[8]);m.won=Integer.parseInt(f[9]);
      m.current=Float.parseFloat(f[10]);m.previous=Float.parseFloat(f[11]);m.candidate=Float.parseFloat(f[12]);
      m.xx=Double.parseDouble(f[13]);m.xy=Double.parseDouble(f[14]);m.rawError=Double.parseDouble(f[15]);
      m.nextError=Double.parseDouble(f[16]);m.currentError=Double.parseDouble(f[17]);m.win=Double.parseDouble(f[18]);
      if(m.total<0||m.total>100000000||m.trained<0||m.trained>TRAIN||m.checked<0||m.checked>=TEST
          ||m.ascend<0||m.descend<0||m.ascend>TRAIN||m.descend>TRAIN||m.worse<0||m.worse>=4
          ||m.reverted<0||m.reverted>m.total||m.won<0||m.won>m.checked||m.total<m.trained+m.checked
          ||m.ascend+m.descend!=(m.trained<TRAIN?m.trained:m.checked)
          ||(m.trained<TRAIN&&(m.checked!=0||m.candidate!=0))||(m.trained==TRAIN&&(m.candidate==0||m.xx<=0))
          ||(m.current!=0&&m.total<TRAIN+TEST)
          ||!(Math.abs(m.current)<=MAX_COEFF&&Math.abs(m.previous)<=MAX_COEFF&&Math.abs(m.candidate)<=MAX_COEFF
          &&m.xx>=0&&m.xx<=TRAIN&&Math.abs(m.xy)<=TRAIN&&m.rawError>=0&&m.rawError<=TEST
          &&m.nextError>=0&&m.nextError<=TEST&&m.currentError>=0&&m.currentError<=TEST&&m.win>=0&&m.win<=.05))return null;
      return m;
    }catch(RuntimeException invalid){return null;}
  }
  static DeviceLearning load(String state,float scale){
    DeviceLearning m=read(state);return m!=null&&m.scale==scale?m:new DeviceLearning(scale);
  }
  static boolean compatible(String state,float scale){DeviceLearning m=read(state);return m!=null&&m.scale==scale;}
  static boolean active(String state){DeviceLearning m=read(state);return m!=null&&m.current!=0;}
  static String summary(String state){
    DeviceLearning m=read(state);
    if(m==null)return "각도 비교 0회 · 학습 대기";
    return (m.current!=0?"보정 적용":"보정 대기")+" · 각도 비교 "+m.total+"회\n"
        +(m.trained<TRAIN?"학습 "+m.trained+"/"+TRAIN:"별도 검증 "+m.checked+"/"+TEST)
        +(m.win>0?String.format(Locale.KOREA," · 검증 평균 차이 %.1f mm 감소",1000*m.win):"")
        +(m.reverted>0?" · 자동 복구 "+m.reverted+"회":"");
  }
}
