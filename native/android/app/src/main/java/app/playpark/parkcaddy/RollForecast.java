package app.playpark.parkcaddy;

/**
 * Inverse ground-roll model for the flag-centred v6 preview. No camera tracking,
 * airborne flight, bounce or capture model. The caller supplies a complete,
 * validated profile along the intended line; missing observations must stay NaN.
 */
final class RollForecast {
  static final class Result {
    final float[] lateral, forward; // right of line and along line, metres
    final float speed;             // initial rolling speed, m/s
    private Result(int count, double speed) {
      lateral = new float[count];
      forward = new float[count];
      this.speed = (float)speed;
    }
  }

  // Preview assumptions from rolling.js. These values require field calibration.
  private static final double[] RESISTANCE = {.095, .12, .16};
  private static final double INERTIA = 1.4; // 1 + I/(m*r*r) for a solid sphere
  private static final double DRAG = .5 * 1.20 * .47 * Math.PI * (.03 * .03) / INERTIA;
  private final double mu, drag, arrival;
  private final Segment[] segments;
  private int steps;
  private double delta;

  private static final class Segment {
    final double start, length, grade, cross, g;
    final int divisions;
    Segment(double start, double end, double rise, double cross, int divisions) {
      this.start = start;
      length = end - start;
      grade = rise / length;
      this.cross = cross;
      g = 9.81 / (INERTIA * Math.sqrt(1 + grade * grade + cross * cross));
      this.divisions = divisions;
    }
  }

  private RollForecast(int count, int grams, int turf, double distance) {
    segments = new Segment[count];
    mu = RESISTANCE[turf];
    // Gravity and normal-force rolling loss cancel mass. Air drag does not.
    drag = DRAG / (.001 * grams);
    // Forward component at the hole, interpolated between v6's example distances.
    arrival = distance <= 5 ? .85 : distance <= 10 ? .85 + (distance - 5) * .03
        : 1 + Math.min(90, distance - 10) * (1.1 / 90);
  }

  /**
   * distanceM starts at zero and strictly increases. heightsM is relative to
   * any single datum. crossGrades has one value per interval, in m/m, positive
   * for right side high. turf = 0/1/2 for weak/normal/strong rolling resistance.
   * Returns null for unknown inputs, excessive slopes or a failed forward check.
   */
  static Result solve(float[] distanceM, float[] heightsM, float[] crossGrades,
                      int grams, int turf) {
    if (distanceM == null || heightsM == null || crossGrades == null
        || distanceM.length < 2 || distanceM.length > 1025 || distanceM[0] != 0
        || heightsM.length != distanceM.length || crossGrades.length != distanceM.length - 1
        || grams < 80 || grams > 95 || turf < 0 || turf >= RESISTANCE.length) return null;
    int n = crossGrades.length;
    double length = distanceM[n];
    if (!(length > 0) || !Double.isFinite(length)) return null;
    RollForecast model = new RollForecast(n, grams, turf, length);
    // Bound cost on dense profiles while retaining v6's 90 reverse steps per
    // segment for its four- and five-segment, evenly spaced examples.
    int budget = 90 * Math.min(5, n);
    for (int i = 0; i < n; i++) {
      double span = (double)distanceM[i + 1] - distanceM[i];
      double rise = (double)heightsM[i + 1] - heightsM[i];
      double side = crossGrades[i];
      if (!Double.isFinite(span) || span <= 0 || !Double.isFinite(rise) || !Double.isFinite(side)
          || Math.abs(rise) > .5 * span || Math.abs(side) > .5) return null;
      int divisions = Math.max(2, (int)Math.ceil(budget * span / length));
      model.segments[i] = new Segment(distanceM[i], distanceM[i + 1], rise, side, divisions);
      model.steps += divisions;
      if (model.delta == 0 && side != 0) model.delta = Math.copySign(.0001, side);
    }
    return model.shoot();
  }

  // Distance along the target line is the integration variable. The state
  // is lateral offset x, dx/distance p, and squared forward velocity w.
  private static final class State {
    double x, p, w;
    State(double p, double w) {this.p = p; this.w = w;}
    boolean valid() {
      return Double.isFinite(x) && Math.abs(p) <= 8 && Double.isFinite(w) && w > .0001;
    }
  }
  private static final class Rate {double x, p, w;}
  private final Rate a = new Rate(), b = new Rate(), c = new Rate(), d = new Rate();

  private boolean rate(Segment s, double p, double w, Rate r) {
    if (!(w > .0001) || !Double.isFinite(w) || !(Math.abs(p) <= 8)) return false;
    double k = Math.sqrt(1 + p*p);
    r.x = p;
    r.p = s.g * (p*s.grade - s.cross) / w;
    r.w = -2 * (s.g * (s.grade + mu/k) + drag*w*k);
    return true;
  }

  private boolean step(Segment s, State v, double h) {
    double half = h*.5;
    if (!rate(s, v.p, v.w, a)
        || !rate(s, v.p+a.p*half, v.w+a.w*half, b)
        || !rate(s, v.p+b.p*half, v.w+b.w*half, c)
        || !rate(s, v.p+c.p*h, v.w+c.w*h, d)) return false;
    v.x += h*(a.x + 2*b.x + 2*c.x + d.x)/6;
    v.p += h*(a.p + 2*b.p + 2*c.p + d.p)/6;
    v.w += h*(a.w + 2*b.w + 2*c.w + d.w)/6;
    return v.valid();
  }

  private State backwards(double endTangent) {
    State v = new State(endTangent, arrival*arrival);
    for (int i = segments.length-1; i >= 0; i--) {
      Segment s = segments[i];
      double h = -s.length/s.divisions;
      for (int j = 0; j < s.divisions; j++) if (!step(s, v, h)) return null;
    }
    return v;
  }

  private Result shoot() {
    double tangent = 0;
    State seed = backwards(tangent);
    for (int i = 0; i < 16 && seed != null && Math.abs(seed.x) > 1e-9; i++) {
      State trial = backwards(tangent + delta);
      if (trial == null || Math.abs(trial.x - seed.x) < 1e-10) return null;
      tangent -= delta*seed.x/(trial.x - seed.x);
      seed = backwards(tangent);
    }
    if (seed == null || Math.abs(seed.x) > 1e-5) return null;
    double speed = Math.sqrt(seed.w*(1 + seed.p*seed.p));
    if (!Float.isFinite((float)speed)) return null;
    // Independently start at the player and integrate towards the pin using
    // half steps. No extension, forced endpoint or bridging missing values.
    State v = new State(seed.p, seed.w);
    Result path = new Result(2*steps + 1, speed);
    int index = 0;
    for (Segment s : segments) {
      double h = s.length/(2*s.divisions);
      for (int j = 1; j <= 2*s.divisions; j++) {
        if (!step(s, v, h)) return null;
        float forward = (float)(s.start + j*h);
        if (!(forward > path.forward[index]) || !Float.isFinite((float)v.x)) return null;
        index++;
        path.forward[index] = forward;
        path.lateral[index] = (float)v.x;
      }
    }
    if (Math.abs(v.x) > .005 || Math.abs(Math.sqrt(v.w) - arrival) > .005) return null;
    return path;
  }
}
