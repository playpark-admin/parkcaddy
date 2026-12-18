package app.playpark.parkcaddy;
import android.opengl.*;
import android.util.Log;
import com.google.ar.core.*;
import java.nio.*;
import java.util.*;
final class ArCameraRenderer implements GLSurfaceView.Renderer {
 interface Listener {void update(TerrainHudView.Scene scene,String message,ScanProgress progress);}
 private final Listener listener;
 private final EarlyRelief relief=new EarlyRelief();
 private final GroundOcclusion foreground=new GroundOcclusion();
 private long startCreatedAt=-1,firstScanAt=-1,lockedAt=-1,previewAt=-1,stableAt=-1;
 private float initialCameraHeight=Float.NaN;
 volatile boolean registeringDistance;
 private Session boundSession;
 private int geometryWidth=-1,geometryHeight=-1,geometryRotation=-1,positionLoc,uvLoc,samplerLoc;
 private final ScanGuide scanGuide = new ScanGuide();
 volatile ScanGuide.State guideState;
 private float guideRoll=Float.NaN;
 private long lastProjectionCheck;
 private float projectionErrorPx=Float.NaN;
 private final ReferenceRefinement refinement=new ReferenceRefinement();
 private long lastRefinementFrame;
 volatile String rangeStatus="";
 volatile String mapSummary="";
 private int farRawPixels,farConfidencePixels,farFrameCells;
 private boolean guideCameraTracking;
 private float guideDownDegrees = Float.NaN, guideBaseline;
 private int forwardObservedCells;
 private volatile boolean uiPaused, resumeRequested;
 private volatile long uiGeneration;
 volatile long frameGeneration;
 long generation() { return uiGeneration; }
 void requestReset() { uiGeneration++; resetRequested = true; }
 private volatile long pausedAt = -1;
 private float[] lastTrackedMapPosition;
 void requestPause(long now) { uiPaused = true; uiGeneration++; pausedAt = now; }
 void requestResume() { if (pausedAt >= 0) resumeRequested = true; uiPaused = false; }

 volatile NativeCloudSync cloud; private final String cloudSession=UUID.randomUUID().toString();
 volatile MeasurementRecorder recorder;private int segment;private long lastTelemetry,lastStatusRecord;private String lastRecordedStatus="";
 volatile Session session; volatile int rotation; volatile boolean resetRequested; volatile int rangeMeters=30;
 private int width,height,texture,program; private Anchor anchor;
 private MeasurementPolicy policy=new MeasurementPolicy(false),pendingPolicy;
 volatile String debugInfo="AR 세션 준비 중 · 아직 관측된 깊이 없음";
 volatile String referenceInfo="기준 높이: 지면 인식 대기\n카메라 높이: 아직 관측값 없음";
 private int depthWidth,depthHeight,confidencePassed,confidenceRejected,usablePixels,frameRejected;
 private long lastDepthAt,lastDebug,lastUsableDepthAt,scanWaitSince;
 private int validDepthFrames;private boolean trackingInterrupted;private String scanWaitPhase="";
 private long mapInterruptionAt=-1;
 private boolean referenceVerifying;
 private String datumNotice="";
 private String depthStatus="아직 관측된 깊이 없음";
 private float depthFx,depthFy,cameraMapX,cameraMapY,cameraMapZ,meanDepthMeters;
 synchronized void setPolicy(MeasurementPolicy value){pendingPolicy=value;}
 private synchronized MeasurementPolicy takePolicy(){MeasurementPolicy value=pendingPolicy;pendingPolicy=null;return value;}
 private final HashMap<Integer,Cell> cells=new HashMap<>();
 private final float[] model=new float[16], mapToClip=new float[16];
 private long lastScene,lastEmptyScene;
 private boolean emptyScene;
 volatile boolean showReference,inspectFloor;
 private final float[] floorGaps=new float[625];
 private void clearStart(){ startCreatedAt=-1;if(startAnchor!=null){startAnchor.detach();startAnchor=null;} }
 private boolean live(Cell c,long now){
   return OverlayGeometry.live(referenceVerifying,c.estimate.valid(),c.estimate.uncertain||c.cache.disputed,
       c.estimate.seen,lastUsableDepthAt,now);
 }
 private long lastSample,lastFrame,lastDepth,lastReferenceFrame;
 private String referenceMessage="바닥 찾는 중 · 사물 사이로 바닥이 보이게 비춰 주세요";
 private Plane referencePlane; private final ReferenceWindow reference=new ReferenceWindow();
 private Anchor startAnchor;
 private static final float[] REFERENCE_ROWS={.8f,.65f,.5f},REFERENCE_COLS={.5f,.3f,.7f};
 private final float[] vp=new float[16],view=new float[16],projection=new float[16];
 private final FloatBuffer quad=floats(new float[]{-1,-1,1,-1,-1,1,1,1}),uv=floats(new float[8]);
 interface CalibrationSink {void save(String profile,String serialized);}
 volatile CalibrationSink calibrationSink;
 private static final class Calibration {
   final String profile,state;
   final boolean learning;
   final float scale;
   Calibration(boolean enabled,float value,String id,String saved,boolean train){
     profile=id==null?"":id;state=saved==null?"":saved;
     scale=DeviceLearning.distanceScale(enabled,value);
     learning=train&&!profile.isEmpty();
   }
 }
 private volatile Calibration pendingCalibration;
 private String calibrationProfile="",calibrationState="";
 private float metricScale=1;
 private boolean learningEnabled;
 private DeviceLearning learning=new DeviceLearning(1);
 synchronized void setDeviceCalibration(boolean enabled,float scale,String profile,String serialized,boolean learn){
   pendingCalibration=new Calibration(enabled,scale,profile,serialized,learn);
 }
 private synchronized void applyCalibration(){
   Calibration c=pendingCalibration;pendingCalibration=null;
   if(c==null)return;
   if(c.profile.equals(calibrationProfile)&&c.scale==metricScale&&c.learning==learningEnabled
       &&c.state.equals(calibrationState))return;
   calibrationProfile=c.profile;metricScale=c.scale;learningEnabled=c.learning;
   calibrationState=c.state;learning=DeviceLearning.load(c.state,c.scale);
   resetRequested=true;
 }
 private synchronized void saveLearning(){
   CalibrationSink sink=calibrationSink;
   if(pendingCalibration!=null||!learningEnabled||sink==null)return;
   String saved=learning.serialize();
   try{sink.save(calibrationProfile,saved);calibrationState=saved;}
   catch(RuntimeException failure){Log.w("ParkCaddy","Local calibration unavailable",failure);}
 }
 // Camera and depth enter metric grid space together. ARCore anchors remain in AR units.
 private Pose cameraInMap(Pose origin,Pose camera){
   Pose p=origin.inverse().compose(camera);
   if(metricScale==1)return p;
   float[] t=p.getTranslation();DeviceLearning.toMetric(t,metricScale);
   return new Pose(t,p.getRotationQuaternion());
 }
 private boolean validHeight(float h){
   return h>=.4f&&h<=2.3f&&h*metricScale>=.4f&&h*metricScale<=2.3f;
 }
 private final AngleAlignment aligner=new AngleAlignment();
 private Pose mapPose(){
   Pose p=anchor.getPose();
   return new Pose(p.getTranslation(),AngleAlignment.uprightRotation(p.getRotationQuaternion()));
 }
 static final class Cell extends CellObservation {
   final int x,z;
   float viewX,viewY,viewZ;
   float lastRawHeight=Float.NaN; long lastRawAt=-1;
   Cell(int x,int z){this.x=x;this.z=z;}
   boolean changedView(float[] v){
     return viewX*v[0]+viewY*v[1]+viewZ*v[2]<.99756f; // approximately 4 degrees
   }
   void rememberView(float[] v){viewX=v[0];viewY=v[1];viewZ=v[2];}
 }
 ArCameraRenderer(Listener l){listener=l;}
 private static FloatBuffer floats(float[] a){FloatBuffer b=ByteBuffer.allocateDirect(a.length*4).order(ByteOrder.nativeOrder()).asFloatBuffer();b.put(a).rewind();return b;}
 public void onSurfaceCreated(javax.microedition.khronos.opengles.GL10 gl,javax.microedition.khronos.egl.EGLConfig c){
 int[] t=new int[1];GLES20.glGenTextures(1,t,0);texture=t[0];GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,texture);
 for(int p:new int[]{GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_TEXTURE_MAG_FILTER})GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,p,GLES20.GL_LINEAR);
 for(int p:new int[]{GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_TEXTURE_WRAP_T})GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,p,GLES20.GL_CLAMP_TO_EDGE);
 program=GLES20.glCreateProgram();
 GLES20.glAttachShader(program,shader(GLES20.GL_VERTEX_SHADER,"attribute vec2 p; attribute vec2 uv; varying vec2 v; void main(){gl_Position=vec4(p,0.,1.);v=uv;}"));
 GLES20.glAttachShader(program,shader(GLES20.GL_FRAGMENT_SHADER,"#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 v; uniform samplerExternalOES tex; void main(){gl_FragColor=texture2D(tex,v);}"));
 boundSession=null;
 GLES20.glLinkProgram(program);int[] ok=new int[1];GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,ok,0);if(ok[0]==0)throw new IllegalStateException(GLES20.glGetProgramInfoLog(program));
 positionLoc=GLES20.glGetAttribLocation(program,"p");uvLoc=GLES20.glGetAttribLocation(program,"uv");
 samplerLoc=GLES20.glGetUniformLocation(program,"tex");
 }
 private static int shader(int type,String source){int s=GLES20.glCreateShader(type);GLES20.glShaderSource(s,source);GLES20.glCompileShader(s);int[] ok=new int[1];GLES20.glGetShaderiv(s,GLES20.GL_COMPILE_STATUS,ok,0);if(ok[0]==0)throw new IllegalStateException(GLES20.glGetShaderInfoLog(s));return s;}
 public void onSurfaceChanged(javax.microedition.khronos.opengles.GL10 gl,int w,int h){width=w;height=h;GLES20.glViewport(0,0,w,h);}
 public void onDrawFrame(javax.microedition.khronos.opengles.GL10 gl){
 GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);Session s=session;if(s==null||width==0||uiPaused)return;
 frameGeneration = uiGeneration;
 try{
 if(pendingCalibration!=null)applyCalibration();
 MeasurementPolicy changed=takePolicy();
 if(changed!=null){policy=changed;resetRequested=true;}
 if(resetRequested){resetState(android.os.SystemClock.elapsedRealtime(), "requested");resetRequested=false;}
 guideCameraTracking = false; guideDownDegrees = Float.NaN; guideRoll=Float.NaN;
 forwardObservedCells = 0; guideBaseline = 0;
 if(firstScanAt<0)firstScanAt=android.os.SystemClock.elapsedRealtime();
 int displayRotation=rotation;
 if(s!=boundSession||resumeRequested){
   s.setCameraTextureName(texture);boundSession=s;geometryWidth=-1;
 }
 if(geometryRotation!=displayRotation||geometryWidth!=width||geometryHeight!=height){
   foreground.clear();
   s.setDisplayGeometry(displayRotation,width,height);
   geometryRotation=displayRotation;geometryWidth=width;geometryHeight=height;
 }
 Frame f=s.update();drawCamera(f);
 guideCameraTracking = f.getCamera().getTrackingState() == TrackingState.TRACKING;
 if (guideCameraTracking) {
   f.getCamera().getViewMatrix(view,0);
   guideRoll=RangeOverlay.roll(view[4],view[5]);
   float[] forward = f.getCamera().getPose().rotateVector(new float[]{0, 0, -1});
   guideDownDegrees = ScanGuide.downwardDegrees(forward[0], forward[1], forward[2]);
   checkResume(f, android.os.SystemClock.elapsedRealtime());
 }
 if(f.getCamera().getTrackingState()!=TrackingState.TRACKING){invalidateTracking();reference.clear();clearStart();
   String reason=TrackingGuide.tracking(f.getCamera().getTrackingFailureReason().name());
   if(cells.values().stream().anyMatch(c->c.cache.present))reason="추적 대기 · 이전 스캔 보관\n"+reason;
   empty(reason);return;}
 if(anchor==null)lock(f);
 if(anchor==null){long at=android.os.SystemClock.elapsedRealtime();empty(referenceMessage,referenceMessage.contains("기준 높이 조건")?ScanProgress.blocked("폰을 지면에서 0.4–2.3 m 높이로 들고 발 앞을 비춰 주세요"):ScanProgress.reference(reference.observationCount(at),waitElapsed("reference",at)));return;}
 if(anchor.getTrackingState()!=TrackingState.TRACKING){invalidateTracking();empty("기준점 추적 대기 · 이전 스캔 보관\n원래 지면을 다시 비추세요. 복구 조건을 확인한 뒤 저장 지형을 복원합니다.");return;}
 long now=android.os.SystemClock.elapsedRealtime();
 if(mapInterruptionAt>=0)restoreInterruptedMap(f,now);
 if(!refineReference(f,now))return;
 Pose pose=mapPose();
 Pose localCamera=cameraInMap(pose,f.getCamera().getPose());
 lastTrackedMapPosition = localCamera.getTranslation();
 DeviceLearning.toMetric(lastTrackedMapPosition,Math.max(1,1/metricScale));
 cameraMapX=localCamera.tx();cameraMapY=localCamera.ty();cameraMapZ=localCamera.tz();
 if(trackingInterrupted){trackingInterrupted=false;scanWaitPhase="";}
 // Freeze this camera transform before examining raw pixels for visual occlusion.
 f.getCamera().getProjectionMatrix(projection,0,.1f,250);Matrix.multiplyMM(vp,0,projection,0,view,0);
 pose.toMatrix(model,0);DeviceLearning.inverseBasis(model,metricScale);
 Matrix.multiplyMM(mapToClip,0,vp,0,model,0);
 // Never count reprojected Raw Depth timestamps twice. Drawing has an independent budget.
 if(now-lastSample>=75&&f.getTimestamp()!=lastFrame){
   long previousDepth=lastDepth;sample(f,now,localCamera,pose);
   if(previousDepth!=lastDepth)lastSample=now;
   lastFrame=f.getTimestamp();
 }
 if(!emptyScene&&now-lastScene<60)return;
 lastScene=now;emptyScene=false;
 checkProjection(f,now);
 ArrayList<TerrainHudView.Node> nodes=new ArrayList<>();
 int measured=0,farMeasured=0,savedCount=0,disputed=0,previews=0;
 boolean ruler=registeringDistance;
 TerrainMap snapshot=new TerrainMap(mapToClip,cameraMapX,cameraMapY,cameraMapZ,referenceVerifying,segment);
 snapshot.initialCameraHeight=initialCameraHeight;
 snapshot.depthTimestamp=lastDepth;snapshot.scale=metricScale;
 int range=rangeMeters;
 for(Cell c:cells.values()){
   if(!OverlayGeometry.visible(c.x,c.z,range))continue;
   boolean fresh=live(c,now), saved=!fresh&&c.cache.usable(now);
   boolean conflict=c.cache.disputed||c.estimate.uncertain;
   boolean pending=ScanProgress.fresh(c.estimate.lastObservation,now);
   if(!fresh&&!saved&&!pending)continue;
   if(!referenceVerifying&&!conflict){
     if(fresh){
       snapshot.add(c.x,c.z,c.estimate.y,c.estimate.scatter);
       if(ruler)snapshot.observed(c.x,c.z,c.estimate.seen);
     }else if(saved)snapshot.previous(c.x,c.z,c.cache.height,c.cache.deadband);
   }
   // Provisional colors have no place in the measured map, learning or telemetry.
   float hint=!ruler&&!referenceVerifying&&!fresh&&!saved&&!conflict&&pending
       ?relief.height(c.x,c.z,now):Float.NaN;
   float elevation=conflict?0:fresh?c.estimate.y:saved?c.cache.height:0;
   float distance=TerrainMath.distance(c.x,c.z);
   TerrainHudView.Node n=projectNode(c.x,c.z,elevation,hint,fresh||saved,conflict,saved,
       saved?c.cache.deadband:c.estimate.deadband(distance),RangePolicy.step(distance),pending);
   if(n==null)continue;
   n.previewHeight=hint;
   if(showReference&&!ruler&&n.state()==0&&!conflict&&pending
       &&OverlayGeometry.guideCandidate(c.x,c.z,c.lastRawAt,now)){
     // Only a recent, locally supported floor hit may get a guide point.
     float floor=observedPlaneHeight(pose,c.x,c.z);
     if(Float.isFinite(floor)&&Float.isFinite(c.lastRawHeight)&&Math.abs(floor-c.lastRawHeight)<=.04f){
       n=projectNode(c.x,c.z,floor,Float.NaN,false,false,false,0,n.step,true);
       if(n==null)continue;
       n.guide=true;
     }
   }
   nodes.add(n);
   if(Math.abs(n.x)>1||Math.abs(n.y)>1)continue;
   if(Float.isFinite(hint))previews++;
   if(conflict)disputed++;
   else if(fresh){measured++;if(distance>6)farMeasured++;}
   else if(saved)savedCount++;
 }
 if(previews>0&&previewAt<0)previewAt=now;
 if(measured>0&&stableAt<0)stableAt=now;
 String farReason=!ScanProgress.fresh(lastDepthAt,now)||farRawPixels==0?"깊이 대기":farConfidencePixels==0?"신뢰도 대기":farFrameCells==0?"잔차 확인":"반복 관측";
 String counts="현재 "+measured+"  ·  이전 "+savedCount;
 String far=range>6?"6m 밖 "+(farMeasured>0?farMeasured+"곳":farReason):"";
 rangeStatus=(datumNotice.isEmpty()?"":datumNotice+"\n")+counts+(far.isEmpty()?"":"\n"+far)
     +(disputed>0?"\n높이 불일치 "+disputed+"곳 · 같은 곳을 천천히 다시 비춰 주세요":"");
 mapSummary=referenceVerifying?"":measured>0?counts+(disputed>0?"\n불일치 지점은 높이 재확인 중":far.isEmpty()?"":"\n"+far):
     savedCount>0?"이전 "+savedCount+"곳 · 다시 관측 중":"";
 ScanProgress progress=scanProgress(nodes,now);
 publishGuide(progress,now);
 TerrainHudView.Scene scene=new TerrainHudView.Scene(nodes,guideRoll,Collections.emptyList());
 scene.map=snapshot;
 if(!ruler&&!referenceVerifying)scene.mask(foreground,now);
 updateDiagnostics(now,scene,pose);
 scene.previewUntil=relief.expiresAt();
 listener.update(scene,rangeStatus,progress);

 }catch(com.google.ar.core.exceptions.SessionPausedException ignored){}catch(Exception e){guideCameraTracking=false;Log.e("ParkCaddy","AR frame",e);empty("측정 재시도 중 · "+e.getClass().getSimpleName());}
 }

 private TerrainHudView.Node projectNode(int ix,int iz,float y,float hint,boolean known,boolean uncertain,
     boolean saved,float band,int step,boolean pending){
   float x=TerrainMath.gridMeters(ix),z=TerrainMath.gridMeters(iz);
   float[] point=RangeOverlay.project(mapToClip,x,Float.isFinite(hint)?hint:y,z);
   return point==null?null:new TerrainHudView.Node(ix,iz,point[0],point[1],y,known,uncertain,saved,
       band,step,(float)Math.hypot(x-cameraMapX,z-cameraMapZ),pending);
 }
 // Never extrapolate a horizontal carpet over unmeasured objects or beyond the plane.
 private float observedPlaneHeight(Pose pose,int ix,int iz){
   if(referencePlane==null||referencePlane.getTrackingState()!=TrackingState.TRACKING||
       referencePlane.getType()!=Plane.Type.HORIZONTAL_UPWARD_FACING)return Float.NaN;
   float[] p=pose.transformPoint(new float[]{TerrainMath.gridMeters(ix)/metricScale,0,
       TerrainMath.gridMeters(iz)/metricScale});
   float floor=planeHeight(referencePlane,p[0],p[2]);
   float y=(floor-pose.ty())*metricScale;
   if(!Float.isFinite(y))return Float.NaN;
   return referencePlane.isPoseInPolygon(Pose.makeTranslation(p[0],floor,p[2]))?y:Float.NaN;
 }
 private void publishGuide(ScanProgress status, long now) {
   guideState = scanGuide.update(status, guideCameraTracking, anchor != null,
       anchor != null && anchor.getTrackingState() == TrackingState.TRACKING,
       reference.observationCount(now), guideDownDegrees, forwardObservedCells,
       guideBaseline, now);
 }

 private static float planeHeight(Plane plane,float x,float z){
   Pose p=plane.getCenterPose();float[] n=p.getYAxis();
   return ReferenceRefinement.planeHeight(x,z,p.tx(),p.ty(),p.tz(),n[0],n[1],n[2]);
 }
 private boolean refineReference(Frame frame,long now){
   referenceVerifying=false;datumNotice="";
   ReferenceRefinement.State state=refinement.state;
   if(frame.getTimestamp()>lastRefinementFrame){
     lastRefinementFrame=frame.getTimestamp();
     if(referencePlane!=null){
       // A subsumed plane can be STOPPED even though its logical parent still tracks.
       Plane merged=referencePlane.getSubsumedBy();
       if(merged!=null){referencePlane=merged;refinement.changedPlane();}
     }
     Pose origin=mapPose();
     boolean tracking=referencePlane!=null&&referencePlane.getTrackingState()==TrackingState.TRACKING
         &&referencePlane.getType()==Plane.Type.HORIZONTAL_UPWARD_FACING;
     float floor=tracking?planeHeight(referencePlane,origin.tx(),origin.tz()):Float.NaN;
     boolean supported=Float.isFinite(floor)&&
         referencePlane.isPoseInPolygon(Pose.makeTranslation(origin.tx(),floor,origin.tz()));
     state=supported?refinement.observe((floor-origin.ty())*Math.max(1,metricScale),now):refinement.unavailable();
   }
   if(state==ReferenceRefinement.State.READY)return true;
   if(state==ReferenceRefinement.State.VERIFYING){
     // The map frame has not changed. Keep accumulating evidence privately in it.
     referenceVerifying=true;relief.clear();foreground.clear();learning.interrupt();
     datumNotice=refinement.needsGuidance(now)?"시작 지면을 다시 비춰 주세요":"기준 높이 확인 중 · 표시 보류";
     return true;
   }
   if(state==ReferenceRefinement.State.RESET_REQUIRED){
     suspendLiveForRefinement();
     mapSummary="";rangeStatus="";
     String title="기준 높이가 크게 달라졌어요";
     empty(title,ScanProgress.referenceCorrection(title,
         "처음 비춘 바닥을 다시 보여 주세요. 차이가 지속되면 기준을 다시 잡으세요."));
     return false;
   }
   Pose origin=mapPose();
   float delta=refinement.correction/Math.max(1,metricScale);
   // Move vertically without resetting the tracked yaw. A translation-only replacement
   // would rotate the saved grid if ARCore had adjusted the pose since calibration.
   Anchor corrected=session.createAnchor(Pose.makeTranslation(0,delta,0).compose(origin));
   suspendLiveForRefinement();
   anchor.detach();anchor=corrected;segment++;
   float localDelta=delta*metricScale; // AR anchor shift converted to metric map height.
   initialCameraHeight-=localDelta;
   for(Cell cell:cells.values())cell.cache.rebase(localDelta);
   record("reference_refined",MeasurementRecorder.json("elapsed_ms",now,
       "height_correction_m",localDelta,"origin_xz_preserved",true,"stored_cells_reused",true,"display_only_history",true));
   refinement.clear();lastSample=lastFrame=0;
   datumNotice="기준 높이 보정 완료 · 이전 지형 유지";
   return true;
 }

 // Check camera-background mapping against the same world projection used by the rings.
 // This is a display-alignment diagnostic, not a metric accuracy or calibration test.
 private void checkProjection(Frame frame,long now) {
   if(now-lastProjectionCheck<1000)return;lastProjectionCheck=now;
   try {
   Camera camera=frame.getCamera();CameraIntrinsics intr=camera.getImageIntrinsics();
   int[] cpuSize=intr.getImageDimensions(),textureSize=camera.getTextureIntrinsics().getImageDimensions();
   float[] focal=intr.getFocalLength(),center=intr.getPrincipalPoint();
   float[] expected={-.5f,0,0,0,0,.5f};
   FloatBuffer input=floats(expected),pixels=floats(new float[6]);
   frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,input,Coordinates2d.IMAGE_PIXELS,pixels);
   pixels.rewind();float error=0;
   for(int i=0;i<3;i++){
     float px=pixels.get(),py=pixels.get();
     float[] world=camera.getPose().transformPoint(new float[]{
         (px-center[0])/focal[0],-(py-center[1])/focal[1],-1});
     float[] rendered=RangeOverlay.project(vp,world[0],world[1],world[2]);
     if(rendered==null){error=Float.NaN;break;}
     error=Math.max(error,(float)Math.hypot((rendered[0]-expected[i*2])*width/2,
         (rendered[1]-expected[i*2+1])*height/2));
   }
   projectionErrorPx=error;
   record("display_geometry",MeasurementRecorder.json("elapsed_ms",now,
       "viewport_width_px",width,"viewport_height_px",height,"display_rotation",rotation,
       "cpu_image_size",Arrays.asList(cpuSize[0],cpuSize[1]),"cpu_focal_px",focal,"cpu_center_px",center,
       "texture_image_size",Arrays.asList(textureSize[0],textureSize[1]),
       "projection",projection.clone(),"alignment_error_px",error,
       "camera_reference_height_m",cameraMapY,"distance_scale_multiplier",metricScale));
   } catch(Exception diagnosticError) {
     projectionErrorPx=Float.NaN;
     Log.w("ParkCaddy","Display diagnostic unavailable",diagnosticError);
   }
 }

 private void resetState(long now, String reason) {
   segment++;
   record("reset", MeasurementRecorder.json("elapsed_ms", now, "reason", reason));
   if(anchor != null) anchor.detach();
   anchor = null; cells.clear();relief.clear();foreground.clear();aligner.clear();learning.interrupt(); reference.clear(); referencePlane = null;
   clearStart();lastScene=0;
   initialCameraHeight=Float.NaN;firstScanAt=lockedAt=previewAt=stableAt=-1;
   lastDepth = lastDepthAt = lastDebug = lastUsableDepthAt = lastReferenceFrame = 0;
   lastSample = lastFrame = 0; validDepthFrames = 0; scanWaitPhase = "";
   lastProjectionCheck=0;projectionErrorPx=Float.NaN;
   refinement.clear();rangeStatus="";mapSummary="";lastRefinementFrame=0;
   mapInterruptionAt=-1;referenceVerifying=false;datumNotice="";
   depthWidth = depthHeight = confidencePassed = confidenceRejected = usablePixels = frameRejected = 0;
   depthFx = depthFy = cameraMapX = cameraMapY = cameraMapZ = 0;
   lastTrackedMapPosition = null; trackingInterrupted = false;
   depthStatus = "\uae30\uc900\uc810 \uc7ac\uc124\uc815 \u00b7 \uae4a\uc774 \ub300\uae30";
   scanGuide.reset(); guideState = null;
   record("measurement_policy", policy.metadata());
 }

 private void checkResume(Frame frame, long now) {
   if(!resumeRequested) return;
   long elapsed = pausedAt < 0 ? -1 : now - pausedAt;
   if(anchor!=null&&anchor.getTrackingState()==TrackingState.PAUSED&&elapsed>=0&&elapsed<=ResumePolicy.MAX_PAUSE_MS)return;
   resumeRequested = false;
   boolean keep = false;
   if(anchor != null && anchor.getTrackingState() == TrackingState.TRACKING
       && lastTrackedMapPosition != null) {
     float[] current = cameraInMap(mapPose(),frame.getCamera().getPose()).getTranslation();
     DeviceLearning.toMetric(current,Math.max(1,1/metricScale));
     keep = ResumePolicy.mayRestoreHistoricalCells(elapsed, true, true,
         current[0] - lastTrackedMapPosition[0], current[1] - lastTrackedMapPosition[1],
         current[2] - lastTrackedMapPosition[2]);
   }
   pausedAt = -1;
   if(keep) {
     suspendLiveForRefinement();mapInterruptionAt=-1;
     record("resume_revalidate", MeasurementRecorder.json("elapsed_ms",now,
         "pause_ms",elapsed,"anchor_retained",true,"stored_cells_reused",true,"display_only_history",true));
   } else resetState(now, "resume_requires_new_reference");
 }

 private void record(String type,String payload){MeasurementRecorder out=recorder;if(out!=null)out.event(type,segment,payload);}
 private long waitElapsed(String phase,long now){if(!phase.equals(scanWaitPhase)){scanWaitPhase=phase;scanWaitSince=now;}return Math.max(0,now-scanWaitSince);}
 private void invalidateTracking(){
  if(mapInterruptionAt<0){mapInterruptionAt=android.os.SystemClock.elapsedRealtime();suspendLiveForRefinement();
    record("map_suspended",MeasurementRecorder.json("elapsed_ms",mapInterruptionAt,"stored_cells",cells.size()));}
  trackingInterrupted=true;refinement.changedPlane();lastRefinementFrame=0;
  rangeStatus="";mapSummary="";
  lastDepthAt=lastUsableDepthAt=0;validDepthFrames=0;
 }
 private void restoreInterruptedMap(Frame frame,long now){
   float[] current=cameraInMap(mapPose(),frame.getCamera().getPose()).getTranslation();
   DeviceLearning.toMetric(current,Math.max(1,1/metricScale));
   boolean keep=lastTrackedMapPosition!=null&&ResumePolicy.mayRestoreHistoricalCells(now-mapInterruptionAt,true,true,
       current[0]-lastTrackedMapPosition[0],current[1]-lastTrackedMapPosition[1],current[2]-lastTrackedMapPosition[2]);
   record("map_recovered",MeasurementRecorder.json("elapsed_ms",now,"interruption_ms",now-mapInterruptionAt,
       "historical_map_restored",keep,"cells",cells.size(),"display_only_history",true));
   if(!keep){cells.clear();relief.clear();foreground.clear();segment++;}
   mapInterruptionAt=-1;
 }
 private void suspendLiveForRefinement(){
   relief.clear();foreground.clear();
   if(trackingInterrupted)return;
   trackingInterrupted=true;
   learning.interrupt();aligner.clear();for(Cell cell:cells.values())cell.suspendLive();
   lastDepthAt=lastUsableDepthAt=0;validDepthFrames=0;
 }
 private ScanProgress scanProgress(ArrayList<TerrainHudView.Node> nodes,long now){
  if(referenceVerifying)return ScanProgress.referenceCorrection(refinement.needsGuidance(now)?"처음 비춘 바닥을 다시 보여 주세요":"기준 높이 확인 중",
      refinement.needsGuidance(now)?"같은 바닥을 비춰도 계속되면 기준을 다시 잡으세요.":"스캔 중입니다. 기준을 확인한 후 새 높이를 표시합니다.");
  int candidates=0,stable=0;StableHeight best=null;
  for(TerrainHudView.Node node:nodes){
   if(Math.abs(node.x)>1||Math.abs(node.y)>1)continue;
   if(!node.pending)continue;
   Cell cell=cells.get(OverlayGeometry.key(node.ix,node.iz));
   if(cell==null||!ScanProgress.fresh(cell.estimate.lastObservation,now))continue;
   candidates++;if(node.known&&!node.saved&&!node.uncertain)stable++;
    if(Math.abs(node.x)<=.65f&&node.y>=-.45f&&node.y<=.65f&&node.cameraMeters>=.6f)
      forwardObservedCells++;
   if(best==null||cell.estimate.observationCount()>best.observationCount()||(cell.estimate.observationCount()==best.observationCount()&&cell.estimate.lastBaseline>best.lastBaseline))best=cell.estimate;
  }
  guideBaseline = best == null ? 0 : best.lastBaseline;
   boolean freshDepth=ScanProgress.fresh(lastUsableDepthAt,now);
  long wait=waitElapsed(stable>0?"showing":!freshDepth||candidates==0?"depth":"measure",now);
  return ScanProgress.measuring(validDepthFrames,candidates,stable,best==null?0:best.observationCount(),
    best==null?0:best.lastBaseline,best==null?0:best.observationDurationMs(),best==null?"":best.decision,freshDepth,wait);
 }
 private void empty(String m){long now=android.os.SystemClock.elapsedRealtime();String[] lines=m.split("\\n",2);empty(m,ScanProgress.waiting(lines[0],lines.length>1?lines[1]:"밝은 지면의 무늬를 천천히 비춰 주세요",waitElapsed("tracking:"+m,now)));}
 private void empty(String m,ScanProgress progress){
   long now=android.os.SystemClock.elapsedRealtime();
   if(emptyScene&&now-lastEmptyScene<80)return;
   emptyScene=true;lastEmptyScene=now;
   mapSummary="";rangeStatus="";
   referenceInfo="현재 기준 높이를 확인할 수 없습니다.\n"+m;
   debugInfo="추적 / 기준점 상태\n"+m+"\n현재 수치를 표시하지 않습니다.\n"+policyText();
   if(!m.equals(lastRecordedStatus)||now-lastStatusRecord>3000){
     record("status",MeasurementRecorder.json("elapsed_ms",now,"message",m,"range_m",rangeMeters));
     lastStatusRecord=now;lastRecordedStatus=m;
   }
   publishGuide(progress,now);
   listener.update(new TerrainHudView.Scene(Collections.emptyList(),guideCameraTracking?guideRoll:Float.NaN,
       Collections.emptyList()),m,progress);
 }
 private void drawCamera(Frame f){
 if(f.getTimestamp()==0)return;
 quad.rewind();uv.rewind();f.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,quad,Coordinates2d.TEXTURE_NORMALIZED,uv);quad.rewind();uv.rewind();GLES20.glUseProgram(program);
 int p=positionLoc,u=uvLoc;
 GLES20.glVertexAttribPointer(p,2,GLES20.GL_FLOAT,false,0,quad);GLES20.glEnableVertexAttribArray(p);GLES20.glVertexAttribPointer(u,2,GLES20.GL_FLOAT,false,0,uv);GLES20.glEnableVertexAttribArray(u);
 GLES20.glActiveTexture(GLES20.GL_TEXTURE0);GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES,texture);GLES20.glUniform1i(samplerLoc,0);
 GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);GLES20.glDisableVertexAttribArray(p);GLES20.glDisableVertexAttribArray(u);
 }
 private void lock(Frame f){
   if(f.getTimestamp()<=lastReferenceFrame)return;
   lastReferenceFrame=f.getTimestamp();
   long now=android.os.SystemClock.elapsedRealtime();
   if(!reference.beginAttempt(now))return;
   Pose camera=f.getCamera().getPose();
   // Pin the sample point while the player slides the phone to establish parallax.
   // Keep the provisional pose in ARCore space, never compare absolute world Y across frames.
   if(startAnchor!=null){
     TrackingState tracked=startAnchor.getTrackingState();
     Pose pos=tracked==TrackingState.TRACKING?startAnchor.getPose():camera;
     if(!ReferenceWindow.keepStart(tracked==TrackingState.TRACKING,tracked==TrackingState.STOPPED,
         now-startCreatedAt,reference.observationCount(now),pos.tx()-camera.tx(),pos.tz()-camera.tz(),metricScale)){
       clearStart();reference.clear();
     }else if(tracked!=TrackingState.TRACKING){
       referenceMessage="기준점 연결 중\n같은 바닥을 계속 비춰 주세요";return;
     }
   }
   if(startAnchor==null)referencePlane=null;
   if(referencePlane!=null){
     Plane merged=referencePlane.getSubsumedBy();
     if(merged!=null)referencePlane=merged;
   }
   Pose start=startAnchor==null?camera:startAnchor.getPose();
   ReferenceWindow.Candidates<Plane> candidates=new ReferenceWindow.Candidates<>();
   boolean wrongHeight=false;
   int ray=0;
   search: for(float y:REFERENCE_ROWS)for(float x:REFERENCE_COLS){
     ray++;
     for(HitResult hit:f.hitTest(width*x,height*y)){
       if(!(hit.getTrackable() instanceof Plane))continue;
       Plane p=(Plane)hit.getTrackable(),parent=p.getSubsumedBy();
       if(parent!=null)p=parent;
       if(p.getType()!=Plane.Type.HORIZONTAL_UPWARD_FACING||
           p.getTrackingState()!=TrackingState.TRACKING||!p.isPoseInPolygon(hit.getHitPose()))continue;
       float floor=planeHeight(p,camera.tx(),camera.tz()),above=camera.ty()-floor;
       if(!Float.isFinite(above))continue;
       if(!validHeight(above)){wrongHeight=true;continue;}
       float floorAtStart=planeHeight(p,start.tx(),start.tz());
       if(!Float.isFinite(floorAtStart))continue;
       boolean underOrigin=p.isPoseInPolygon(Pose.makeTranslation(start.tx(),floorAtStart,start.tz()));
       candidates.add(p,ray,underOrigin);
       // An incumbent under the player cannot lose the vote. Avoid redundant ARCore calls.
       if(underOrigin&&p.equals(referencePlane))break search;
     }
   }
   Plane selected=candidates.choose(referencePlane,reference.keepCandidate(now));
   if(selected==null){
     if(reference.keepCandidate(now))referenceMessage="같은 바닥을 계속 비춰 주세요";
     else if(wrongHeight)referenceMessage="기준 높이 조건 확인\n폰을 지면에서 0.4~2.3 m 높이로 들고 발 앞을 비춰 주세요.";
     else referenceMessage="발 앞 바닥을 비춰 주세요\n무늬가 보이는 곳에서 폰을 천천히 옆으로 옮기세요.";
     return;
   }
   // A merged parent is still the same support. A different plane gets no inherited samples.
   if(!selected.equals(referencePlane)){
     clearStart();reference.clear();referencePlane=null;
     float floor=planeHeight(selected,camera.tx(),camera.tz());
     startAnchor=session.createAnchor(Pose.makeTranslation(camera.tx(),floor,camera.tz()));
     startCreatedAt=now;referencePlane=selected;
   }
   referenceMessage="기준 높이 확인 중\n같은 바닥이 보이게 폰을 천천히 옆으로 옮기세요.";
   if(startAnchor.getTrackingState()!=TrackingState.TRACKING)return;
   Pose origin=startAnchor.getPose();
   float residual=planeHeight(referencePlane,origin.tx(),origin.tz())-origin.ty();
   // Admit only windows satisfying both unscaled and calibrated spread limits.
   float gateScale=Math.max(1,metricScale);
   if(!reference.add(residual*gateScale,now))return;
   float floor=origin.ty()+reference.median()/gateScale;
   if(!Float.isFinite(floor)||!validHeight(camera.ty()-floor))return;
   anchor=session.createAnchor(Pose.makeTranslation(origin.tx(),floor,origin.tz()));
   initialCameraHeight=(camera.ty()-floor)*metricScale;
   lockedAt=now;
   clearStart();
   record("reference",MeasurementRecorder.json("pose",poseValues(anchor.getPose()),"frame_ns",f.getTimestamp()));
   Log.i("ParkCaddy","Reference locked after stable plane observations");
 }

 private static float[] poseValues(Pose p){float[] t=p.getTranslation(),q=p.getRotationQuaternion();return new float[]{t[0],t[1],t[2],q[0],q[1],q[2],q[3]};}
 private void sample(Frame f,long now,Pose cameraToMap,Pose map){
 try(android.media.Image depth=f.acquireRawDepthImage16Bits()){
 long timestamp=depth.getTimestamp();
 if(timestamp<=lastDepth)return;
 try(android.media.Image confidence=f.acquireRawDepthConfidenceImage()){
 final int w=depth.getWidth(),h=depth.getHeight();
 if(confidence.getWidth()!=w||confidence.getHeight()!=h)return;
 lastDepth=timestamp;
 foreground.begin(timestamp,now,mapToClip);
 if(!referenceVerifying&&!registeringDistance)relief.beginFrame(timestamp,now);
 android.media.Image.Plane confidencePlane=confidence.getPlanes()[0];ByteBuffer confidenceData=confidencePlane.getBuffer();
 // Raw Depth has GPU texture geometry, not CPU camera-image geometry.
 CameraIntrinsics intr=f.getCamera().getTextureIntrinsics();
 int[] size=intr.getImageDimensions();float[] focal=intr.getFocalLength(),center=intr.getPrincipalPoint();
 float sx=(float)w/size[0],sy=(float)h/size[1];
 float fx=focal[0]*sx,fy=focal[1]*sy,cx=center[0]*sx,cy=center[1]*sy;
 android.media.Image.Plane plane=depth.getPlanes()[0];ByteBuffer data=plane.getBuffer().order(ByteOrder.LITTLE_ENDIAN);
 float[] viewAxis=cameraToMap.getZAxis();
 boolean logFrame=!referenceVerifying&&recorder!=null&&recorder.enabled&&now-lastTelemetry>=1000;if(logFrame)lastTelemetry=now;
 ArrayList<Object> rawLog=logFrame?new ArrayList<>():null,cellLog=logFrame?new ArrayList<>():null;
 int validPixels=0,lowConfidence=0,outside=0,depthCount=0,farRaw=0,farConf=0,farCells=0;double depthTotal=0;usablePixels=frameRejected=0;
 HashMap<Integer,FrameHeight> batches=new HashMap<>();
 float[] point=new float[3],p=new float[3];
 // Read image metadata once per frame. Keep every pixel and the original gates.
 final int cr=confidencePlane.getRowStride(),cp=confidencePlane.getPixelStride();
 final int dr=plane.getRowStride(),dp=plane.getPixelStride(),range=rangeMeters;
 for(int y=0;y<h;y++){
 int ci=y*cr,di=y*dr;
 for(int x=0;x<w;x++,ci+=cp,di+=dp){
 int conf=confidenceData.get(ci)&0xff;
 int mm=data.getShort(di)&0xffff;float d=mm*.001f;
 if(d>6&&d<=30)farRaw++;
 if(logFrame&&x%16==0&&y%16==0)rawLog.add(new float[]{x,y,mm,conf});
 if(conf<policy.confidenceMin){lowConfidence++;continue;}validPixels++;
 if(!policy.acceptsDepth(d,conf)||!policy.acceptsDepth(d*metricScale,conf))continue;depthCount++;depthTotal+=d*metricScale;
 if(d>6)farConf++;
 DepthGeometry.unproject(x,y,mm,fx,fy,cx,cy,point);
 DeviceLearning.toMetric(point,metricScale);
 cameraToMap.transformPoint(point,0,p,0);
 if(conf>=210&&!registeringDistance&&!referenceVerifying)foreground.addMap(p[0],p[1],p[2],d);
 float distance=(float)Math.hypot(p[0],p[2]);if(distance<.3f||distance>range||Math.abs(p[1])>2){outside++;continue;}
 usablePixels++;int ix=RangePolicy.bin(p[0],distance),iz=RangePolicy.bin(p[2],distance);int key=OverlayGeometry.key(ix,iz);
 FrameHeight a=batches.get(key);
 if(a==null){a=new FrameHeight(ix,iz);batches.put(key,a);}
 a.add(p[0],p[1],p[2],conf);
 }}
 // Freeze all live comparison heights before updating any temporal filter.
 // A view change by itself never publishes a height or changes an anchor.
 boolean training=learningEnabled&&!referenceVerifying;
 if(training)learning.begin(timestamp,now,viewAxis[1]);
 // Both raw AR and calibrated coordinates must meet the same 8 cm movement gate.
 float gate=DeviceLearning.baselineFactor(metricScale);
 float bx=cameraToMap.tx()*gate,by=cameraToMap.ty()*gate,bz=cameraToMap.tz()*gate;
 aligner.clear();
 for(Map.Entry<Integer,FrameHeight> entry:batches.entrySet()){
   FrameHeight a=entry.getValue();a.height=a.evaluate(policy);
   if(metricScale<1){
     float spread=a.detrended?a.residualSpread:a.max-a.min;
     if(spread>policy.frameSpreadMaxMeters*metricScale)a.height=Float.NaN;
   }
   if(!Float.isFinite(a.height)||!a.centeredForAlignment())continue;
   Cell c=cells.get(entry.getKey());
   if(c==null||!live(c,now)||c.estimate.scatter>.015f||!c.changedView(viewAxis))continue;
   float distance=TerrainMath.distance(c.x,c.z);
   if(distance<.5f||distance>6)continue;
   a.match=c.estimate.y;
   float sample=training?learning.correct(a.height,a.match,c.viewY,viewAxis[1]):a.height;
   // Fit the residual after the learned change, never apply both corrections to raw y.
   aligner.pair(TerrainMath.gridMeters(c.x),TerrainMath.gridMeters(c.z),sample,a.match,c.estimate.scatter);
 }
 boolean aligned=aligner.fit();
 int acceptedBatches=0;
 for(Map.Entry<Integer,FrameHeight> entry:batches.entrySet()){
 FrameHeight a=entry.getValue();float y=a.height;
 if(!Float.isFinite(y)){
   if(!referenceVerifying&&!registeringDistance)relief.observe(a.ix,a.iz,Float.NaN,timestamp,now);
   frameRejected++;if(logFrame)cellLog.add(Arrays.asList(a.ix,a.iz,a.count,a.mean(),a.min,a.max,a.averageConfidence(),null,"frame_rejected",a.residualSpread));continue;}
 acceptedBatches++;Cell c=cells.get(entry.getKey());
 if(TerrainMath.distance(a.ix,a.iz)>6)farCells++;
 if(c==null){c=new Cell(a.ix,a.iz);cells.put(entry.getKey(),c);}
 c.lastRawAt=now;c.lastRawHeight=a.height;
 boolean wasLive=live(c,now);
 if(Float.isFinite(a.match)){
   if(training)y=learning.correct(y,a.match,c.viewY,viewAxis[1]);
   if(aligned)y=aligner.align(TerrainMath.gridMeters(c.x),TerrainMath.gridMeters(c.z),y,a.match);
   if(Math.abs(y-a.height)>.045f)y=a.height;
 }
 boolean accepted=c.observe(y,now,bx,by,bz,TerrainMath.distance(c.x,c.z),!referenceVerifying);
 if(!referenceVerifying&&!registeringDistance)
   relief.observe(c.x,c.z,!c.cache.disputed&&EarlyRelief.eligible(c.estimate)?y:Float.NaN,timestamp,now);
 if(accepted&&!wasLive)c.rememberView(viewAxis);
 if(training&&accepted&&wasLive&&c.estimate.scatter<=.015f&&a.centeredForAlignment()
     &&a.averageConfidence()>=210)learning.raw(c.x,c.z,a.height);
 if(logFrame)cellLog.add(Arrays.asList(c.x,c.z,a.count,y,a.min,a.max,a.averageConfidence(),c.estimate.published?c.estimate.y:null,c.estimate.uncertain?"disagreement":!c.estimate.published?"pending":now-c.estimate.seen>3000?"saved":"stable",c.estimate.decision,c.estimate.observationCount(),c.estimate.lastBaseline,a.detrended,a.residualSpread));
 }
 if(training){
   int old=learning.reversions();
   if(learning.finish()){
     saveLearning();
     if(learning.reversions()!=old){
       // Cold start observations in the same anchor after revoking a bad model.
       cells.clear();relief.clear();foreground.clear();aligner.clear();segment++;
       validDepthFrames=0;lastUsableDepthAt=0;
       depthStatus="각도 보정 복구 · 다시 관측 중";return;
     }
   }
 }
 if(acceptedBatches>0){validDepthFrames++;lastUsableDepthAt=now;}
 depthWidth=w;depthHeight=h;depthFx=fx;depthFy=fy;
 farRawPixels=farRaw;farConfidencePixels=farConf;farFrameCells=farCells;
 meanDepthMeters=depthCount==0?Float.NaN:(float)(depthTotal/depthCount);
 confidencePassed=validPixels;confidenceRejected=lowConfidence;lastDepthAt=now;
 cameraMapX=cameraToMap.tx();cameraMapY=cameraToMap.ty();cameraMapZ=cameraToMap.tz();
 depthStatus=aligner.adjusted>0?"중복 지면 각도 보정 "+aligner.adjusted+"곳":"Raw Depth 수신";
 if(logFrame)record("depth_frame",MeasurementRecorder.json("policy",new MeasurementRecorder.Raw(policy.metadata()),"frame_ns",f.getTimestamp(),"depth_ns",depth.getTimestamp(),"elapsed_ms",now,"range_m",rangeMeters,"rotation",rotation,"tracking",f.getCamera().getTrackingState().name(),"camera_world",poseValues(f.getCamera().getPose()),"anchor_world",poseValues(map),"camera_map",poseValues(cameraToMap),"width",depth.getWidth(),"height",depth.getHeight(),"fx",fx,"fy",fy,"cx",cx,"cy",cy,"confidence_pass_pixels",validPixels,"low_confidence_pixels",lowConfidence,"outside_map_pixels",outside,"raw_subset",rawLog,"cells",cellLog));
 cells.values().removeIf(c->!c.cache.usable(now)&&now-c.estimate.lastObservation>ObservationCache.MAX_AGE_MS);
 }}catch(com.google.ar.core.exceptions.NotYetAvailableException ignored){depthStatus="새 깊이 관측 대기";if(now-lastStatusRecord>3000){record("depth_unavailable",MeasurementRecorder.json("elapsed_ms",now,"range_m",rangeMeters));lastStatusRecord=now;}}
 }
 private String policyText(){
 return "필터: "+(policy.strict?"엄격":"기본")+" / 센서 신뢰도 ≥ "+policy.confidenceMin+"/255"+
   "\n광학축 깊이 0.3~"+policy.depthMaxMeters+" m / 프레임 높이 잔차 폭 ≤ "+Math.round(policy.frameSpreadMaxMeters*100)+" cm"+
   "\n12점 이상·2차원 분포 지면은 경사 제거 후 같은 공차 적용"+
   "\n신뢰도와 반복 안정성은 정확도 확률이 아닙니다.";
 }
 private String firstTime(long t){return t<firstScanAt||firstScanAt<0?"대기":(t-firstScanAt)+" ms";}
 private String firstTimes(){
   return "첫 관측 경과 · 카메라 시작 기준\n기준 "+firstTime(lockedAt)+"  /  예비 "+firstTime(previewAt)+"  /  확정 "+firstTime(stableAt)+"\n";
 }
 // Read-only comparison, computed only while the local diagnostics sheet is visible.
 // No history, preview, hidden points or extrapolation beyond the tracked polygon.
 private String planeReport(TerrainHudView.Scene scene,Pose pose){
   if(!inspectFloor||registeringDistance)return "";
   int n=0;
   for(TerrainHudView.Node a:scene.nodes.values()){
     if(!a.measured()||a.saved||a.hidden||Math.abs(a.x)>1||Math.abs(a.y)>1||
         !OverlayGeometry.visible(a.ix,a.iz,3))continue;
     float plane=observedPlaneHeight(pose,a.ix,a.iz);
     if(Float.isFinite(plane)&&n<floorGaps.length)floorGaps[n++]=a.height-plane;
   }
   float gap=OverlayGeometry.planeMedian(floorGaps,n);
   if(!Float.isFinite(gap))return "격자와 기준면 차이 · 관측 대기 ("+n+"/3곳)\n";
   return String.format(Locale.KOREA,"격자와 기준면 차이 · %+.1f cm\n3 m 이내 현재 관측 %d곳의 중앙값\n",100*gap,n);
 }
 private void updateDiagnostics(long now,TerrainHudView.Scene scene,Pose pose){
 if(now-lastDebug<500)return;lastDebug=now;
 if(referenceVerifying){
   referenceInfo=debugInfo="기준 높이 재확인 중 · 현재 높이와 전송을 보류합니다.";
   return;
 }
 String geometry=String.format(Locale.KOREA,
   "AR 추정 카메라 높이: %.2f m\n기준점에서 수평 이동: %.2f m\n모든 거리선은 처음 기준점 중심입니다.\n",
   cameraMapY,Math.hypot(cameraMapX,cameraMapZ));
 String display=String.format(Locale.KOREA,"화면 %d × %d / 회전 %d\n영상/선 투영 잔차: %s px (거리 정확도 아님)\n",
     width,height,rotation,Float.isFinite(projectionErrorPx)?String.format(Locale.KOREA,"%.1f",projectionErrorPx):"대기");
 if(lastDepthAt==0){
  referenceInfo="기준 지면: 0 cm (AR 자동 설정)\n"+geometry+"새 깊이 관측 대기";
  debugInfo="추적: 정상 / 기준점: 고정\n"+geometry+display+"깊이 관측: 아직 없음\n"+policyText();
  return;
 }
 referenceInfo="기준 지면: 0 cm (AR 자동 설정)\n"+geometry+String.format(Locale.KOREA,"마지막 깊이 관측: %.1f초 전",(now-lastDepthAt)/1000f);
 int stable=0,pending=0,uncertain=0,retained=0;float maxBaseline=0,maxScatter=0;
 for(Cell cell:cells.values()){
  StableHeight estimate=cell.estimate;
  if(estimate.uncertain||cell.cache.disputed)uncertain++;
  else if(estimate.valid()&&ScanProgress.fresh(estimate.seen,now)&&ScanProgress.fresh(lastUsableDepthAt,now))stable++;
  else if(cell.cache.usable(now))retained++;else pending++;
  maxBaseline=Math.max(maxBaseline,estimate.lastBaseline);
  if(estimate.valid())maxScatter=Math.max(maxScatter,estimate.scatter);
 }
 debugInfo=String.format(Locale.KOREA,
  "추적: 정상 / 기준점: 고정\n%s / 마지막 수신: %s\n깊이 영상: %d × %d px / fx %.1f px / fy %.1f px\n신뢰도 통과 %d / 탈락 %d 픽셀\n지면 후보 %d 픽셀 / 프레임 탈락 %d 격자\n현재 안정 %d / 대기 %d / 불일치 %d / 과거 %d 격자\n관측 이동폭 최대 %.1f cm / 안정 격자 MAD 최대 %.1f cm\n카메라 기준점 좌표: (%.2f, %.2f, %.2f) m\n깊이 시점: %d ns\n유효 깊이 프레임: %d회\n단조 경과시계: %d ms\n격자 간격: 0.25 / 1 / 2 m / 관찰 범위: %d m\n%s",
  depthStatus,lastDepthAt==0?"없음":String.format(Locale.KOREA,"%.1f초 전",(now-lastDepthAt)/1000f),
  depthWidth,depthHeight,depthFx,depthFy,confidencePassed,confidenceRejected,usablePixels,frameRejected,
  stable,pending,uncertain,retained,maxBaseline*100,maxScatter*100,cameraMapX,cameraMapY,cameraMapZ,lastDepth,validDepthFrames,now,rangeMeters,policyText());
 debugInfo=planeReport(scene,pose)+firstTimes()+geometry+display+String.format(Locale.KOREA,
     "깊이 좌표: GPU Texture 기준 · 중력 수직축\n6m 밖 원시 깊이 %d px / 신뢰도 통과 %d px / 프레임 통과 %d 격자\n",
     farRawPixels,farConfidencePixels,farFrameCells)+debugInfo;
 NativeCloudSync sync=cloud;
 if(sync!=null&&sync.consented()&&stable>0&&now-lastDepthAt<=3000){
  ArrayList<Cell> ordered=new ArrayList<>(cells.values());
  ordered.sort((a,b)->Float.compare(TerrainMath.distance(a.x,a.z),TerrainMath.distance(b.x,b.z)));
  ArrayList<Object> samples=new ArrayList<>();
  for(Cell cell:ordered){
   if(!live(cell,now))continue;
   samples.add(new MeasurementRecorder.Raw(MeasurementRecorder.json("xM",TerrainMath.gridMeters(cell.x),"zM",TerrainMath.gridMeters(cell.z),
     "relativeHeightM",cell.estimate.y,"horizontalDistanceM",TerrainMath.distance(cell.x,cell.z),"madM",cell.estimate.scatter,
     "observations",cell.estimate.observationCount(),"ageMs",now-cell.estimate.seen)));
   if(samples.size()>=24)break;
  }
  if(!samples.isEmpty())sync.offer(MeasurementRecorder.json("algorithm",MeasurementPolicy.ALGORITHM,"accuracyValidated",false,
   "sessionId",cloudSession,"segment",segment,"location",null,"locationSource","not_collected","photosIncluded",false,
   "deviceModel",android.os.Build.MODEL,"depthWidthPx",depthWidth,"depthHeightPx",depthHeight,"fxPx",depthFx,"fyPx",depthFy,
   "meanOpticalDepthM",meanDepthMeters,"depthTimestampNs",lastDepth,"elapsedMs",now,"rangeM",rangeMeters,
   "confidencePassedPixels",confidencePassed,"confidenceRejectedPixels",confidenceRejected,"stableCells",stable,"pendingCells",pending,
   "uncertainCells",uncertain,"cameraHeightM",cameraMapY,"policy",new MeasurementRecorder.Raw(policy.metadata()),"samples",samples));
 }
 }
}
