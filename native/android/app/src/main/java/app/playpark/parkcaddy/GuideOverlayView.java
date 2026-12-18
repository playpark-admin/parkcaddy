package app.playpark.parkcaddy;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;

/** Screen-space instruction graphics, never presented as reconstructed terrain. */
final class GuideOverlayView extends View {
  private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Path path = new Path();
  private final RectF rect = new RectF();
  private final DashPathEffect dashed = new DashPathEffect(new float[]{10, 9}, 0);
  private ScanGuide.State state;
  int topInset, bottomInset;

  GuideOverlayView(Context context) {
    super(context);
    setClickable(false); setFocusable(false);
    // The adjacent status TextView exposes the same instruction to TalkBack.
    setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
  }
  void setGuide(ScanGuide.State value) {
    if(state==value)return;
    boolean redraw=value==null||state==null||state.action!=value.action||state.progress!=value.progress||state.showToes!=value.showToes;
    state=value;if(redraw)invalidate();
  }
  private float dp(float value) { return value * getResources().getDisplayMetrics().density; }
  private void stroke(int color, float width) {
    paint.setStyle(Paint.Style.STROKE); paint.setColor(color);
    paint.setStrokeWidth(dp(width)); paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeJoin(Paint.Join.ROUND); paint.setPathEffect(null);
    paint.setShadowLayer(dp(2), 0, 0, 0xFF102A27);
  }
  @Override protected void onDraw(Canvas canvas) {
    super.onDraw(canvas);
    ScanGuide.State s = state;
    if (s == null || getWidth() <= 0 || s.action == ScanGuide.Action.NONE) return;
    float left = dp(24), right = getWidth() - dp(24);
    float top = Math.max(topInset, dp(72)) + dp(12);
    float bottom = getHeight() - bottomInset - dp(12);
    if (right <= left || bottom - top < dp(70)) return;
    float cx = (left + right) / 2, cy = top + (bottom - top) * .46f;
    float radius = Math.min(dp(42), (right - left) * .16f);
    // Screen-space framing only. After lock, the existing scan guidance owns the view.
    if (s.showToes) {
      drawCalibration(canvas, cx, top, bottom, right - left, s);
      return;
    }
    if (s.action == ScanGuide.Action.TILT_UP || s.action == ScanGuide.Action.TILT_DOWN) {
      boolean up = s.action == ScanGuide.Action.TILT_UP;
      float sign = up ? -1 : 1;
      float y0 = cy - sign * radius, y1 = cy + sign * radius;
      stroke(0xFF90E7FA, 5);
      path.reset(); path.moveTo(cx - radius * .7f, y0);
      path.cubicTo(cx + radius, y0, cx + radius, y1, cx + radius * .25f, y1);
      canvas.drawPath(path, paint);
      arrowHead(canvas, cx + radius * .25f, y1, -.4f, sign, dp(15));
      drawPhone(canvas, cx - radius, cy, up ? -22 : 22);
    } else if (s.action == ScanGuide.Action.TRANSLATE) {
      float span = Math.min((right - left) * .35f, dp(100));
      stroke(0xFF90E7FA, 4);
      canvas.drawLine(cx - span, cy, cx + span, cy, paint);
      arrowHead(canvas, cx - span, cy, -1, 0, dp(15));
      arrowHead(canvas, cx + span, cy, 1, 0, dp(15));
      drawPhone(canvas, cx, cy - dp(42), 0);
      // Filled length is measured camera baseline, not an animation/countdown.
      stroke(0x667B9895, 5);
      float barY = cy + dp(38);
      canvas.drawLine(cx - span, barY, cx + span, barY, paint);
      stroke(0xFF7CF0D0, 5);
      canvas.drawLine(cx - span, barY, cx - span + 2 * span * s.progress, barY, paint);
    } else if (s.action == ScanGuide.Action.REOBSERVE) {
      stroke(0xFFFFD28A, 3); paint.setPathEffect(dashed);
      rect.set(cx - radius * 1.6f, cy - radius, cx + radius * 1.6f, cy + radius);
      canvas.drawRoundRect(rect, dp(12), dp(12), paint); paint.setPathEffect(null);
      canvas.drawLine(cx, cy - dp(15), cx, cy + dp(4), paint);
      canvas.drawPoint(cx, cy + dp(15), paint);
    } else if (s.action == ScanGuide.Action.WAIT) {
      stroke(0xFF8AC8B9, 3);
      for (int i = -1; i <= 1; i++) canvas.drawCircle(cx + dp(i * 18), cy, dp(4), paint);
    }
  }
  private static final int SPRUCE = 0xFF022B24;
  private static final int LIME = 0xFFDFFF42;
  private static final int WHITE = 0xFFF8FFFC;

  // The calibration group uses local coordinates. Shrink it as a unit when
  // large type, window insets or a short viewport leave limited camera space.
  private void drawCalibration(Canvas canvas, float cx, float top, float bottom,
      float width, ScanGuide.State guide) {
    float scale = Math.min(dp(1), Math.min(width / 224f, (bottom - top) / 248f));
    float height = (bottom - top) / scale;
    canvas.save();
    canvas.translate(cx, top);
    canvas.scale(scale, scale);
    paint.clearShadowLayer();
    paint.setPathEffect(null);
    paint.setStrokeCap(Paint.Cap.ROUND);
    paint.setStrokeJoin(Paint.Join.ROUND);

    float targetY = Math.min(height * .42f, height - 182);
    canvas.save();
    canvas.translate(0, targetY);
    // Open corners keep the ground texture visible. The dark keyline stays
    // legible on light paving without a backing panel across the camera.
    path.rewind();
    for (int sx = -1; sx <= 1; sx += 2) {
      for (int sy = -1; sy <= 1; sy += 2) {
        path.moveTo(sx * 59, sy * 52);
        path.lineTo(sx * 73, sy * 52);
        path.quadTo(sx * 87, sy * 52, sx * 87, sy * 38);
        path.lineTo(sx * 87, sy * 26);
      }
    }
    outline(0xB0022B24, 6);
    canvas.drawPath(path, paint);
    outline(LIME, 3);
    canvas.drawPath(path, paint);

    // The arc follows admitted reference observations, with no time animation.
    boolean observing = guide.phase == ScanGuide.Phase.BASELINE;
    outline(0xC0022B24, 6);
    canvas.drawCircle(0, 0, 19, paint);
    outline(0xA2FFFFFF, 1.5f);
    canvas.drawCircle(0, 0, 19, paint);
    if (observing && guide.progress > 0) {
      rect.set(-19, -19, 19, 19);
      outline(LIME, 3.5f);
      canvas.drawArc(rect, -90, guide.progress * 360, false, paint);
    }
    fill(SPRUCE);
    canvas.drawCircle(0, 0, 5, paint);
    fill(observing ? LIME : WHITE);
    canvas.drawCircle(0, 0, 3.2f, paint);
    canvas.restore();

    // These optional cues never participate in camera or foot detection.
    drawShoe(canvas, -56, height - 8, false);
    drawShoe(canvas, 56, height - 8, true);
    canvas.restore();
  }

  private void fill(int color) {
    paint.setStyle(Paint.Style.FILL);
    paint.setColor(color);
  }

  private void outline(int color, float width) {
    paint.setStyle(Paint.Style.STROKE);
    paint.setStrokeWidth(width);
    paint.setColor(color);
  }

  private void drawShoe(Canvas canvas, float x, float y, boolean mirror) {
    canvas.save();
    canvas.translate(x, y);
    if (mirror) canvas.scale(-1, 1);
    canvas.rotate(-8);
    canvas.translate(0, -94);

    // Slightly asymmetric toe box and a double outsole around the upper.
    path.rewind();
    path.moveTo(-24, 93);
    path.cubicTo(-23, 74, -32, 58, -30, 40);
    path.cubicTo(-28, 18, -14, 1, 4, 1);
    path.cubicTo(21, 1, 29, 17, 29, 39);
    path.cubicTo(29, 60, 22, 72, 24, 93);
    path.quadTo(0, 98, -24, 93);
    path.close();
    outline(0xDB022B24, 6);
    canvas.drawPath(path, paint);
    outline(WHITE, 3);
    canvas.drawPath(path, paint);
    fill(0xFF8BB6A9);
    canvas.drawPath(path, paint);
    canvas.save();
    canvas.scale(.91f, .94f, 0, 46);
    fill(0xF4F6FFFB);
    canvas.drawPath(path, paint);
    canvas.restore();

    path.rewind();
    path.moveTo(-26, 38);
    path.cubicTo(-13, 28, 10, 25, 26, 32);
    outline(0xFF71A092, 1.4f);
    canvas.drawPath(path, paint);
    fill(0xFF749F93);
    for (int row = 0; row < 2; row++) {
      for (int col = -1; col <= 1; col++) {
        canvas.drawCircle(2 + col * 6, 18 + row * 6 - col, 1.25f, paint);
      }
    }
    // Contrasting side panels, recessed tongue and three pairs of eyelets.
    for (int side = -1; side <= 1; side += 2) {
      path.rewind();
      path.moveTo(side * 25, 45);
      path.lineTo(side * 13, 58);
      path.lineTo(side * 13, 85);
      path.lineTo(side * 20, 72);
      path.close();
      fill(0xFF69A494);
      canvas.drawPath(path, paint);
    }
    rect.set(-15, 45, 15, 93);
    fill(SPRUCE);
    canvas.drawRoundRect(rect, 8, 8, paint);
    outline(WHITE, 2.4f);
    for (int n = 0; n < 3; n++) {
      float ly = 53 + 10 * n;
      canvas.drawLine(-11, ly, 11, ly + 7, paint);
      canvas.drawLine(11, ly, -11, ly + 7, paint);
    }
    outline(LIME, 3);
    canvas.drawLine(-6, 87, 6, 87, paint);
    canvas.restore();
  }
  private void drawPhone(Canvas canvas, float cx, float cy, float degrees) {
    canvas.save(); canvas.rotate(degrees, cx, cy);
    stroke(0xFFEAF7F1, 2.5f);
    rect.set(cx - dp(11), cy - dp(21), cx + dp(11), cy + dp(21));
    canvas.drawRoundRect(rect, dp(4), dp(4), paint);
    canvas.drawLine(cx - dp(3), cy + dp(15), cx + dp(3), cy + dp(15), paint);
    canvas.restore();
  }
  private void arrowHead(Canvas canvas, float x, float y, float dx, float dy, float length) {
    float norm = (float) Math.hypot(dx, dy); dx /= norm; dy /= norm;
    canvas.drawLine(x, y, x - dx * length + dy * length * .55f,
        y - dy * length - dx * length * .55f, paint);
    canvas.drawLine(x, y, x - dx * length - dy * length * .55f,
        y - dy * length + dx * length * .55f, paint);
  }
}
