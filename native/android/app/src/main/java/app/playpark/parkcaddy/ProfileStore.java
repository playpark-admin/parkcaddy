package app.playpark.parkcaddy;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import java.util.Locale;

/** Private, install-local calibration only. No raw terrain, coordinates, or recordings. */
final class ProfileStore {
  private final SharedPreferences prefs;
  private final String device;
  private String key;
  private final boolean wide;
  private boolean connected;
  ProfileStore(Context c) {
    this(c.getSharedPreferences("pc_calibration_26",Context.MODE_PRIVATE),Build.MODEL,
        c.getResources().getConfiguration().smallestScreenWidthDp>=600);
  }
  ProfileStore(SharedPreferences prefs,String model,boolean wide){
    this.prefs=prefs;
    this.wide=wide;
    this.device=model;
    key=prefs.getString("last."+context(),"");
  }
  private String context(){return device+(wide?".wide":".compact");}
  String name(){return device+"  ·  "+(wide?"넓은 화면":"일반 화면");}
  String key(){return key;}
  boolean ready(){return !key.isEmpty();}
  void bind(String camera,int width,int height){
    key=context()+"."+camera+"."+width+"x"+height+".";
    prefs.edit().putString("last."+context(),key).apply();
    connected=true;
  }
  boolean connected(){return connected;}
  boolean measured(){return ready()&&prefs.contains(key+"factor");}
  boolean useScale(){return measured()&&prefs.getBoolean(key+"enabled",false);}
  float factor(){return DeviceLearning.distanceScale(true,prefs.getFloat(key+"factor",1));}
  float scale(){return useScale()?factor():1;}
  boolean learn(){return ready()&&prefs.getBoolean(key+"learn",false);}
  private String modelKey(){return key+"model."+Float.floatToIntBits(scale());}
  String state(){
    if(!ready())return "";
    String state=prefs.getString(modelKey(),"");
    return DeviceLearning.compatible(state,scale())?state:"";
  }
  void saveModel(String token,String serialized){
    if(connected&&key.equals(token)&&learn()&&DeviceLearning.compatible(serialized,scale()))
      prefs.edit().putString(modelKey(),serialized).apply();
  }
  void apply(ArCameraRenderer renderer,boolean registering){
    renderer.setDeviceCalibration(useScale(),factor(),key,state(),connected&&learn()&&!registering);
  }
  void setLearning(boolean value){if(ready())prefs.edit().putBoolean(key+"learn",value).apply();}
  void setDistance(boolean value){if(measured())prefs.edit().putBoolean(key+"enabled",value).apply();}
  void saveDistance(ReferenceDistance result){
    if(!connected||!result.passed())throw new IllegalStateException("Unverified distance profile");
    float next=result.factor();
    // Store only the current calibration and one baseline model for the unscaled mode.
    SharedPreferences.Editor e=prefs.edit();
    if(measured()&&factor()!=next&&factor()!=1)
      e.remove(key+"model."+Float.floatToIntBits(factor()));
    e.putFloat(key+"factor",next).putBoolean(key+"enabled",true)
        .putFloat(key+"validation",result.measured(5)).putLong(key+"saved",System.currentTimeMillis()).apply();
  }
  String comparison(){
    float measured=prefs.getFloat(key+"validation",Float.NaN);
    if(!Float.isFinite(measured))return "";
    return String.format(Locale.KOREA,"등록 당시 5 m    %.2f m  →  %.2f m",measured,measured*factor());
  }
  String description(){
    if(!measured())return "등록 전";
    if(!useScale())return "사용 안 함";
    return factor()==1?"기본값 유지":String.format(Locale.KOREA,"%+.1f%% 적용",(factor()-1)*100);
  }
  String learningStatus(){
    return !learn()?"꺼짐":DeviceLearning.active(state())?"보정 중":"학습 중";
  }
  void clear(){
    if(!ready())return;
    SharedPreferences.Editor e=prefs.edit();
    for(String k:prefs.getAll().keySet())if(k.startsWith(key))e.remove(k);
    e.apply();
  }
}
