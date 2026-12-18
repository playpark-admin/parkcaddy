package app.playpark.parkcaddy;

import java.util.Arrays;

public final class RollForecastCheck {
  private static int checks;
  private static void check(boolean ok, String field) {
    if (!ok) throw new AssertionError(field);
    checks++;
  }
  private static float[] constant(int n, float side) {
    float[] grades = new float[n];
    Arrays.fill(grades, side);
    return grades;
  }
  private static float peak(RollForecast.Result r) {
    float max = 0;
    for (float x : r.lateral) if (Math.abs(x) > Math.abs(max)) max = x;
    return max;
  }
  private static void verify(RollForecast.Result r, float length) {
    check(r != null && r.lateral.length >= 50 && r.lateral.length == r.forward.length, "path");
    int last = r.forward.length-1;
    check(r.lateral[0] == 0 && r.forward[0] == 0 && Math.abs(r.lateral[last]) <= .005
        && r.forward[last] == length && Float.isFinite(r.speed) && r.speed > 0, "endpoints");
    for (int i=1;i<=last;i++) {
      if (!Float.isFinite(r.lateral[i]) || !(r.forward[i] > r.forward[i-1]))
        throw new AssertionError("trajectory");
    }
  }
  private static void fixture(float[] d, float[] y, float side, float speed, float bend) {
    float[] cross = constant(d.length - 1, side);
    for (int m = 80; m <= 95; m++) {
      float prev = 0;
      for (int t = 0; t < 3; t++) {
        RollForecast.Result r = RollForecast.solve(d,y,cross,m,t);
        verify(r,d[d.length-1]);
        check(r.speed > prev && side*peak(r) > 0,"resistance or direction");
        prev = r.speed;
        RollForecast.Result reverse = RollForecast.solve(d,y,constant(cross.length,-side),m,t);
        check(reverse != null && Math.abs(peak(r)+peak(reverse)) < 1e-6f,"mirror");
        check(peak(RollForecast.solve(d,y,new float[cross.length],m,t)) == 0,"zero cross");
        if (m == 90 && t == 1) {
          // Reference values from deliveries/20261217-UI-v6/checks.txt.
          check(Math.abs(r.speed-speed) < .001 && Math.abs(peak(r)-bend) < .001,"v6 parity");
        }
      }
    }
    check(RollForecast.solve(d,y,cross,80,1).speed > RollForecast.solve(d,y,cross,95,1).speed,
        "quadratic drag divided by mass");
  }
  public static void main(String[] args) {
    fixture(new float[]{0,1,2,3,4,5},new float[]{0,.06f,.18f,.32f,.25f,.18f},.07f,3.507f,.482f);
    fixture(new float[]{0,2,4,6,8,10},new float[]{0,.09f,.24f,.38f,.27f,.2f},.04f,4.694f,.525f);
    fixture(new float[]{0,25,50,75,100},new float[]{0,.6f,1.8f,3.2f,1.4f},-.018f,18.912f,-2.498f);
    float[] d={0,5},y={0,0},s={0};
    RollForecast.Result flat=RollForecast.solve(d,y,s,90,1);
    verify(flat,5);
    check(peak(flat)==0,"flat course");
    double k=.5*1.2*.47*Math.PI*.03*.03/(.09*1.4),a=9.81*.12/1.4;
    double exact=Math.sqrt((.85*.85+a/k)*Math.exp(2*k*5)-a/k);
    check(Math.abs(flat.speed-exact)<1e-5,"closed form level solution");
    check(RollForecast.solve(d,new float[]{0,.1f},s,90,1).speed>flat.speed,"uphill");
    check(RollForecast.solve(d,new float[]{0,-.1f},s,90,1).speed<flat.speed,"downhill");
    float[] distance={0,.5f,1.75f,2,3.5f,5}, height={1,1,1,1,1,1};
    float[] grades={.05f,.04f,0,-.03f,-.05f};
    RollForecast.Result varied=RollForecast.solve(distance,height,grades,90,1);
    verify(varied,5);
    check(Math.abs(peak(varied)) > .001 && Math.abs(peak(varied)-peak(
        RollForecast.solve(distance,height,constant(5,.05f),90,1)))>.02,"local gradients");
    float[] below={0,-1.5f};
    check(RollForecast.solve(d,below,s,90,1)==null,"unachievable terminal speed");
    check(RollForecast.solve(d,y,new float[]{Float.NaN},90,1)==null,"missing grade");
    check(RollForecast.solve(d,new float[]{0,Float.NaN},s,90,1)==null,"missing elevation");
    check(RollForecast.solve(null,y,s,90,1)==null && RollForecast.solve(d,null,s,90,1)==null
        && RollForecast.solve(d,y,null,90,1)==null,"null input");
    check(RollForecast.solve(new float[]{1,2},y,s,90,1)==null,"nonzero start");
    check(RollForecast.solve(new float[]{0,0},y,s,90,1)==null,"zero span");
    check(RollForecast.solve(new float[]{0,-1},y,s,90,1)==null,"backwards");
    check(RollForecast.solve(new float[]{0,Float.POSITIVE_INFINITY},y,s,90,1)==null,"nonfinite");
    check(RollForecast.solve(d,y,new float[]{},90,1)==null,"empty grade");
    check(RollForecast.solve(d,new float[]{0},s,90,1)==null,"inconsistent length");
    check(RollForecast.solve(d,y,s,79,1)==null && RollForecast.solve(d,y,s,96,1)==null,"mass");
    check(RollForecast.solve(d,y,s,90,-1)==null && RollForecast.solve(d,y,s,90,3)==null,"resistance");
    System.out.println("RollForecastCheck PASS "+checks+" checks; simulated ground roll, no field validation.");
  }
}
