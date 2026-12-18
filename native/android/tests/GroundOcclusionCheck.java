package app.playpark.parkcaddy;

/** Synthetic camera-axis depth tests. No camera or ARCore required. */
public final class GroundOcclusionCheck {
  private static int checks;
  private static void check(boolean ok,String what){
    if(!ok)throw new AssertionError(what);
    checks++;
  }
  private static void pair(GroundOcclusion g,float x,float y,float z){
    g.add(x-.006f,y,z);g.add(x+.006f,y,z+.004f);
  }

  public static void main(String[] args){
    GroundOcclusion g=new GroundOcclusion();
    pair(g,0,0,1);
    check(!g.hidden(0,0,2,100),"no depth frame");
    g.begin(0,0);
    pair(g,0,0,1);
    check(!g.hidden(0,0,2,0),"zero timestamp");
    g.begin(1,100);
    g.add(0,0,1);
    g.add(0,0,1);
    check(!g.hidden(0,0,2,100),"repeated single pixel");
    g.begin(1,101);
    g.add(.006f,0,1);
    check(!g.hidden(0,0,2,101),"duplicate timestamp cannot create support");
    g.begin(2,120);
    pair(g,0,0,1);
    check(g.hidden(0,0,1.12f,120),"close foreground across a column boundary");
    check(!g.hidden(0,0,1.06f,120),"small depth noise");
    check(!g.hidden(0,0,.9f,120),"grid in front");
    check(!g.hidden(.06f,0,2,120),"do not grow sideways");
    check(!g.hidden(0,.03f,2,120),"do not grow vertically");
    check(!g.hidden(0,0,2,119),"clock went backwards");
    g.begin(2,230);
    g.begin(1,230);
    check(g.hidden(0,0,2,230),"brief retention");
    check(!g.hidden(0,0,2,120+GroundOcclusion.MAX_AGE_MS+1),"duplicate cannot renew");
    g.begin(3,280);
    pair(g,0,0,1);
    check(g.hidden(0,0,2,280),"new evidence");
    g.begin(4,300);
    check(!g.hidden(0,0,2,300),"empty frame immediately clears support");
    g.add(0,-.006f,1);
    g.add(0,.006f,1.005f);
    check(g.hidden(0,0,2,300),"across a row boundary");
    g.add(.003f,.003f,1.5f);
    check(!g.hidden(0,0,2,300),"mixed depth edge");
    g.begin(5,310);
    pair(g,.5f,.5f,4.57f);
    check(!g.hidden(.5f,.519f,5,310),"grazing angle offset");
    check(g.hidden(.5f,.5f,5,310),"same data on centre ray");
    g.clear();
    check(!g.hidden(.5f,.5f,5,310),"tracking loss");
    g.begin(1,0);
    pair(g,.5f,.5f,1);
    check(g.hidden(.5f,.5f,2,0),"session restart");
    for(float bad:new float[]{Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY,-1.01f,1.01f}){
      check(!g.hidden(bad,.5f,2,0)&&!g.hidden(.5f,bad,2,0),"invalid NDC query");
      g.add(bad,1,1);g.add(1,bad,1);
    }
    check(!g.hidden(1,1,2,0),"offscreen samples cannot pollute corners");
    for(float bad:new float[]{Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY,0,-1}){
      check(!g.hidden(.5f,.5f,bad,0),"invalid vertex depth");
      pair(g,0,0,bad);
    }
    pair(g,0,0,.29f);pair(g,0,0,30.1f);
    check(!g.hidden(0,0,32,0),"invalid camera depths");
    for(float sx:new float[]{-1,1})for(float sy:new float[]{-1,1}){
      g.add(sx,sy,1);g.add(.995f*sx,.995f*sy,1);
      check(g.hidden(sx,sy,2,0),"screen corner");
    }
    for(int r=0;r<40;r++)for(int c=0;c<25;c++){
      float x=-.96f+.08f*c,y=-.975f+.05f*r;
      pair(g,x,y,2);
      check(g.hidden(x,y,3,0)&&!g.hidden(x,y,2.04f,0),"local visibility");
    }
    // The UI transform moves while the old raw depth image still owns its support.
    for(float scale:new float[]{.92f,1f,1.08f}){
      g.clear();
      float[] m={1/scale,0,0,0, 0,1/scale,0,0, 0,0,-1,-1/scale, 0,0,0,0};
      g.begin(10,500,m);
      g.addMap(-.007f*scale,0,-2*scale,2);
      g.addMap(.007f*scale,0,-2*scale,2);
      m[12]=.5f;
      check(g.active(560)&&g.behind(0,0,-2.6f*scale,560),"foreground in original frame");
      check(!g.behind(0,0,-2*scale,560),"scaled surface remains visible");
      check(!g.behind(1,0,-3*scale,560),"nearby surface unaffected");
      check(!g.behind(0,0,3*scale,560),"behind the camera");
      check(!g.active(641)&&!g.behind(0,0,-3*scale,641),"expired transform");
    }
    System.out.println("PASS: "+checks+" synthetic foreground depth, support and expiry checks");
  }
}
