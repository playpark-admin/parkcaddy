package app.playpark.parkcaddy;

import java.util.Arrays;

/**
 * Bounded, time-based repeatability filter. NOT a calibrated accuracy bound.
 * Keeps actual observations, not interpolated data. Both the full window and
 * recent observations must pass the original noise gates. A long motion history
 * therefore cannot conceal a recent height change.
 */
final class StableHeight {
  static final int MIN_SAMPLES = 7;
  static final long MIN_DURATION_MS = 1200, WINDOW_MS = 5000;
  static final float MIN_BASELINE_M = .08f, MAX_MAD_M = .025f;
  private static final int CAPACITY = 64, RECENT = 9;
  private final float[] heights = new float[CAPACITY], xs = new float[CAPACITY],
      ys = new float[CAPACITY], zs = new float[CAPACITY];
  private final long[] times = new long[CAPACITY];
  // The farthest later partner for each start index survives FIFO expiry unchanged.
  // Updating one row per new sample keeps the exact pairwise baseline in linear time.
  private final float[] furthestSquared = new float[CAPACITY], scratch = new float[CAPACITY];
  private final Stats recent = new Stats(), all = new Stats();
  private int size;
  private long lastInput = -1;
  float y, scatter, lastBaseline;
  long seen, lastObservation;
  boolean published, uncertain;
  private boolean requiresRevalidation;
  String decision = "insufficient_samples";

  int observationCount() { return size; }
  long observationDurationMs() {
    return size == 0 ? 0 : Math.max(0, lastInput - times[0]);
  }

  boolean observe(float h, long now, float x, float vertical, float z) {
    return observe(h, now, x, vertical, z, true);
  }

  void reset() {
    size = 0;
    lastInput = -1;
    seen = lastObservation = 0;
    y = scatter = lastBaseline = 0;
    published = uncertain = requiresRevalidation = false;
    decision = "insufficient_samples";
  }

  boolean observe(float h, long now, float x, float vertical, float z, boolean allowPublish) {
    if (!Float.isFinite(h) || !Float.isFinite(x) || !Float.isFinite(vertical)
        || !Float.isFinite(z) || now < 0 || now <= lastInput) return false;
    // Expired data is never used to fulfil the time or translation gate.
    int expired = 0;
    while (expired < size && now - times[expired] > WINDOW_MS) expired++;
    removePrefix(Math.max(expired, size == CAPACITY ? 1 : 0));
    if (size == 0 && published) {
      // Keep the previous accepted height for contradiction checking, but do not
      // permit it to become valid again without a new complete observation window.
      requiresRevalidation = true;
    }
    lastInput = lastObservation = now;
    heights[size] = h; xs[size] = x; ys[size] = vertical; zs[size] = z;
    times[size++] = now;
    lastBaseline = baseline();
    if (size < MIN_SAMPLES) { decision = "insufficient_samples"; return false; }

    stats(Math.max(0, size - RECENT), size, recent);
    // Test recent disagreement before the whole-window median can mask it.
    if (published && Math.abs(recent.median - y) > .06f) {
      decision = "disagreement";
      uncertain = true;
      return false;
    }
    if (observationDurationMs() < MIN_DURATION_MS) {
      decision = "insufficient_duration"; return false;
    }
    if (lastBaseline < MIN_BASELINE_M) {
      decision = "translation_required"; return false;
    }
    if (size > RECENT) stats(0, size, all);
    Stats window = size > RECENT ? all : recent;
    if (!window.stable() || !recent.stable()
        || Math.abs(window.median - recent.median) > .06f) {
      decision = "unstable_height"; return false;
    }
    // One new contradictory sample must not refresh a stale accepted value.
    if (Math.abs(h - recent.median) > .06f) {
      decision = "recent_outlier"; return false;
    }
    if (!allowPublish) {
      decision = "reference_pending"; return false;
    }
    decision = "accepted";
    y = published && !requiresRevalidation ? y + .08f * (recent.median - y) : recent.median;
    scatter = Math.max(window.mad, recent.mad);
    published = true; requiresRevalidation = false; uncertain = false; seen = now;
    return true;
  }

  private void removePrefix(int expired) {
    if (expired == 0) return;
    size -= expired;
    if (size == 0) return;
    System.arraycopy(heights, expired, heights, 0, size);
    System.arraycopy(xs, expired, xs, 0, size);
    System.arraycopy(ys, expired, ys, 0, size);
    System.arraycopy(zs, expired, zs, 0, size);
    System.arraycopy(times, expired, times, 0, size);
    System.arraycopy(furthestSquared, expired, furthestSquared, 0, size);
  }
  private float baseline() {
    float squared = 0;
    int i = size - 1;
    furthestSquared[i] = 0;
    for (int j = 0; j < i; j++) {
      float dx = xs[i] - xs[j], dy = ys[i] - ys[j], dz = zs[i] - zs[j];
      furthestSquared[j] = Math.max(furthestSquared[j], dx * dx + dy * dy + dz * dz);
      squared = Math.max(squared, furthestSquared[j]);
    }
    return (float) Math.sqrt(squared);
  }
  private void stats(int from, int to, Stats target) {
    int length = to - from;
    System.arraycopy(heights, from, scratch, 0, length);
    Arrays.sort(scratch, 0, length);
    target.median = scratch[length / 2];
    target.trimmedRange = scratch[length - 2] - scratch[1];
    for (int i = 0; i < length; i++) scratch[i] = Math.abs(scratch[i] - target.median);
    Arrays.sort(scratch, 0, length);
    target.mad = scratch[length / 2];
  }
  private static final class Stats {
    float median, mad, trimmedRange;
    boolean stable() { return mad <= MAX_MAD_M && trimmedRange <= .08f; }
  }
  boolean valid() { return published && !uncertain && !requiresRevalidation; }
  float deadband(float distance) { return Math.max(.05f, 3 * scatter + .005f * distance); }
}
