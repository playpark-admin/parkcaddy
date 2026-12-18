package app.playpark.parkcaddy;
public final class ObservationCacheCheck {
 static void check(boolean value,String name){if(!value)throw new AssertionError(name);}
 public static void main(String[] args){
   ObservationCache c=new ObservationCache();
   check(!c.usable(1000),"unobserved never cached");
   c.accept(.12f,.05f,1000);
   check(c.usable(4100)&&c.usable(601000),"historical observation retained up to 10min");
   check(!c.usable(601001)&&!c.usable(999),"expired or clock reversal hidden");
   c.rebase(.04f);
   check(Math.abs(c.height+.04f-.12f)<.00001,"world height preserved through datum change");
   check(c.seen==1000&&c.rebased&&!c.usable(601001),"rebasing does not refresh evidence");
   c.accept(Float.NaN,.05f,5000);c.accept(3,.05f,500);
   check(c.seen==1000&&Math.abs(c.height-.08f)<.00001,"invalid and older input cannot refresh");
   c.clear();check(!c.usable(2000),"tracking reset discards snapshot");
   c.accept(.09f,.05f,2000);check(c.usable(2001)&&!c.rebased,"new accepted observation replaces history");
   StableHeight live=new StableHeight();
   for(int i=0;i<6;i++)live.observe(.09f,3000+i*200,i*.02f,1,0);
   check(!live.valid(),"stored snapshot cannot satisfy seven-sample gate");
   live.observe(.09f,4200,.12f,1,0);check(live.valid(),"new evidence qualifies independently");
   System.out.println("PASS: cache lifetime, freshness separation, datum rebase and invalidation");
 }
}
