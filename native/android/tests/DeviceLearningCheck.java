package app.playpark.parkcaddy;

public final class DeviceLearningCheck {
  private static int checks;
  private static long stamp;
  private static void ok(boolean pass,String detail){
    if(!pass)throw new AssertionError(detail);checks++;
  }
  private static boolean close(float a,float b){return Math.abs(a-b)<1e-5;}
  private static boolean view(DeviceLearning d,long t,float pitch,float bias,int n,int moved,boolean strip){
    d.begin(t,t,pitch);
    for(int i=0;i<n;i++){
      int x=i%5-2,z=-8-(i/5);
      float y=.006f*x*z+.03f*x-.02f*z+bias+(i<moved?.08f:0);
      d.raw(strip?0:x,strip?-i:z,y);
      d.raw(strip?0:x,strip?-i:z,y+.1f); // duplicate within frame
    }
    return d.finish();
  }
  private static boolean pair(DeviceLearning d,float dp,float gain,int n,int moved,boolean strip){
    stamp+=1000;
    view(d,stamp,.5f,0,n,0,strip);
    return view(d,stamp+500,.5f+dp,dp*gain,n,moved,strip);
  }
  private static void train(DeviceLearning d,int n,float gain){
    for(int i=0;i<n;i++){
      if(!pair(d,(i%2==0?.20f:-.20f),gain,25,2,false))throw new AssertionError("pair");
    }
  }
  private static boolean active(DeviceLearning d){return DeviceLearning.active(d.serialize());}
  public static void main(String[] args){
    DeviceLearning d=new DeviceLearning(1);
    String none=d.serialize();
    ok(!pair(d,.02f,.05f,25,0,false),"small pitch change");
    d.interrupt();
    ok(!pair(d,.21f,.05f,11,0,false),"too few distinct bins");
    ok(!pair(d,.21f,.05f,25,0,true),"line of bins");
    ok(!pair(d,.21f,.05f,25,7,false),"insufficient consensus");
    ok(!pair(d,.21f,.3f,25,0,false),"large jump");
    stamp+=1500;
    view(d,stamp,.4f,0,25,0,false);
    ok(!view(d,stamp,.6f,.01f,25,0,false),"timestamp replay");
    ok(!view(d,stamp-1,.6f,.01f,25,0,false),"out of order");
    d.interrupt();
    ok(!view(d,stamp+500,.6f,.01f,25,0,false),"new reference separation");
    ok(!view(d,stamp+4100,.4f,.01f,25,0,false),"expired comparison");
    d.interrupt();stamp+=5000;
    ok(none.equals(d.serialize()),"no samples persisted");
    train(d,12,.05f);
    ok(!active(d)&&DeviceLearning.summary(d.serialize()).contains("검증 0/6"),"training alone cannot publish");
    d=DeviceLearning.load(d.serialize(),1);
    train(d,5,.05f);
    ok(!active(d),"five holdouts insufficient");
    d=DeviceLearning.load(d.serialize(),1);
    train(d,1,.05f);
    ok(active(d)&&DeviceLearning.summary(d.serialize()).contains("18회"),"validated independent held-out set");
    String saved=d.serialize();
    ok(saved.length()<640&&DeviceLearning.compatible(saved,1),"bounded record");
    ok(!DeviceLearning.compatible(saved,.99f)&&!active(DeviceLearning.load(saved,.99f)),"scale mismatch");
    ok(!active(DeviceLearning.load(saved+"x",1))&&!DeviceLearning.active(null),"invalid payload");
    d=DeviceLearning.load(saved,1);
    ok(close(d.correct(.27f,.26f,.5f,.7f),.26f),"hill retained");
    ok(close(d.correct(.25f,.26f,.7f,.5f),.26f),"reverse tilt");
    ok(close(d.correct(.33f,.26f,.5f,.7f),.33f),"disputed step");
    ok(close(d.correct(.25f,.26f,.5f,.7f),.25f),"opposite residual");
    ok(close(d.correct(.28f,.26f,.1f,.55f),.28f),"above correction cap");
    ok(close(d.correct(.27f,Float.NaN,.5f,.7f),.27f),"no fresh match");
    train(d,3,-.05f);ok(active(d),"rollback requires independent failures");
    train(d,1,-.05f);ok(!active(d)&&d.reversions()==1,"automatic rollback");
    d=new DeviceLearning(1);train(d,12,.05f);train(d,6,-.05f);
    ok(!active(d),"opposite validation failure");
    d=new DeviceLearning(1);train(d,12,.05f);
    for(int i=0;i<6;i++)pair(d,.20f,.05f,25,0,false);
    ok(!active(d),"holdout must cover both directions");
    d=new DeviceLearning(1);
    for(int i=0;i<18;i++)pair(d,i%2==0?.4f:-.4f,.06f,25,0,false);
    ok(!active(d),"no model if validation would exceed correction cap");
    d=new DeviceLearning(1);train(d,18,0);
    ok(!active(d),"no signal");
    ok(DeviceLearning.distanceScale(true,.92f)==.92f&&DeviceLearning.distanceScale(true,1.08f)==1.08f,"valid scales");
    ok(DeviceLearning.distanceScale(true,.91f)==1&&DeviceLearning.distanceScale(true,Float.NaN)==1
        &&DeviceLearning.distanceScale(false,1.08f)==1,"scale fallback");
    float[] p={1,2,-3},model={1,0,0,0,0,1,0,0,0,0,1,0,5,2,7,1};
    DeviceLearning.toMetric(p,1.08f);DeviceLearning.inverseBasis(model,1.08f);
    ok(close(p[0]*model[0]+model[12],6)&&close(p[1]*model[5]+model[13],4)
        &&close(p[2]*model[10]+model[14],4)&&model[15]==1,"projection inverse leaves anchor fixed");
    ok(close(1.08f*DeviceLearning.baselineFactor(1.08f),1)
        &&DeviceLearning.baselineFactor(.92f)==1,"movement gate not relaxed");
    System.out.println("PASS: "+checks+" synthetic device-learning, replay, validation, rollback and scale checks.");
  }
}