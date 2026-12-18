package app.playpark.parkcaddy;

import android.Manifest;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.opengl.GLSurfaceView;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import com.google.ar.core.*;

/** Camera-first ground tool, intended to be opened and closed from a scorecard. */
public final class MainActivity extends AppCompatActivity {
  private GLSurfaceView surface;
  private TerrainHudView hud;
  private GuideOverlayView guideOverlay;
  private ScanTrace scanTrace;
  private TextView status,cameraHeight,recordInfo,debugInfo,learningInfo,cloudInfo;
  private long lastPhoneLabel;
  private int lastPhoneSegment=Integer.MIN_VALUE;
  private FrameLayout controls;
  private View statusGuard,gear;
  private Button retry,firstLink;
  private LinearLayout marks,rulerActions,playNav;
  private ProfileStore profiles;
  private ReferenceDistance ruler;
  private String rulerKey="",panelScope="";
  private boolean enableLearningAfterApply;
  private CaddyPanel sheet;
  private Runnable previousPanel;
  private final androidx.activity.OnBackPressedCallback backHandler=new androidx.activity.OnBackPressedCallback(false){
    @Override public void handleOnBackPressed(){
      if(sheet!=null){if(previousPanel!=null)previousPanel.run();else dismissSheet();}
      else if(ruler!=null)finishRuler(false);
    }
  };
  private NativeCloudSync cloud;
  private boolean consentDialogVisible;
  private MeasurementRecorder recorder;
  private ArCameraRenderer renderer;
  private Session session;
  private SharedPreferences preferences;
  private MeasurementPolicy policy;
  private boolean active, askedInstall = true, permissionPending, exporting;
  private Button download;
  private ProgressBar scanBar;
  private Button putt,tee,toggle,predict;
  private LinearLayout rangeChoices;
  private int lastPutt=5,lastTee=100;
  private HeightChart chart;

  private final java.util.concurrent.atomic.AtomicReference<Runnable> latestFrame=
      new java.util.concurrent.atomic.AtomicReference<>();
  private final Runnable paintLatest=()->{
    Runnable update=latestFrame.getAndSet(null);
    if(update!=null)update.run();
  };
  private String compactGuidance="지면 확인 준비";
  private ImageButton detailToggle;
  private String appVersion="버전 확인 중";
  private long availabilityStarted;
  private long lastDetailUpdate;
  private volatile long uiEpoch;
  private final android.hardware.display.DisplayManager.DisplayListener displayListener =
      new android.hardware.display.DisplayManager.DisplayListener() {
        public void onDisplayAdded(int id) { updateDisplayRotation(); }
        public void onDisplayRemoved(int id) { updateDisplayRotation(); }
        public void onDisplayChanged(int id) { updateDisplayRotation(); }
      };
  private void updateDisplayRotation() {
    if (renderer != null && surface != null && surface.getDisplay() != null)
      renderer.rotation = surface.getDisplay().getRotation();
  }
  private String fullGuidance = "발 앞 지면을 충분히 비춘 뒤, 같은 지면을 보며 폰을 천천히 좌우로 움직이세요.";

  private final ActivityResultLauncher<String> permission = registerForActivityResult(
      new ActivityResultContracts.RequestPermission(), granted -> {
        permissionPending = false;
        if (granted) start();
        else showScan(ScanProgress.blocked("설정 → 카메라 권한 허용을 눌러 주세요"));
      });
  private final ActivityResultLauncher<String> saveData = registerForActivityResult(
      new ActivityResultContracts.CreateDocument("application/zip"), uri -> {
        if (uri == null) { finishExport(null, false); return; }
        new Thread(() -> {
          try {
            java.io.OutputStream output = getContentResolver().openOutputStream(uri, "w");
            if (output == null) throw new java.io.IOException("No output stream");
            recorder.export(output, error -> finishExport(error, true));
          } catch (Exception e) { finishExport("저장 위치를 확인하고 다시 시도하세요.", true); }
        }, "ParkCaddy-export").start();
      });

  @Override public void onCreate(Bundle state) {
    super.onCreate(state);
    preferences=getSharedPreferences("ground-v2",MODE_PRIVATE);
    profiles=new ProfileStore(this);
    getOnBackPressedDispatcher().addCallback(this,backHandler);
    policy = new MeasurementPolicy(preferences.getBoolean("strict", false));
    cloud = NativeCloudSync.get(this);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    // Keep a single camera projection. The system-bar region is painted by statusGuard.
    androidx.core.view.WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
    getWindow().setStatusBarColor(android.graphics.Color.BLACK);
    getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
    FrameLayout root = new FrameLayout(this);
    root.setBackgroundColor(android.graphics.Color.BLACK);
    setContentView(root);
    androidx.core.view.WindowInsetsControllerCompat bars = androidx.core.view.WindowCompat.getInsetsController(getWindow(), root);
    bars.setAppearanceLightStatusBars(false);
    bars.setAppearanceLightNavigationBars(false);
    String version = "unknown"; int versionCode=0;
    try { android.content.pm.PackageInfo info=getPackageManager().getPackageInfo(getPackageName(), 0);
      version=info.versionName; versionCode=info.versionCode; }
    catch (PackageManager.NameNotFoundException ignored) { }
    appVersion="v"+version+" · 빌드 "+versionCode;
    recorder = new MeasurementRecorder(new java.io.File(getFilesDir(), "measurement-recordings"),
        MeasurementRecorder.json("app_version", version, "version_code",versionCode, "device_model", android.os.Build.MODEL,
            "android_sdk", android.os.Build.VERSION.SDK_INT, "arcore_sdk", "1.48.0",
            "policy", new MeasurementRecorder.Raw(policy.metadata())), preferences.getBoolean("recording", false));
    scanTrace = new ScanTrace((type, payload) -> recorder.event(type, -1, payload));
    guideOverlay = new GuideOverlayView(this);
    surface = new GLSurfaceView(this);
    surface.setEGLContextClientVersion(2);
    hud = new TerrainHudView(this);
    hud.grid = preferences.getBoolean("grid", true);
    hud.heat = preferences.getBoolean("heat", true);
    hud.reference = preferences.getBoolean("reference", false);
    // v8 begins compact; keep later explicit accessibility choices.
    if (!preferences.getBoolean("compact_labels_v8", false))
      preferences.edit().putBoolean("large_labels",false).putBoolean("compact_labels_v8",true).apply();
    hud.largeLabels = preferences.getBoolean("large_labels", false);
    status = overlayLabel("발 앞 지면을 비춰 주세요", 13);
    status.setTypeface(null,android.graphics.Typeface.BOLD);
    status.setMaxLines(2);
    status.setGravity(Gravity.CENTER_VERTICAL);
    status.setEllipsize(android.text.TextUtils.TruncateAt.END);
    renderer = new ArCameraRenderer((scene, message, progress) -> {
      final ScanGuide.State guide = renderer.guideState;
      final long epoch = uiEpoch;
      final long frameEpoch = renderer.frameGeneration;
      final String summary=renderer.mapSummary;
      Runnable update=()->{
        if(isDestroyed()||!active||epoch!=uiEpoch||frameEpoch!=renderer.generation())return;
        hud.setScene(scene);

        showScan(progress,guide,message,summary);
        if(!summary.isEmpty()||hud.plan.aimed&&hud.plan.profile!=null&&hud.plan.profile.route!=null)guideOverlay.setGuide(null);
        long now=android.os.SystemClock.elapsedRealtime();
        if(now-lastDetailUpdate<450)return;
        lastDetailUpdate=now;
        if(recordInfo!=null&&!exporting)recordInfo.setText(recorder.status());
        if(debugInfo!=null)debugInfo.setText(renderer.debugInfo);
        if(learningInfo!=null)learningInfo.setText(DeviceLearning.summary(profiles.state()));
        if(cloudInfo!=null)cloudInfo.setText(cloud.status());
      };
      // Only one pending draw. A slow main thread cannot replay outdated scenes.
      if(latestFrame.getAndSet(update)==null)hud.postOnAnimation(paintLatest);
    });
    renderer.recorder = recorder;
    renderer.calibrationSink=profiles::saveModel;
    renderer.showReference=hud.reference;
    renderer.cloud = cloud;
    renderer.setPolicy(policy);
    if(!preferences.getBoolean("range30_v9",false))
      preferences.edit().putInt("range_m",30).putBoolean("range30_v9",true).apply();
    renderer.rangeMeters = RangePolicy.viewRange(preferences.getInt("range_m",30));
    surface.setRenderer(renderer);
    surface.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->updateDisplayRotation());
    surface.onPause();
    root.addView(surface, new FrameLayout.LayoutParams(-1, -1));
    root.addView(hud, new FrameLayout.LayoutParams(-1, -1));
    root.addView(guideOverlay, new FrameLayout.LayoutParams(-1, -1));

    statusGuard=new View(this);statusGuard.setBackgroundColor(android.graphics.Color.BLACK);
    root.addView(statusGuard,new FrameLayout.LayoutParams(-1,0,Gravity.TOP));
    controls=new FrameLayout(this);
    root.addView(controls, new FrameLayout.LayoutParams(-1, -1));
    LinearLayout top = new LinearLayout(this);
    top.setGravity(Gravity.CENTER_VERTICAL);
    ImageButton close = iconButton(R.drawable.ic_close), settings = iconButton(R.drawable.ic_settings);
    close.setContentDescription("지면 확인 닫기");
    gear=settings;
    close.setOnClickListener(v->{if(ruler!=null)finishRuler(false);else finish();});
    settings.setContentDescription("지면 확인 설정 및 실데이터 분석");
    settings.setOnClickListener(view -> showSettings());
    top.addView(close,new LinearLayout.LayoutParams(dp(48),dp(48)));
    top.setBackgroundColor(0xff022b24);top.setPadding(dp(6),dp(3),dp(6),dp(3));
    LinearLayout brand=new LinearLayout(this);brand.setGravity(Gravity.CENTER);
    ImageView logo=new ImageView(this);logo.setImageResource(R.drawable.parkcaddy_launcher_art);
    brand.addView(logo,new LinearLayout.LayoutParams(dp(36),dp(36)));
    ImageView name=new ImageView(this);name.setImageResource(R.drawable.parkcaddy_wordmark);
    name.setContentDescription("ParkCaddy");
    LinearLayout.LayoutParams titleBox=new LinearLayout.LayoutParams(dp(128),dp(27));titleBox.leftMargin=dp(7);
    brand.addView(name,titleBox);top.addView(brand,new LinearLayout.LayoutParams(0,-2,1));

    top.addView(settings, new LinearLayout.LayoutParams(dp(48), dp(48)));
    FrameLayout.LayoutParams topParams = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);

    controls.addView(top, topParams);

    LinearLayout bottom = new LinearLayout(this);
    bottom.setOrientation(LinearLayout.VERTICAL);
    bottom.setPadding(dp(12),dp(3),dp(12),dp(4));
    bottom.setBackground(round(0xf6032b23,20));

    cameraHeight=new TextView(this);
    cameraHeight.setGravity(Gravity.CENTER);
    cameraHeight.setTextSize(12);cameraHeight.setTextColor(0xffddff76);
    cameraHeight.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    cameraHeight.setBackground(round(0xff15463a,12));
    cameraHeight.setPadding(dp(4),dp(3),dp(4),dp(3));cameraHeight.setVisibility(View.GONE);
    bottom.addView(cameraHeight,new LinearLayout.LayoutParams(-1,-2));
    LinearLayout strip=new LinearLayout(this);strip.setGravity(Gravity.CENTER_VERTICAL);
    bottom.addView(strip,new LinearLayout.LayoutParams(-1,-2));
    strip.addView(status,new LinearLayout.LayoutParams(0,-2,1));
    detailToggle=iconButton(R.drawable.ic_info);detailToggle.setContentDescription("현재 단계와 표시 방법");
    strip.addView(detailToggle,new LinearLayout.LayoutParams(dp(48),dp(48)));
    detailToggle.setOnClickListener(v->showHelp());
    scanBar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
    scanBar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xFFC2FC78));
    scanBar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(0xFFB4DDD0));
    bottom.addView(scanBar,new LinearLayout.LayoutParams(-1,dp(5)));
    firstLink=modeButton("줄자로 기준거리 등록  ›");
    firstLink.setBackgroundTintList(null);firstLink.setBackground(round(0xff104c3e,16));firstLink.setTextColor(0xffe4ff86);
    firstLink.setOnClickListener(v->showRulerHelp());firstLink.setVisibility(View.GONE);
    bottom.addView(firstLink,new LinearLayout.LayoutParams(-1,dp(44)));
    addPlayControls(controls,bottom);
    mountRuler(bottom);

    showScan(ScanProgress.waiting("①  초기 보정", "발 앞 지면을 비추면 자동으로 시작합니다",0));
    FrameLayout.LayoutParams bottomParams = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
    bottomParams.setMargins(dp(3),0,dp(3),dp(2));
    controls.addView(bottom, bottomParams);
    bottom.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
      hud.bottomInset = bottom.getHeight() + controls.getPaddingBottom() + dp(20);
      guideOverlay.bottomInset = hud.bottomInset; guideOverlay.invalidate();
      hud.invalidate();
    });
    androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(controls, (view, insets) -> {
      androidx.core.graphics.Insets safe = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() | androidx.core.view.WindowInsetsCompat.Type.displayCutout());
      view.setPadding(safe.left,safe.top,safe.right,safe.bottom);
      if(statusGuard.getLayoutParams().height!=safe.top)
        statusGuard.setLayoutParams(new FrameLayout.LayoutParams(-1,safe.top,Gravity.TOP));
      hud.topInset=safe.top+dp(ruler==null?103:109);

      hud.bottomInset = bottom.getHeight() + safe.bottom + dp(20);
      guideOverlay.topInset = hud.topInset; guideOverlay.bottomInset = hud.bottomInset;
      guideOverlay.invalidate();
      hud.invalidate();
      return insets;
    });
    androidx.core.view.ViewCompat.requestApplyInsets(controls);
  }

  private void setGuidance(String message) {
    fullGuidance=message;
    showScan(ScanProgress.waiting("지면 자동 스캔",message,0));
  }
  private Button modeButton(String text){
    Button tab=new Button(this);
    tab.setText(text);tab.setTextSize(14);tab.setAllCaps(false);
    tab.setMinWidth(0);tab.setMinimumWidth(0);tab.setPadding(0,0,0,0);
    tab.setSingleLine();tab.setGravity(Gravity.CENTER);tab.setStateListAnimator(null);
    tab.setTypeface(null,android.graphics.Typeface.BOLD);
    return tab;
  }
  private void styleMode(Button tab,boolean selected){
    tab.setSelected(selected);tab.setBackgroundTintList(null);
    tab.setBackground(round(selected?0xFFDBFF43:0,22));
    tab.setTextColor(selected?0xFF102824:0xFFF6FFF5);
  }
  private void addPlayControls(FrameLayout controls, LinearLayout bottom){
    ShotPlan p=hud.plan;
    p.grams=Math.min(95,Math.max(80,preferences.getInt("v6_grams",90)));
    p.turf=Math.max(0,Math.min(2,preferences.getInt("v6_turf",1)));
    p.enabled=preferences.getBoolean("v6_enabled",true);
    LinearLayout choice=new LinearLayout(this);choice.setPadding(dp(3),dp(3),dp(3),dp(3));
    choice.setBackground(round(0xed062d28,24));
    rangeChoices=choice;
    FrameLayout.LayoutParams a=new FrameLayout.LayoutParams(-2,dp(46),Gravity.START|Gravity.TOP);
    a.setMargins(dp(10),dp(56),dp(10),0);controls.addView(choice,a);
    predict=modeButton("");
    predict.setTextSize(13);predict.setBackground(round(0xf0052c25,25));predict.setTextColor(0xfff9fff3);
    predict.setBackgroundTintList(null);predict.setContentDescription("예상선 설정 · 공 무게와 잔디 저항, 경사");
    predict.setOnClickListener(v->showForecast());
    FrameLayout.LayoutParams b=new FrameLayout.LayoutParams(dp(128),dp(46),Gravity.END|Gravity.TOP);
    b.setMargins(dp(10),dp(56),dp(10),0);controls.addView(predict,b);
    hud.enableTap((x,y)->{
      if(y<hud.topInset||y>hud.getHeight()-hud.bottomInset)return;
      if(ruler!=null){tapRuler(x/hud.getWidth(),y/hud.getHeight());return;}
      if(!p.aim(x/hud.getWidth(),y/hud.getHeight())){
        Toast.makeText(this,"초기 보정 후 전방의 깃대 밑을 눌러 주세요",Toast.LENGTH_SHORT).show();return;
      }
      refreshPlay();hud.invalidate();
    });
    chart=new HeightChart(this);chart.plan=p;
    chart.large=preferences.getBoolean("v6_graph_size",false);
    bottom.addView(chart,new LinearLayout.LayoutParams(-1,-2));
    LinearLayout nav=new LinearLayout(this);nav.setGravity(Gravity.CENTER);playNav=nav;
    bottom.addView(nav,new LinearLayout.LayoutParams(-1,dp(58)));
    putt=navButton(nav,"퍼팅",R.drawable.ic_tee);
    tee=navButton(nav,"티오프",R.drawable.ic_putt);
    toggle=navButton(nav,"예상선",R.drawable.ic_forecast);
    Button reset=navButton(nav,"초기화",R.drawable.ic_reset);
    putt.setOnClickListener(v->{if(p.span>10)selectSpan(lastPutt);});
    tee.setOnClickListener(v->{if(p.span<=10)selectSpan(lastTee);});
    toggle.setOnClickListener(v->{
      p.enabled=!p.enabled;
      preferences.edit().putBoolean("v6_enabled",p.enabled).apply();
      selectSpan(p.span);
    });
    reset.setOnClickListener(v->new AlertDialog.Builder(this)
        .setMessage("지면과 홀 방향을 다시 잡을까요? 저장한 기기 보정값은 유지됩니다.")
        .setNegativeButton("취소",null).setPositiveButton("초기화",(dialog,which)->resetMeasurement()).show());
    selectSpan(5);
  }
  private Button navButton(LinearLayout nav,String title,int icon){
    Button tab=modeButton(title);tab.setTextSize(12);tab.setBackgroundTintList(null);
    tab.setBackground(round(0,0));
    android.graphics.drawable.Drawable drawable=androidx.appcompat.content.res.AppCompatResources.getDrawable(this,icon).mutate();
    drawable.setBounds(0,0,dp(20),dp(20));
    tab.setCompoundDrawables(null,drawable,null,null);
    tab.setCompoundDrawablePadding(dp(2));nav.addView(tab,new LinearLayout.LayoutParams(0,dp(54),1));
    navStyle(tab,false);
    return tab;
  }
  private void navStyle(Button tab,boolean on){
    int color=on?0xffddff42:0xfff9fff4;
    tab.setSelected(on);tab.setTextColor(color);tab.getCompoundDrawables()[1].setTint(color);
    tab.setBackground(round(on?0x1910c389:0,13));
  }
  private void selectSpan(int span){
    ShotPlan p=hud.plan; p.change(span);
    boolean isTee=span>10;
    if(isTee)lastTee=span;else lastPutt=span;
    rangeChoices.removeAllViews();
    int width=Math.min(55,(getResources().getConfiguration().screenWidthDp-160)/(isTee?3:2));
    for(int m:isTee?new int[]{50,75,100}:new int[]{5,10}){
      Button tab=modeButton(m+" m");styleMode(tab,m==span);tab.setTextSize(width<50?11:13);
      tab.setOnClickListener(v->selectSpan(m));
      rangeChoices.addView(tab,new LinearLayout.LayoutParams(dp(Math.max(36,width)),-1));
    }
    navStyle(putt,!isTee);navStyle(tee,isTee);navStyle(toggle,p.enabled);
    toggle.setText(p.enabled?"예상선 켬":"예상선 끔");
    predict.setText(getString(R.string.plan_grams,p.grams));
    refreshPlay();hud.invalidate();
  }
  private void showPhoneHeight(TerrainMap map){
    if(map==null||map.verifying||!Float.isFinite(map.initialCameraHeight)||!Float.isFinite(map.cy)){
      cameraHeight.setVisibility(View.GONE);lastPhoneSegment=Integer.MIN_VALUE;return;
    }
    // The display is paced for legibility. The renderer still uses each live pose.
    long now=android.os.SystemClock.elapsedRealtime();
    if(now-lastPhoneLabel<180&&lastPhoneSegment==map.segment)return;
    lastPhoneLabel=now;lastPhoneSegment=map.segment;
    String label=map.cameraLabel();
    if(!label.contentEquals(cameraHeight.getText()))cameraHeight.setText(label);
    cameraHeight.setVisibility(View.VISIBLE);
  }
  private void refreshPlay(){
    if(chart==null)return;
    showPhoneHeight(hud.plan.map);
    firstLink.setVisibility(ruler==null&&active&&hud.plan.map==null&&!profiles.measured()&&compactGuidance.startsWith("①")?View.VISIBLE:View.GONE);
    if(ruler!=null){updateRuler();return;}
    chart.refresh();
    ShotPlan p=hud.plan;
    String label=compactGuidance;
    if(p.map!=null&&!p.map.verifying&&p.profile!=null){
      if(label.startsWith("①"))label="지면 기준 설정 완료";
      int cut=label.indexOf('\n');
      String first=cut<0?label:label.substring(0,cut);
      if(p.aimed||first.startsWith("현재")||first.startsWith("이전"))label=first+"\n"+p.hint();
    }
    if(hud.previewVisible()&&!p.aimed){
      if(!hud.liveVisible()){
        String action=compactGuidance.contains("좌우")?"같은 곳을 보며 폰을 좌우로 이동":
            compactGuidance.contains("지면을 화면")?"앞쪽 바닥이 보이게 기울이세요":"같은 바닥을 조금 더 비춰 주세요";
        label=(hud.grid?"점선 · 높낮이 미리보기":"높낮이 미리보기")+"\n"+action;
      }else label="실선은 확정 · 점선은 미리보기\n"+p.hint();
    }
    if(!android.text.TextUtils.equals(status.getText(),label))status.setText(label);
  }

  private SeekBar slider(LinearLayout parent,int max,int value,String description,java.util.function.IntConsumer change){
    SeekBar bar=new SeekBar(this);bar.setMax(max);bar.setProgress(value);
    bar.setContentDescription(description);bar.setMinimumHeight(dp(44));
    bar.setProgressTintList(android.content.res.ColorStateList.valueOf(0xff007858));
    bar.setThumbTintList(android.content.res.ColorStateList.valueOf(0xff007858));
    bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
      public void onProgressChanged(SeekBar b,int n,boolean user){change.accept(n);}
      public void onStartTrackingTouch(SeekBar b){}
      public void onStopTrackingTouch(SeekBar b){}
    });
    parent.addView(bar);change.accept(value);return bar;
  }
  private void showRecording(){
    openSheet("데이터 관리",this::showSettings);
    CaddyPanel b=sheet;
    b.section("이 기기에서만 보관");
    b.toggle("진단 기록 저장","테스트 후 ZIP으로 내보낼 수 있습니다",recorder.enabled,on->{
      preferences.edit().putBoolean("recording",on).apply();
      if(!on)recorder.event("recording_paused",-1,"{}");
      recorder.enabled=on;
      if(on)recorder.event("recording_resumed",-1,policy.metadata());
      if(recordInfo!=null)recordInfo.setText(recorder.status());
    });
    b.note("깊이·기기 자세·필터 결과·기종과 대기·실패 시간 등을 저장합니다. 최대 100 MiB, 진단 프레임은 초당 최대 1회입니다. 기록을 꺼도 기존 파일은 유지됩니다.");
    recordInfo=b.note(recorder.status());
    download=b.button("진단 기록 내보내기 · ZIP",true,()->{
      if(exporting)return;
      exporting=true;download.setEnabled(false);
      saveData.launch("ParkCaddy-measurements-"+new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",java.util.Locale.ROOT).format(new java.util.Date())+".zip");
    });
    download.setEnabled(!exporting);
    b.note("자동 보정은 기기 안에 별도 요약값만 보관합니다. 이 진단 기록을 켤 필요가 없습니다.");
    b.section("연구용 수치 제공  ·  선택");
    CheckBox sharing=new CheckBox(this);sharing.setText("측정 수치 자동 제공에 동의");sharing.setTextSize(16);
    sharing.setMinHeight(dp(52));sharing.setChecked(cloud.consented());sharing.setTextColor(CaddyPanel.INK);
    b.space(sharing,4);
    sharing.setOnClickListener(v->{
      if(sharing.isChecked()){sharing.setChecked(false);requestCloudConsent(()->{
        sharing.setChecked(cloud.consented());if(cloudInfo!=null)cloudInfo.setText(cloud.status());
      });}
      else cloud.setConsent(false);
      if(cloudInfo!=null)cloudInfo.setText(cloud.status());
    });
    b.note("동의하면 깊이·높이·거리·관측 품질과 기기 모델의 수치 요약을 관리자에게 자동 전송합니다. 사진·음성·GPS는 제외합니다. 동의를 끄면 전송과 대기 중인 전송을 중단합니다.");
    cloudInfo=b.note(cloud.status());
    b.button("제공한 자료 삭제 및 제공 끄기",false,()->new AlertDialog.Builder(this)
        .setMessage("이 기기에서 제공한 모든 자료를 삭제하고 제공을 끌까요? 연결되면 자동으로 다시 시도합니다. 완료 전에는 앱을 지우지 마세요.")
        .setPositiveButton("삭제 요청",(dialog,which)->{
          cloud.deleteAll();sharing.setChecked(false);if(cloudInfo!=null)cloudInfo.setText(cloud.status());
        }).setNegativeButton("취소",null).show()).setTextColor(CaddyPanel.RED);
    b.note("삭제는 이 기기에서 제공한 자료 전체에 적용됩니다. 삭제를 확인하기 전 앱을 삭제하거나 앱 데이터를 지우면 삭제 권한을 잃을 수 있습니다.");
  }
  private void showForecast(){
    openSheet("예상선  ·  "+hud.plan.span+" m",null);
    CaddyPanel b=sheet;
    ShotPlan p=hud.plan;int span=p.span;
    b.section("공 무게");
    TextView grams=b.note("");grams.setTextColor(CaddyPanel.TEAL);
    SeekBar mass=slider(b.body,15,p.grams-80,"공 무게",v->grams.setText(getString(R.string.plan_mass,v+80)));
    b.section("잔디 저항");
    int[] selected={p.turf};
    LinearLayout turf=new LinearLayout(this);turf.setBackground(round(0xffdbeae3,20));turf.setPadding(dp(4),dp(4),dp(4),dp(4));
    String[] names={"약함","보통","강함"};
    for(int i=0;i<3;i++){
      final int item=i;
      Button tab=modeButton(names[i]);styleChoice(tab,item==p.turf);
      tab.setOnClickListener(v->{
        selected[0]=item;
        for(int j=0;j<3;j++)styleChoice((Button)turf.getChildAt(j),j==item);
      });
      turf.addView(tab,new LinearLayout.LayoutParams(0,dp(46),1));
    }
    b.space(turf,10);
    b.section("경사");
    LinearLayout custom=column();custom.setPadding(0,0,0,0);
    androidx.appcompat.widget.SwitchCompat manual=b.toggle("경사 직접 입력",span>10?"먼 거리는 직접 입력해야 예상선이 나옵니다":"끄면 관측한 지면을 사용합니다",
        p.manual,yes->custom.setVisibility(yes?View.VISIBLE:View.GONE));
    TextView high=b.text("",15,CaddyPanel.INK,true);custom.addView(high);
    int scale=span>10?10:1;
    SeekBar up=slider(custom,200,100+Math.round(100*p.rise/scale),"목표 지점의 높이 차",
        v->high.setText(getString(R.string.plan_rise,span,(v-100)*scale)));
    TextView side=b.text("",15,CaddyPanel.INK,true);custom.addView(side);
    SeekBar lateral=slider(custom,200,100+Math.round(p.lateralGrade*1000),"좌우 경사",
        v->side.setText(getString(R.string.plan_side,v>100?"오른쪽 높음":v<100?"왼쪽 높음":"평지",Math.abs(v-100)/10f)));
    b.space(custom,14);custom.setVisibility(p.manual?View.VISIBLE:View.GONE);
    b.note("입력 경사는 예상선에만 사용하며 거리 변경 시 해제합니다. 측정한 높이나 보정값은 바뀌지 않습니다.");
    b.note("깃대 밑을 눌러 방향을 고정하세요. 노란 점선은 공이 지면을 구르는 예상 경로이며 비행과 바운드는 포함하지 않습니다.");
    b.footer("적용하고 예상선 켜기",()->{
      p.grams=80+mass.getProgress();p.turf=selected[0];p.manual=manual.isChecked();
      p.rise=(up.getProgress()-100)*scale*.01f;p.lateralGrade=(lateral.getProgress()-100)*.001f;
      p.enabled=true;preferences.edit().putInt("v6_turf",p.turf).putInt("v6_grams",p.grams).putBoolean("v6_enabled",true).apply();
      dismissSheet();selectSpan(p.span);
    });
  }

  private void mountRuler(LinearLayout bottom){
    marks=new LinearLayout(this);marks.setGravity(Gravity.CENTER);marks.setBackground(round(0xf2022b24,24));
    marks.setPadding(dp(4),dp(4),dp(4),dp(4));
    for(String title:new String[]{"시작","1 m","3 m","5 m"}){
      TextView t=overlayLabel(title,14);t.setTypeface(null,android.graphics.Typeface.BOLD);t.setGravity(Gravity.CENTER);
      marks.addView(t,new LinearLayout.LayoutParams(0,-1,1));
    }
    FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-1,dp(46),Gravity.TOP);
    lp.setMargins(dp(16),dp(60),dp(16),0);controls.addView(marks,lp);
    rulerActions=new LinearLayout(this);rulerActions.setPadding(0,dp(6),0,dp(5));
    Button cancel=modeButton("등록 취소");retry=modeButton("표식 다시 잡기");
    styleMode(cancel,false);styleMode(retry,true);
    rulerActions.addView(cancel,new LinearLayout.LayoutParams(0,dp(48),1));
    rulerActions.addView(retry,new LinearLayout.LayoutParams(0,dp(48),1.4f));
    bottom.addView(rulerActions);
    cancel.setOnClickListener(v->finishRuler(false));
    retry.setOnClickListener(v->{
      if(ruler==null)return;
      if(ruler.complete()){showResult();return;}
      if(hud.plan.map==null||hud.plan.map.verifying){beginRuler();return;}
      ruler.retry();updateRuler();
    });
    marks.setVisibility(View.GONE);rulerActions.setVisibility(View.GONE);
  }
  private void rulerMode(boolean on){
    for(View control:new View[]{rangeChoices,predict,playNav,detailToggle})control.setVisibility(on?View.GONE:View.VISIBLE);
    gear.setVisibility(on?View.INVISIBLE:View.VISIBLE);
    marks.setVisibility(on?View.VISIBLE:View.GONE);rulerActions.setVisibility(on?View.VISIBLE:View.GONE);
    status.setMaxLines(on?3:2);chart.setVisibility(View.GONE);
    renderer.registeringDistance=on;
    hud.ruler=on?ruler:null;hud.setContentDescription(on?"표식이 닿는 바닥을 누르세요":"방향을 고정하려면 깃대 아래를 누르세요");
    hud.topInset=controls.getPaddingTop()+dp(on?109:103);guideOverlay.topInset=hud.topInset;
    backHandler.setEnabled(on);
  }
  private void beginRuler(){
    dismissSheet();
    ruler=new ReferenceDistance();rulerKey=profiles.key();
    rulerMode(true);guideOverlay.setGuide(null);renderer.rangeMeters=6;
    synchronized(renderer){profiles.apply(renderer,true);}
    resetMeasurement();updateRuler();
  }
  private void updateRuler(){
    if(ruler==null)return;
    TerrainMap m=hud.plan.map;
    boolean ready=m!=null&&!m.verifying;
    if(!ruler.complete())ruler.observe(m);
    int index=!ready?0:ruler.complete()?4:ruler.target()==1?1:ruler.target()==3?2:3;
    for(int i=0;i<4;i++){
      TextView t=(TextView)marks.getChildAt(i);
      if(t.getTag()!=null&&t.getTag().equals(index))continue;
      t.setTag(index);
      t.setBackground(round(i==index?CaddyPanel.LIME:0,20));t.setShadowLayer(0,0,0,0);
      t.setTextColor(i==index?CaddyPanel.INK:i<index?0xff86dabe:0xfffbfff9);
    }
    String text=compactGuidance;
    if(ready){
      guideOverlay.setGuide(null);
      String title=ruler.complete()?"거리 확인 완료":ruler.confirming()?ruler.target()+" m 표식 재확인":
          ruler.collecting()?ruler.target()+" m 주변 확인 중":"줄자로 잰 "+ruler.target()+" m";
      text=title+"\n"+ruler.hint();
      scanBar.setIndeterminate(false);scanBar.setMax(ReferenceDistance.REQUIRED);
      scanBar.setProgress(ruler.count());scanBar.setVisibility(ruler.collecting()?View.VISIBLE:View.GONE);
    }
    String again=ruler.complete()?"결과 보기":ready?"표식 다시 잡기":"지면 다시 잡기";
    if(!again.contentEquals(retry.getText()))retry.setText(again);
    if(!text.contentEquals(status.getText()))status.setText(text);
    status.setContentDescription(text);hud.invalidate();
  }
  private void tapRuler(float u,float v){
    TerrainMap m=hud.plan.map;
    if(ruler==null||ruler.complete()||m==null||m.verifying||ruler.collecting())return;
    float[] inv=new float[16],xyz=new float[4];
    if(!android.opengl.Matrix.invertM(inv,0,m.matrix,0))return;
    android.opengl.Matrix.multiplyMV(xyz,0,inv,0,new float[]{2*u-1,1-2*v,0,1},0);
    if(!(xyz[3]>0))return;
    ruler.tap(m,xyz[0]/xyz[3]-m.cx,xyz[1]/xyz[3]-m.cy,xyz[2]/xyz[3]-m.cz);
    updateRuler();if(ruler.complete())showResult();
  }
  private void showResult(){
    if(ruler==null||!ruler.complete())return;
    openSheet("거리 확인 결과",null);
    CaddyPanel b=sheet;
    previousPanel=this::dismissSheet;
    b.hero("5 m 표식으로 별도 확인",ruler.passed()?"확인을 마쳤습니다":"다시 확인해 주세요",ruler.hint());
    b.section("거리 비교");
    b.comparison("표식","현재","적용 후",true);
    for(int distance:new int[]{1,3,5}){
      float raw=ruler.measured(distance);
      String current=String.format(java.util.Locale.KOREA,"%.2f m",raw*profiles.scale());
      String next=ruler.passed()?String.format(java.util.Locale.KOREA,"%.2f m",raw*ruler.factor()):"적용 보류";
      b.comparison(distance+" m",current,next,false);
    }
    b.note(ruler.passed()?"거리와 높이를 같은 비율로 조정합니다. 측정한 경사도는 그대로입니다.":"기존 보정값을 유지합니다. 줄자의 시작점과 표식 위치를 확인하세요.");
    enableLearningAfterApply=profiles.learn();
    if(ruler.passed()){
      b.section("추가 선택");
      b.toggle("각도 오차 자동 보정","이후 측정에서 반복되는 높이 차이를 이 기기에서만 학습합니다",enableLearningAfterApply,on->enableLearningAfterApply=on);
    }
    if(ruler.passed()&&profiles.factor()!=ruler.factor()&&profiles.measured())
      b.note("새 배율을 적용하면 이전 거리 등록을 대체합니다. 새 배율에 맞는 각도 보정을 다시 학습합니다.");
    b.button("다시 측정",false,this::beginRuler);
    b.button("저장하지 않고 종료",false,()->finishRuler(false));
    if(ruler.passed())b.footer("이 기기에 적용",()->finishRuler(true));
  }
  private void finishRuler(boolean apply){
    if(ruler==null)return;
    boolean save=apply&&ruler.passed()&&profiles.connected()&&profiles.key().equals(rulerKey);
    dismissSheet();renderer.rangeMeters=RangePolicy.viewRange(preferences.getInt("range_m",30));
    synchronized(renderer){
      if(save){profiles.saveDistance(ruler);profiles.setLearning(enableLearningAfterApply);}
      profiles.apply(renderer,false);
    }
    ruler=null;rulerMode(false);resetMeasurement();
    if(save)Toast.makeText(this,"저장 완료 · 발 앞 지면을 다시 비추세요",Toast.LENGTH_LONG).show();
    else if(apply)Toast.makeText(this,"카메라 연결을 확인해 주세요. 기존 값을 유지합니다.",Toast.LENGTH_LONG).show();
  }

  private void showScan(ScanProgress progress){showScan(progress,null,"","");}
  private void showScan(ScanProgress progress, ScanGuide.State guide,String reason,String summary) {
    if(guideOverlay!=null)guideOverlay.setGuide(hud.previewVisible()||!summary.isEmpty()?null:guide);
    if(scanTrace != null && recorder != null) scanTrace.update(
        guide == null ? "SYSTEM_"+progress.stage.name() : guide.phase.name(),
        guide == null ? progress.stage.name().toLowerCase(java.util.Locale.ROOT) : guide.reason,
        guide != null && guide.phase == ScanGuide.Phase.SHOWING,
        android.os.SystemClock.elapsedRealtime(), recorder.enabled);
    String title=guide==null?progress.title:guide.title;
    String detail=guide==null?progress.detail:guide.detail;
    String text=title+"\n"+detail;
    if(!reason.isEmpty()&&!text.contains(reason))text+="\n"+reason;
    if(guide==null||progress.stage==ScanProgress.Stage.BLOCKED){

      compactGuidance=progress.stage==ScanProgress.Stage.BLOCKED?progress.detail:title+"\n"+detail;
    }else if(progress.stage==ScanProgress.Stage.HELP){
      compactGuidance=progress.title+"\n"+progress.detail;
    }else if(guide.phase==ScanGuide.Phase.RECOVERY){
      compactGuidance=title+"\n방금 보던 지면을 비춰 주세요";
    }else if(guide.showToes){
      compactGuidance=progress.stage==ScanProgress.Stage.REFERENCE?
          "①  지면 맞추기  ·  "+(progress.maximum>0?progress.value+" / "+progress.maximum:"안정성 확인 중")+"\n같은 바닥을 유지하세요 · 발은 안 보여도 돼요":
          "①  발 앞의 빈 바닥을 비추세요\n"+(reason.isEmpty()?"무늬가 있는 곳으로 천천히 이동":reason.contains("\n")?reason.substring(reason.indexOf("\n")+1):reason);

    }else if(!summary.isEmpty()){
      compactGuidance=summary;
    }else if(guide.action==ScanGuide.Action.TILT_UP||guide.action==ScanGuide.Action.TILT_DOWN){
      compactGuidance="②  "+title+"\n앞쪽 지면을 화면 중앙에 두세요";
    }else if(guide.action==ScanGuide.Action.TRANSLATE){
      compactGuidance="②  폰을 좌우로 10–20 cm\n같은 곳을 보면서 옮기세요";
    }else{
      compactGuidance="②  "+title+"\n"+progress.detail;
    }
    fullGuidance=text;
    refreshPlay();
    status.setContentDescription(status.getText()+"\n"+text);

    if(scanBar==null||ruler!=null&&hud.plan.map!=null&&!hud.plan.map.verifying)return;
    if(progress.stage==ScanProgress.Stage.SHOWING){
      scanBar.setVisibility(android.view.View.GONE);return;
    }
    scanBar.setVisibility(progress.indeterminate||progress.maximum>0?android.view.View.VISIBLE:android.view.View.GONE);
    scanBar.setIndeterminate(progress.indeterminate);
    if(!progress.indeterminate&&progress.maximum>0){scanBar.setMax(progress.maximum);scanBar.setProgress(progress.value);}
    scanBar.setContentDescription(progress.title+" · "+progress.detail);
  }
  private void openSheet(String title,Runnable back){
    dismissSheet();
    sheet=new CaddyPanel(this,title,back,this::dismissSheet);
    previousPanel=back;
    sheet.setElevation(dp(10));controls.addView(sheet,new FrameLayout.LayoutParams(-1,-1));
    sheet.requestFocus();backHandler.setEnabled(true);
    panelScope=profiles.key();
  }
  private void dismissSheet(){
    if(sheet!=null)controls.removeView(sheet);
    sheet=null;previousPanel=null;
    recordInfo=cloudInfo=debugInfo=learningInfo=null;
    if(renderer!=null)renderer.inspectFloor=false;
    backHandler.setEnabled(ruler!=null);
  }
  private void showSettings(){
    openSheet("설정",null);
    CaddyPanel b=sheet;
    b.hero("내 기기   ·   "+profiles.name(),"거리 보정   "+profiles.description(),
        "높이 자동 보정  "+profiles.learningStatus());
    if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED){
      b.action(R.drawable.ic_pc_camera,"카메라 권한 허용","지면을 보려면 카메라가 필요합니다",()->{
        dismissSheet();startActivity(new android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,android.net.Uri.parse("package:"+getPackageName())));
      });
    }
    b.section("측정 환경");
    b.action(R.drawable.ic_pc_ruler,"기기 보정","줄자로 거리 맞추기 · 각도 오차 학습",this::showCalibration);
    b.action(R.drawable.ic_pc_screen,"화면 표시","격자 · 색상 · 숫자 크기",this::showDisplay);
    b.section("도움말과 관리");
    b.action(R.drawable.ic_info,"측정 방법","발 앞 지면부터 홀 방향까지",this::showHelp);
    b.action(R.drawable.ic_pc_data,"데이터 관리","기기 기록 · 내보내기 · 제공 동의",this::showRecording);
    b.action(R.drawable.ic_pc_pulse,"고급 진단","센서 범위 · 관측 필터 · 실시간 수치",this::showDebug);
    b.note("목표 거리는 카메라 화면에서 고르세요. 공 무게와 잔디 상태는 오른쪽 위 ‘예상’에서 바꿀 수 있습니다.");
    b.note("ParkCaddy   "+appVersion).setTextIsSelectable(true);
  }
  private void showCalibration(){
    openSheet("기기 보정",this::showSettings);
    CaddyPanel b=sheet;
    b.hero("이 기기에만 저장",profiles.name(),profiles.connected()?
        "현재 카메라와 화면에 맞춰 따로 보관합니다.":profiles.ready()?"마지막 카메라의 보정값입니다.":"카메라가 연결되면 이 기기의 보정을 시작할 수 있습니다.");
    if(!profiles.connected())b.action(R.drawable.ic_pc_camera,"카메라 연결 확인","권한 및 AR 지원 확인",()->{
      dismissSheet();
      if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)showSettings();else start();
    });
    b.section("거리  ·  "+profiles.description());
    b.note("평지에서 1·3·5 m를 한 번 등록하면 다음에도 적용됩니다.");
    if(profiles.measured()){
      b.note(profiles.comparison()).setTextColor(CaddyPanel.TEAL);
      b.toggle("등록한 거리 보정 사용","끄면 기본 배율로 측정합니다",profiles.useScale(),on->{
        if(!sameScope())return;
        synchronized(renderer){profiles.setDistance(on);profiles.apply(renderer,false);}
        resetAfterCalibration();showCalibration();
      });
    }
    b.action(R.drawable.ic_pc_ruler,profiles.measured()?"거리 다시 맞추기":"기준거리 등록","줄자와 표식 준비 방법",this::showRulerHelp);
    b.learningSection("높이  ·  "+profiles.learningStatus());
    b.toggle("각도 오차 자동 보정","같은 곳을 여러 각도로 본 차이를 학습합니다",profiles.learn(),on->{
      if(!sameScope())return;
      synchronized(renderer){profiles.setLearning(on);profiles.apply(renderer,false);}
      resetAfterCalibration();showCalibration();
    }).setEnabled(profiles.ready());
    if(profiles.learn()){
      learningInfo=b.note(DeviceLearning.summary(profiles.state()));
      learningInfo.setTextColor(CaddyPanel.TEAL);
      b.note("가까운 지면이 겹쳐 보이게 폰을 천천히 들었다 내리세요. 12쌍으로 학습하고 다음 6쌍에서 차이가 줄 때만 적용합니다.");
    }
    b.note("보정을 바꾸면 지면을 다시 잡습니다. 학습을 꺼도 기존 결과는 남습니다. 진단 기록과 서버 제공은 별도 선택입니다.");
    b.section("보정값 관리");
    b.note("측정 화면의 ‘초기화’는 지면과 홀 방향만 다시 잡습니다. 저장한 기기 보정은 유지됩니다.");
    if(profiles.measured()||profiles.learn()||!profiles.state().isEmpty()){
      b.button("현재 카메라의 보정값 지우기",false,()->new AlertDialog.Builder(this)
          .setTitle("현재 화면의 보정값을 지울까요?")
          .setMessage("현재 카메라와 화면의 거리 등록값과 학습 결과를 지우고 자동 보정을 끕니다. 진단 기록과 제공 동의는 그대로입니다.")
          .setNegativeButton("취소",null).setPositiveButton("지우기",(dialog,which)->{
            if(!sameScope())return;
            synchronized(renderer){profiles.clear();profiles.apply(renderer,false);}
            resetAfterCalibration();showCalibration();
          }).show()).setTextColor(CaddyPanel.RED);
    }
  }
  private boolean sameScope(){
    if(profiles.ready()&&profiles.key().equals(panelScope))return true;
    showCalibration();return false;
  }
  private void resetAfterCalibration(){
    if(active)resetMeasurement();
    else{hud.plan.clear();hud.setScene(new TerrainHudView.Scene(java.util.Collections.emptyList()));}
  }
  private void showRulerHelp(){
    openSheet("기준거리 등록",this::showCalibration);
    CaddyPanel b=sheet;
    b.hero("줄자와 표식 3개","평평한 바닥 5 m를 준비하세요","문턱이나 경사가 없는 곳에 줄자를 펴고, 얇은 테이프로 바닥에 표시하세요.");
    b.meterStrip();
    b.section("01   시작 위치");
    b.note("휴대폰 카메라 바로 아래가 0 m입니다. 카메라를 0 m 위에 들고 발 앞 지면을 비추세요. 발이 화면에 보일 필요는 없습니다.");
    b.section("02   표식 두 번 누르기");
    b.note("표식 주위를 비춰 흰 점이 충분히 생기면 표식의 바닥을 누르세요. 폰을 옆으로 10~20 cm 옮기고 안내가 뜨면 같은 표식을 한 번 더 누르세요.");
    b.section("03   결과 확인");
    b.note("1 m와 3 m로 거리를 맞춘 뒤 5 m에서 따로 확인합니다. 결과를 보고 직접 적용하세요. 확인이 안 되면 기존 값을 유지합니다.");
    b.note("시작하면 현재 지면과 홀 방향을 지우고 0 m부터 다시 잡습니다. 보정 중에는 높이 학습이 잠시 멈춥니다.");
    if(profiles.connected()&&active)b.footer("거리 등록 시작",this::beginRuler);
    else b.footer("카메라 연결 확인",()->{dismissSheet();if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)showSettings();else start();});
  }
  private void showDisplay(){
    openSheet("화면 표시",this::showSettings);
    CaddyPanel b=sheet;
    b.section("지면에 그리기");
    b.toggle("격자","노란 실선은 확정, 노란 점선은 미리보기",hud.grid,on->{
      preferences.edit().putBoolean("grid",on).apply();hud.grid=on;hud.invalidate();
    });
    b.toggle("높낮이 색상","낮은 쪽은 파랑, 높은 쪽은 주황",hud.heat,on->{
      preferences.edit().putBoolean("heat",on).apply();hud.heat=on;hud.invalidate();
    });
    b.toggle("바닥 안내점","처음 인식한 평면 안에 작은 회색 점 표시",hud.reference,on->{
      preferences.edit().putBoolean("reference",on).apply();renderer.showReference=on;hud.reference=on;
      hud.resetLabels();hud.invalidate();
    });
    b.note("격자를 켜면 처음 인식한 바닥 안에서 3 m 이내에만 안내점이 보입니다. 회색 점과 ‘평면’ 거리선은 높이를 측정한 결과가 아닙니다.");
    b.section("글자 크기");
    b.toggle("격자 숫자 크게","거리와 높이",hud.largeLabels,on->{
      preferences.edit().putBoolean("large_labels",on).apply();hud.largeLabels=on;hud.resetLabels();hud.invalidate();
    });
    b.toggle("그래프 숫자 크게","하단 전방 높이",chart.large,on->{
      chart.large=on;preferences.edit().putBoolean("v6_graph_size",on).apply();chart.refresh();
    });
  }
  private void showHelp(){
    openSheet("측정 방법",sheet!=null?this::showSettings:null);
    CaddyPanel b=sheet;
    b.hero("지금 할 일",compactGuidance,fullGuidance.equals(compactGuidance)?"":fullGuidance);
    b.section("01   발 앞 지면 맞추기");
    b.note("무늬가 보이는 평평한 바닥을 비추면 처음 높이를 0 cm로 잡습니다. 같은 면을 최소 12회, 1.5초 이상 확인합니다. 신발 그림은 구도를 돕는 표시입니다.");
    b.note("폰 높이는 처음 잡은 지면이 0 cm일 때 카메라의 높이입니다. 처음 100 cm에서 지금 120 cm라면 +20은 폰을 올린 높이입니다. 기기 위치와 기울기는 지면 계산에 매번 반영됩니다.");
    b.section("02   지면 읽기");
    b.note("휴대폰을 기울여 전방을 비춘 뒤 같은 지점을 보면서 휴대폰 자체를 좌우로 10~20 cm 옮기세요. 발끝이 사라져도 정상입니다. 각도만 바꾸는 동작과 다릅니다.");
    b.note("노란 점선은 높낮이 미리보기입니다. 관측이 안정된 곳부터 노란 실선과 숫자가 나타납니다. 푸른 점선은 최대 10분 전 기록입니다. 깊이로 가림이 확인된 곳은 격자가 잠시 사라질 수 있습니다.");
    b.note("퍼팅에서 중앙과 비교할 수 없는 곳에는 색을 칠하지 않습니다. 청록은 높이 차가 작은 곳입니다. 측정값이 없는 곳은 비워 둡니다.");
    b.note("퍼팅의 파랑과 주황은 같은 거리의 중앙 대비 좌우 높이입니다. 그래프와 거리 옆 높이, 티오프 색상은 출발 지면 기준입니다. 1 cm는 표시 단위입니다.");
    b.section("03   홀 방향 잡기");
    b.note("목표 거리를 고르고 깃대 아래를 누르면 방향이 고정됩니다. 거리 변경 후 다시 누르세요. ‘평면’은 출발점과 높이가 같다고 가정한 거리선입니다.");
    b.note("오른쪽 위 ‘예상’에서 공 무게와 잔디 저항을 설정합니다. 노란 점선은 지면을 구르는 예상 경로입니다. 30 m 밖이나 관측이 부족한 구간은 경사를 직접 입력해야 합니다.");
    b.section("두 가지 보정");
    b.note("발 앞 0 cm는 측정할 때마다 자동으로 잡습니다. 줄자로 하는 거리 등록과 각도 오차 학습은 설정에서 선택할 수 있습니다.");
  }
  private void showDebug(){
    openSheet("고급 진단",this::showSettings);
    CaddyPanel b=sheet;
    b.section("센서가 처리할 최대 거리");
    b.note("목표 거리와 별개입니다. 작게 설정하면 그 너머는 측정하지 않습니다. 기본은 30 m이며 실제로 관측 가능한 거리는 더 짧을 수 있습니다.");
    LinearLayout ranges=new LinearLayout(this);ranges.setBackground(round(0xffdde9e3,18));ranges.setPadding(dp(3),dp(4),dp(3),dp(4));
    for(int m:new int[]{3,6,15,30}){
      Button tab=modeButton(m+" m");styleChoice(tab,renderer.rangeMeters==m);
      tab.setOnClickListener(v->{
        renderer.rangeMeters=m;preferences.edit().putInt("range_m",m).apply();hud.resetLabels();
        recorder.event("view_range_changed",-1,MeasurementRecorder.json("range_m",m,"reference_reset",false,"elapsed_ms",android.os.SystemClock.elapsedRealtime()));
        showDebug();
      });ranges.addView(tab,new LinearLayout.LayoutParams(0,dp(46),1));
    }
    b.space(ranges,10);
    b.toggle("엄격한 관측 필터","켜면 더 까다롭게 판단하고 지면을 다시 잡습니다",policy.strict,on->{
      preferences.edit().putBoolean("strict",on).apply();policy=new MeasurementPolicy(on);
      renderer.setPolicy(policy);resetAfterCalibration();
    });
    b.section("센서 상태");
    renderer.inspectFloor=true;
    b.note("평평한 바닥에서만 ‘격자와 기준면 차이’를 확인하세요. 양수는 격자가 기준면보다 높다는 뜻입니다. 실제 경사나 물체도 차이로 나타날 수 있습니다.");
    debugInfo=b.note(renderer.debugInfo);debugInfo.setTextIsSelectable(true);debugInfo.setTextSize(13);
    b.section("높이와 거리 계산");
    b.note("새 깊이로 지면의 입체 위치를 구해 중력 방향을 맞춥니다. 검증한 배율로 거리와 높이를 함께 조정합니다. 가까운 같은 지점이 여러 각도에서 확인되면 반복되는 높이 편차를 제한해 보정합니다.");
    b.note("같은 위치에서 7회 이상, 1.2초 이상, 폰 이동폭 8 cm 이상이 필요합니다. 안정된 주변 지점이 9개 이상일 때 경사를 계산합니다. 관측 횟수는 정확도 확률이 아닙니다.");
  }
  private void styleChoice(Button tab,boolean selected){
    tab.setSelected(selected);tab.setBackgroundTintList(null);tab.setBackground(round(selected?CaddyPanel.TEAL:0,15));
    tab.setTextColor(selected?0xffffffff:CaddyPanel.INK);
  }

  private void requestCloudConsent(Runnable completed) {
    if(consentDialogVisible)return;
    consentDialogVisible=true;
    AlertDialog dialog=new AlertDialog.Builder(this).setTitle("측정 수치를 개선 연구에 제공할까요?")
        .setMessage("동의하면 실제 깊이·높낮이·거리·관측 품질과 기기 모델의 수치 요약을 측정 중 자동 전송합니다. 사진·영상·음성·GPS 위치는 전송하지 않습니다.\n\n자료는 관리자만 분석하며 개별 전송 조작이나 목록은 없습니다. 거절해도 측정 기능은 동일합니다. 설정 → 데이터 관리에서 동의를 철회하거나 이 기기에서 제공한 자료를 삭제할 수 있습니다.")
        .setNegativeButton("제공 안 함",(view,which)->{cloud.setConsent(false);if(completed!=null)completed.run();})
        .setPositiveButton("동의하고 계속",(view,which)->{cloud.setConsent(true);if(completed!=null)completed.run();})
        .create();
    dialog.setOnCancelListener(view->{cloud.setConsent(false);if(completed!=null)completed.run();});
    dialog.setOnDismissListener(view->consentDialogVisible=false);
    dialog.show();
  }

  private void resetMeasurement() {
    uiEpoch++;
    hud.plan.clear();
    if(scanTrace != null) scanTrace.finish("reset_requested",
        android.os.SystemClock.elapsedRealtime(), recorder.enabled);
    renderer.requestReset(); hud.resetLabels();
    hud.setScene(new TerrainHudView.Scene(new java.util.ArrayList<>()));
    setGuidance("발 앞 지면을 충분히 비춰 주세요");
    if(!active&&session!=null&&getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))start();

  }
  private void finishExport(String error, boolean showResult) {
    runOnUiThread(() -> {
      exporting = false;
      if (download != null) download.setEnabled(true);
      if (!isDestroyed() && showResult) new AlertDialog.Builder(this).setTitle(error == null ? "저장 완료" : "저장 실패")
          .setMessage(error == null ? "선택한 위치에 ZIP을 저장했습니다. 폰 내부 원본도 유지됩니다." : error + " 불완전한 파일은 사용하지 마세요.")
          .setPositiveButton("확인", null).show();
    });
  }
  private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }
  private android.graphics.drawable.GradientDrawable round(int color, int radius) {
    android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
    shape.setColor(color); shape.setCornerRadius(dp(radius)); return shape;
  }
  private TextView label(String text, int size) { TextView view = new TextView(this); view.setText(text); view.setTextSize(size); view.setTextColor(0xFF243D40); view.setPadding(0, dp(5), 0, dp(5)); return view; }
  private TextView overlayLabel(String text, int size) {
    TextView view = label(text, size); view.setTextColor(android.graphics.Color.WHITE);
    view.setShadowLayer(dp(3), 0, dp(1), 0xD0000000); return view;
  }
  private LinearLayout column() { LinearLayout view = new LinearLayout(this); view.setOrientation(LinearLayout.VERTICAL); view.setPadding(dp(20), dp(8), dp(20), dp(16)); return view; }

  private ImageButton iconButton(int resource) {
    ImageButton view=new ImageButton(this);view.setImageResource(resource);
    view.setScaleType(ImageView.ScaleType.CENTER_INSIDE);view.setPadding(dp(12),dp(12),dp(12),dp(12));
    android.graphics.drawable.GradientDrawable normal=round(0xDE092526,24);
    normal.setStroke(dp(1),0x4479B5A4);
    view.setBackground(new android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(0x556FE0BB),normal,null));
    return view;
  }

  @Override protected void onResume() {
    super.onResume();
    android.hardware.display.DisplayManager displays=getSystemService(android.hardware.display.DisplayManager.class);
    if(displays!=null)displays.registerDisplayListener(displayListener,new android.os.Handler(getMainLooper()));
    updateDisplayRotation();
    if(cloud!=null)cloud.foreground(true); start();
  }
  private void start() {
    if (active || surface == null) return;
    if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
      if (!permissionPending && !preferences.getBoolean("camera_permission_asked",false)) {
        preferences.edit().putBoolean("camera_permission_asked",true).apply();
        permissionPending = true; permission.launch(Manifest.permission.CAMERA);
      } else if(!permissionPending)showScan(ScanProgress.blocked("설정 → 카메라 권한 허용을 눌러 주세요"));
      return;
    }
    try {
      if (session == null) {
        ArCoreApk.Availability availability = ArCoreApk.getInstance().checkAvailability(this);
        if (availability.isTransient()) {
          long now=android.os.SystemClock.elapsedRealtime();if(availabilityStarted==0)availabilityStarted=now;
          showScan(ScanProgress.waiting("기기 지원 확인 중","연결을 확인해 주세요 · AR 지원 확인 후 자동 시작합니다",now-availabilityStarted));
          status.postDelayed(() -> { if (!isFinishing() && !isDestroyed() && getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) start(); }, 500);
          return;
        }
        if (!availability.isSupported()) { showScan(ScanProgress.blocked("ARCore 깊이 지원 기기에서 열어 주세요 · 이 폰에는 측정값을 표시하지 않습니다")); return; }
        if (ArCoreApk.getInstance().requestInstall(this, askedInstall) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) { askedInstall = false; return; }
        Session candidate = new Session(this);
        if (!candidate.isDepthModeSupported(Config.DepthMode.AUTOMATIC)) { candidate.close(); showScan(ScanProgress.blocked("이 폰은 깊이를 지원하지 않습니다 · ARCore Depth 지원 기기를 사용해 주세요")); return; }
        Config config = new Config(candidate); config.setDepthMode(Config.DepthMode.AUTOMATIC); config.setFocusMode(Config.FocusMode.AUTO); config.setPlaneFindingMode(Config.PlaneFindingMode.HORIZONTAL);
        candidate.configure(config); session = candidate;
        CameraConfig configUsed=session.getCameraConfig();
        android.util.Size textureSize=configUsed.getTextureSize();
        synchronized(renderer){
          profiles.bind(configUsed.getCameraId(),textureSize.getWidth(),textureSize.getHeight());
          profiles.apply(renderer,ruler!=null);
        }
        if(sheet!=null&&!panelScope.equals(profiles.key()))showSettings();
      }
      session.resume(); renderer.requestResume(); renderer.session = session; renderer.rotation = getWindowManager().getDefaultDisplay().getRotation(); surface.onResume(); active = true;
      if(!cloud.decided())requestCloudConsent(null);
    } catch (Exception error) { android.util.Log.e("ParkCaddy", "Start", error); showScan(ScanProgress.blocked("다른 카메라 앱을 닫은 뒤 앱을 다시 열어 주세요 · "+error.getClass().getSimpleName())); }
  }
  @Override protected void onPause() {
    android.hardware.display.DisplayManager displays=getSystemService(android.hardware.display.DisplayManager.class);
    if(displays!=null)displays.unregisterDisplayListener(displayListener);
    uiEpoch++;
    latestFrame.set(null);
    if(chart!=null)chart.setVisibility(android.view.View.GONE);
    if(ruler!=null&&!ruler.complete())ruler.reset();
    long now = android.os.SystemClock.elapsedRealtime();
    if(scanTrace != null && recorder != null) scanTrace.finish("paused", now, recorder.enabled);
    if(renderer != null) renderer.requestPause(now);
    showPhoneHeight(null);
    if(guideOverlay != null) guideOverlay.setGuide(null);
    if(hud != null) hud.setScene(new TerrainHudView.Scene(new java.util.ArrayList<>()));
    if(cloud != null) cloud.foreground(false);
    if(surface != null) surface.onPause();
    if(session != null) session.pause();
    active = false; super.onPause();
  }
  @Override protected void onDestroy() { if (renderer != null) renderer.session = null; if (recorder != null) recorder.close(); if (session != null) session.close(); super.onDestroy(); }
}
