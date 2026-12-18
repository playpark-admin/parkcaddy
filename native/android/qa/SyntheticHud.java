package app.playpark.parkcaddy.syntheticqa;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.util.Log;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Separate test APK. The target's actual Activity and HUD render deterministic fixtures. */
public final class SyntheticHud extends Instrumentation {
    private static final String TARGET = "app.playpark.parkcaddy.guidedpreview";
    private static final String APP = "app.playpark.parkcaddy.";
    private static final String MAIN = APP + "MainActivity";

    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    private static Field field(Object instance, String name) throws ReflectiveOperationException {
        Field f = instance.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static Object read(Object instance, String name) throws ReflectiveOperationException {
        return field(instance, name).get(instance);
    }

    private static void call(Object target, String name, Class<?> type, Object arg)
            throws ReflectiveOperationException {
        Method m = target.getClass().getDeclaredMethod(name, type);
        m.setAccessible(true);
        m.invoke(target, arg);
    }

    // Let AndroidX resume normally. Skip only this test Activity's start() and sync.
    @Override public void callActivityOnResume(Activity activity) {
        if (!MAIN.equals(activity.getClass().getName())) {
            super.callActivityOnResume(activity);
            return;
        }
        try {
            Field active = field(activity, "active");
            Field cloud = field(activity, "cloud");
            Object original = cloud.get(activity);
            active.setBoolean(activity, true);
            cloud.set(activity, null);
            try {
                super.callActivityOnResume(activity);
            } finally {
                cloud.set(activity, original);
                active.setBoolean(activity, false);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Test lifecycle contract changed", e);
        }
    }

    @Override public void onStart() {
        Bundle result = new Bundle();
        int code = Activity.RESULT_CANCELED;
        Activity activity = null;
        try {
            if (!TARGET.equals(getTargetContext().getPackageName())
                    || (getTargetContext().getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0)
                throw new SecurityException("Only guidedpreview debug builds are allowed");
            // Capture the app's own view tree, independent of delayed emulator system composition.
            activity = startActivitySync(new Intent(Intent.ACTION_MAIN)
                    .setClassName(TARGET, MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            capture(activity, 0, "synthetic-calibration.png");
            verifyRelief(activity);
            capture(activity, 5, "synthetic-putt-5.png");
            capture(activity, 10, "synthetic-putt-10.png");
            capture(activity, 100, "synthetic-tee-100.png");
            verifyContinuity(activity);
            verifyProfiles(activity);
            verifyLocalProfile();
            result.putString("stream", "\nBEARING_AND_REVALIDATION_PASS\nSTATUS_GUARD_AND_SHEETS_PASS\n"
                    +"SYNTHETIC_RULER_1_3_5_CANCEL_PASS\nPROFILE_APPLY_REOPEN_CLEAR_PASS\nTEMP_MODEL_REOPEN_SCALE_CLEAR_PASS\nEARLY_RELIEF_AND_CAMERA_HEIGHT_PASS\n"+reliefResults+"SYNTHETIC_HUD_PASS\n");
            code = Activity.RESULT_OK;
        } catch (Throwable error) {
            result.putString("stream", "\nSYNTHETIC_HUD_FAIL\n" + Log.getStackTraceString(error));
        } finally {
            if (activity != null) runOnMainSync(activity::finish);
            finish(code, result);
        }
    }

    // Dedicated emulator file only. This never replaces the activity's stores or
    // writes production keys. The synchronous commit drains preceding apply() calls.
    private void verifyLocalProfile() throws Exception {
        android.content.Context target=getTargetContext();
        String hardware=android.os.Build.HARDWARE;
        if(!TARGET.equals(target.getPackageName())
                ||!("ranchu".equals(hardware)||"goldfish".equals(hardware)))
            throw new SecurityException("Local profile QA requires the Android emulator");
        String name="syntheticqa_profile_"+java.util.UUID.randomUUID();
        SharedPreferences prefs=target.getSharedPreferences(name,android.content.Context.MODE_PRIVATE);
        if(!prefs.getAll().isEmpty())throw new AssertionError("Expected fresh QA preferences");
        try {
            ClassLoader loader=target.getClassLoader();
            Constructor<?> create=loader.loadClass(APP+"ProfileStore")
                    .getDeclaredConstructor(SharedPreferences.class,String.class,boolean.class);
            create.setAccessible(true);
            String model="QA emulator";
            Object store=create.newInstance(prefs,model,false);
            connect(store,"fixture");
            call(store,"setLearning",boolean.class,true);
            String key=(String)call(store,"key");
            Method save=store.getClass().getDeclaredMethod("saveModel",String.class,String.class);
            save.setAccessible(true);
            String partial=partialModel(loader,1f);
            save.invoke(store,key,partial);
            if(!prefs.edit().putInt("qaBarrier",1).commit())
                throw new AssertionError("Profile preference flush failed");
            Object reopened=create.newInstance(target.getSharedPreferences(name,0),model,false);
            if(!(boolean)call(reopened,"learn")||!partial.equals(call(reopened,"state"))
                    ||(boolean)call(reopened,"connected"))
                throw new AssertionError("Incomplete model was not restored in offline mode");
            connect(reopened,"fixture");
            // The actual registration path is exercised in verifyProfiles. Here
            // give this isolated file a known scale to test both model namespaces.
            if(!prefs.edit().putFloat(key+"factor",1.04f).putBoolean(key+"enabled",true).commit())
                throw new AssertionError("Synthetic scale setup failed");
            save.invoke(reopened,key,partial);
            if((float)call(reopened,"scale")!=1.04f||!"".equals(call(reopened,"state")))
                throw new AssertionError("Wrong-scale learning was accepted");
            String scaled=partialModel(loader,1.04f);
            save.invoke(reopened,key,scaled);
            call(reopened,"setDistance",boolean.class,false);
            if(!partial.equals(call(reopened,"state")))throw new AssertionError("Lost baseline model");
            call(reopened,"setDistance",boolean.class,true);
            if(!scaled.equals(call(reopened,"state")))throw new AssertionError("Lost scaled model");
            call(reopened,"clear");
            if(!prefs.edit().putInt("qaBarrier",2).commit())
                throw new AssertionError("Profile clear flush failed");
            Object cleared=create.newInstance(target.getSharedPreferences(name,0),model,false);
            if((boolean)call(cleared,"learn")||(boolean)call(cleared,"measured")
                    ||!"".equals(call(cleared,"state")))throw new AssertionError("Stale model after clear");
            for(String entry:prefs.getAll().keySet())if(entry.startsWith(key))
                throw new AssertionError("Profile fields left after clear");
        } finally {
            // The test owns this UUID only. Do not enumerate or clear other files.
            prefs.edit().commit();
            if(!target.deleteSharedPreferences(name))
                throw new AssertionError("Temporary QA preference cleanup failed");
        }
    }

    private static String partialModel(ClassLoader loader,float scale) throws Exception {
        Class<?> type=loader.loadClass(APP+"DeviceLearning");
        Constructor<?> create=type.getDeclaredConstructor(float.class);
        create.setAccessible(true);
        Object training=create.newInstance(scale);
        Method begin=type.getDeclaredMethod("begin",long.class,long.class,float.class);
        Method raw=type.getDeclaredMethod("raw",int.class,int.class,float.class);
        begin.setAccessible(true);raw.setAccessible(true);
        for(int view=0;view<2;view++){
            begin.invoke(training,10001L+view,1000L+500L*view,.3f+.2f*view);
            for(int x=-2;x<=2;x++)for(int z=-10;z<=-6;z++)
                raw.invoke(training,x,z,.006f*view);
            if((boolean)call(training,"finish")!=(view==1))
                throw new AssertionError("Expected one training pair");
        }
        if((int)read(training,"trained")!=1||(float)read(training,"current")!=0f)
            throw new AssertionError("Training fixture must remain unvalidated");
        return (String)call(training,"serialize");
    }

    private static Object call(Object target, String name) throws ReflectiveOperationException {
        Method m=target.getClass().getDeclaredMethod(name);
        m.setAccessible(true);
        return m.invoke(target);
    }

    private interface MainCheck { void run() throws Exception; }

    // Propagate reflection failures back through the instrumentation result.
    private void onMain(MainCheck check) throws Exception {
        AtomicReference<Throwable> failure=new AtomicReference<>();
        runOnMainSync(()->{
            try { check.run(); }
            catch(Throwable t){failure.set(t);}
        });
        if(failure.get()!=null)throw new AssertionError("Synthetic UI step failed",failure.get());
    }

    private void captureSheet(Activity activity,String method,String name) throws Exception {
        onMain(()->{
            if(read(activity,"sheet")!=null)throw new AssertionError("Stale settings sheet");
            call(activity,method);
        });
        try {
            snapshot(activity,name);
        } finally {
            onMain(()->{
                call(activity,"dismissSheet");
                if(read(activity,"sheet")!=null)throw new AssertionError("Sheet did not close");
            });
        }
    }

    private static View wordmark(View view) {
        if("ParkCaddy".contentEquals(view.getContentDescription()==null?"":view.getContentDescription()))return view;
        if(view instanceof android.view.ViewGroup){
            android.view.ViewGroup group=(android.view.ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++){
                View result=wordmark(group.getChildAt(i));
                if(result!=null)return result;
            }
        }
        return null;
    }

    private static void checkStatusGuard(Activity activity,View root,Bitmap image)
            throws ReflectiveOperationException {
        View guard=(View)read(activity,"statusGuard");
        View logo=wordmark(root);
        if(guard==null||!guard.isShown()||guard.getHeight()==0||guard.getWidth()!=root.getWidth()
                ||logo==null||!logo.isShown())
            throw new AssertionError("Missing full-width status guard or ParkCaddy wordmark");
        int[] p=new int[2],q=new int[2];
        guard.getLocationInWindow(p);
        logo.getLocationInWindow(q);
        if(p[1]!=0||q[1]<p[1]+guard.getHeight())throw new AssertionError("Inset overlaps logo");
        // The mock camera is pale here. Sample the actual composite, not the guard's
        // declared background color. System icons live outside this activity tree.
        int y=p[1]+guard.getHeight()/2;
        for(int i=1;i<=9;i++)if(image.getPixel(image.getWidth()*i/10,y)!=0xff000000)
            throw new AssertionError("Status bar is not black above logo");
    }

    // Test-only SharedPreferences. No file, Context storage, or fallback delegate.
    // Unused methods fail fast so an expanded persistence contract is visible.
    private static SharedPreferences memoryPreferences(){
        java.util.Map<String,Object> values=new java.util.HashMap<>();
        return (SharedPreferences)java.lang.reflect.Proxy.newProxyInstance(
                SyntheticHud.class.getClassLoader(),new Class<?>[]{SharedPreferences.class},(p,m,a)->{
            switch(m.getName()){
                case "getAll":return new java.util.HashMap<>(values);
                case "contains":return values.containsKey(a[0]);
                case "getString":case "getFloat":case "getBoolean":case "getLong":case "getInt":
                    return values.containsKey(a[0])?values.get(a[0]):a[1];
                case "edit":
                    java.util.Map<String,Object> changes=new java.util.HashMap<>();
                    return java.lang.reflect.Proxy.newProxyInstance(SyntheticHud.class.getClassLoader(),
                            new Class<?>[]{SharedPreferences.Editor.class},(e,method,args)->{
                        switch(method.getName()){
                            case "putString":case "putFloat":case "putBoolean":case "putLong":case "putInt":
                                changes.put((String)args[0],args[1]);return e;
                            case "remove":changes.put((String)args[0],null);return e;
                            case "apply":
                                changes.forEach((key,value)->{
                                    if(value==null)values.remove(key);else values.put(key,value);
                                });
                                changes.clear();return null;
                            default:throw new AssertionError("Unsupported profile write: "+method);
                        }
                    });
                default:throw new AssertionError("Unsupported profile read: "+m);
            }
        });
    }

    private static void connect(Object store,String camera) throws ReflectiveOperationException {
        Method bind=store.getClass().getDeclaredMethod("bind",String.class,int.class,int.class);
        bind.setAccessible(true);
        bind.invoke(store,camera,1280,720);
        if(!(boolean)call(store,"ready")||!(boolean)call(store,"connected"))
            throw new AssertionError("Synthetic camera did not connect");
    }

    private static void checkProfile(Object store,float factor) throws ReflectiveOperationException {
        if(!(boolean)call(store,"measured")||!(boolean)call(store,"useScale")
                ||!(Math.abs((float)call(store,"scale")-factor)<.001f)
                ||((String)call(store,"comparison")).isEmpty())
            throw new AssertionError("Applied device profile was not retained");
    }

    private void verifyProfiles(Activity activity) throws Exception {
        Object original=read(activity,"profiles");
        Object renderer=read(activity,"renderer");
        Object pending=read(renderer,"pendingCalibration");
        SharedPreferences fake=memoryPreferences();
        Constructor<?> create=original.getClass().getDeclaredConstructor(SharedPreferences.class,String.class,boolean.class);
        create.setAccessible(true);
        String model="ParkCaddy QA";
        Object store=create.newInstance(fake,model,false);
        onMain(()->field(activity,"profiles").set(activity,store));
        try {
            captureSheet(activity,"showSettings","synthetic-settings.png");
            captureSheet(activity,"showCalibration","synthetic-device.png");
            onMain(()->connect(store,"rear"));
            verifyRuler(activity,fake,false);
            verifyRuler(activity,fake,true);
            float expected=1/1.03f;
            onMain(()->{
                checkProfile(store,expected);
                Object calibration=read(renderer,"pendingCalibration");
                if(calibration==null || !call(store,"key").equals(read(calibration,"profile"))
                        || !(Math.abs((float)read(calibration,"scale")-expected)<.001f))
                    throw new AssertionError("Renderer did not receive the active profile");
            });
            captureSheet(activity,"showCalibration","synthetic-profile.png");
            onMain(()->{
                Object reopened=create.newInstance(fake,model,false);
                checkProfile(reopened,expected);
                if((boolean)call(reopened,"connected"))throw new AssertionError("Cached camera marked live");
                call(reopened,"setDistance",boolean.class,false);
                if((float)call(reopened,"scale")!=1f||!(boolean)call(reopened,"measured"))
                    throw new AssertionError("Disabled scale deleted or applied");
                call(reopened,"setDistance",boolean.class,true);
                checkProfile(reopened,expected);
                Object wide=create.newInstance(fake,model,true);
                connect(wide,"rear");
                if((boolean)call(wide,"measured"))throw new AssertionError("Cross-layout profile leak");
                call(wide,"setLearning",boolean.class,true);
                connect(reopened,"other");
                if((boolean)call(reopened,"measured"))throw new AssertionError("Cross-camera profile leak");
                connect(reopened,"rear");
                checkProfile(reopened,expected);
                call(reopened,"clear");
                Object cleared=create.newInstance(fake,model,false);
                if((boolean)call(cleared,"measured")||(float)call(cleared,"scale")!=1f
                        ||!((String)call(cleared,"comparison")).isEmpty()||!(boolean)call(wide,"learn"))
                    throw new AssertionError("Profile reset incomplete or leaked to another profile");
            });
        } finally {
            onMain(()->{
                field(activity,"profiles").set(activity,original);
                field(renderer,"pendingCalibration").set(renderer,pending);
            });
        }
    }

    private void verifyRuler(Activity activity,SharedPreferences fake,boolean apply) throws Exception {
        java.util.Map<String,?> before=fake.getAll();
        onMain(()->{
            if(read(activity,"session")!=null || read(activity,"ruler")!=null
                    ||read(activity,"sheet")!=null)throw new AssertionError("Unexpected wizard entry state");
            call(activity,"beginRuler");
            Object ruler=read(activity,"ruler");
            if(ruler==null || (int)call(ruler,"target")!=1)
                throw new AssertionError("Expected the 1 m step");
        });
        try {
            // Known +3% raw scale error. Two real UI sightings per mark, with
            // a translated camera and independent timestamps for each observation.
            long clock=100000L;
            for(int mark:new int[]{1,3,5}){
                final long first=clock;
                final float raw=mark*1.03f;
                onMain(()->{
                    Object ruler=read(activity,"ruler");
                    if((int)call(ruler,"target")!=mark)throw new AssertionError("Step "+mark+" not reached");
                    rulerFrame(activity,raw,0,first);
                });
                if(!apply&&mark==1)snapshot(activity,"synthetic-ruler.png");
                onMain(()->{
                    Object ruler=read(activity,"ruler");
                    Method tap=activity.getClass().getDeclaredMethod("tapRuler",float.class,float.class);
                    tap.setAccessible(true);
                    tap.invoke(activity,.5f,.5f);
                    if(!(boolean)call(ruler,"collecting"))throw new AssertionError("Tap rejected: "+call(ruler,"hint"));
                    int samples=field(ruler,"REQUIRED").getInt(null);
                    float offset=.12f;
                    for(int j=1;j<=samples;j++){
                        rulerFrame(activity,raw,offset*j/samples,first+250L*j);
                    }
                    if(!(boolean)call(ruler,"confirming"))
                        throw new AssertionError("Missing independent sighting: "+call(ruler,"hint"));
                    // Same ground point from the right. A stationary tap must not be used here.
                    rulerFrame(activity,raw,offset,first+250L*(samples+1));
                    tap.invoke(activity,.5f-.775f*offset/raw,.5f);
                    if((int)call(ruler,"target")==mark)
                        throw new AssertionError("Second tap rejected: "+call(ruler,"hint"));
                });
                clock+=4000;
            }
            onMain(()->{
                Object ruler=read(activity,"ruler");
                if(!(boolean)call(ruler,"complete")||!(boolean)call(ruler,"passed")
                        ||!(Math.abs((float)call(ruler,"factor")-1/1.03f)<.001f))
                    throw new AssertionError("Holdout failed: "+call(ruler,"hint"));
            });
            if(apply){
                snapshot(activity,"synthetic-result.png");
                onMain(()->{
                    if(read(read(activity,"profiles"),"prefs")!=fake)
                        throw new AssertionError("Refusing to save outside synthetic preferences");
                    call(activity,"finishRuler",boolean.class,true);
                    if(read(activity,"ruler")!=null || read(activity,"sheet")!=null)
                        throw new AssertionError("Applied wizard did not dismiss");
                });
            }
        } finally {
            onMain(()->{
                if(read(activity,"sheet")!=null)call(activity,"dismissSheet");
                if(read(activity,"ruler")!=null)call(activity,"finishRuler",boolean.class,false);
                if(read(activity,"ruler")!=null||read(activity,"session")!=null)
                    throw new AssertionError("Wizard still active or real camera started");
            });
        }
        if(!apply&&!before.equals(fake.getAll()))
            throw new AssertionError("Wizard cancellation changed device calibration");
    }

    private static void rulerFrame(Activity activity,float raw,float cameraX,long seen)
            throws ReflectiveOperationException {
        ClassLoader loader=activity.getClassLoader();
        Class<?> f=float.class,i=int.class,b=boolean.class;
        Class<?> terrain=loader.loadClass(APP+"TerrainMap");
        Constructor<?> create=terrain.getDeclaredConstructor(float[].class,f,f,f,b,i);
        create.setAccessible(true);
        // Centre the current marker at clip Y = 0, translating only X between taps.
        float[] matrix={1.55f,0,0,0, 0,1.2f,0,0, 0,-1.2f/raw,-1.001f,-1,
                -1.55f*cameraX,-1.2f,-.2f,0};
        Object map=create.newInstance(matrix,cameraX,1f,0f,false,3);
        field(map,"depthTimestamp").setLong(map,seen*1000000L);
        Method add=terrain.getDeclaredMethod("add",i,i,f,f);
        Method observed=terrain.getDeclaredMethod("observed",i,i,long.class);
        add.setAccessible(true);
        observed.setAccessible(true);
        Constructor<?> node=constructor(loader,"Node",i,i,f,f,f,b,b,b,f,i,f,b);
        List<Object> nodes=new ArrayList<>();
        for(int iz=-24;iz<0;iz++)for(int ix=-6;ix<=6;ix++){
            float depth=-iz*.25f,x=ix*.25f;
            add.invoke(map,ix,iz,0f,.004f);
            observed.invoke(map,ix,iz,seen);
            float px=1.55f*(x-cameraX)/depth,py=1.2f/raw-1.2f/depth;
            if(Math.abs(px)>1.18f || Math.abs(py)>1.18f)continue;
            nodes.add(node.newInstance(ix,iz,px,py,0f,true,false,false,.05f,1,
                    (float)Math.hypot(x-cameraX,depth),false));
        }
        Object scene=constructor(loader,"Scene",List.class,f,List.class)
                .newInstance(nodes,0f,new ArrayList<>());
        field(scene,"map").set(scene,map);
        call(read(activity,"hud"),"setScene",scene.getClass(),scene);
        call(activity,"updateRuler");
    }

    private void verifyContinuity(Activity activity) throws Exception {
        AtomicReference<Throwable> failure=new AtomicReference<>();
        runOnMainSync(()->{
            try {
                View hud=(View)read(activity,"hud");
                Object plan=read(hud,"plan");
                float x=(float)read(plan,"dx"),z=(float)read(plan,"dz");
                ClassLoader loader=activity.getClassLoader();
                Object moved=fixture(loader,100);
                float[] matrix=(float[])read(read(moved,"map"),"matrix");
                matrix[8]=.19f;matrix[9]=-.41f;
                call(hud,"setScene",moved.getClass(),moved);
                if(x!=(float)read(plan,"dx")||z!=(float)read(plan,"dz")
                        || read(read(plan,"profile"),"route")==null)
                    throw new AssertionError("Direction drift after camera rotation");
                Object map=read(moved,"map");
                Constructor<?> ctor=map.getClass().getDeclaredConstructor(float[].class,float.class,float.class,
                        float.class,boolean.class,int.class);
                ctor.setAccessible(true);
                field(moved,"map").set(moved,ctor.newInstance(matrix,0f,1f,0f,true,1));
                call(hud,"setScene",moved.getClass(),moved);
                if(read(plan,"profile")!=null||!((List<?>)read(plan,"lines")).isEmpty())
                    throw new AssertionError("Revalidating datum still showing profile");
                field(moved,"map").set(moved,ctor.newInstance(matrix,0f,1f,0f,false,2));
                call(hud,"setScene",moved.getClass(),moved);
                if((boolean)read(plan,"aimed")||(boolean)read(plan,"manual")
                        ||read(read(plan,"profile"),"route")!=null)
                    throw new AssertionError("Old direction or manual grade reused on a new datum");
            } catch(Throwable error){failure.set(error);}
        });
        if(failure.get()!=null)throw new AssertionError("Target continuity failed",failure.get());
    }

    private void capture(Activity activity, int span, String name) throws Exception {
        AtomicReference<Throwable> failure = new AtomicReference<>();
        runOnMainSync(() -> {
            try {
                if (read(activity, "session") != null) throw new AssertionError("Unexpected AR session");
                View surface = (View) read(activity, "surface");
                surface.setVisibility(View.GONE);
                ((View) surface.getParent()).setBackgroundColor(span==0?0xffeaf3ee:0xff414b25);
                ClassLoader loader = activity.getClassLoader();
                Object guide=read(activity,"guideOverlay");
                View hud=(View)read(activity,"hud");
                if(span==0){
                    Class<?> progress=loader.loadClass(APP+"ScanProgress");
                    Method ref=progress.getDeclaredMethod("reference",int.class,long.class);
                    ref.setAccessible(true);
                    Object p=ref.invoke(null,7,890L);
                    Class<?> scan=loader.loadClass(APP+"ScanGuide");
                    Constructor<?> ctor=scan.getDeclaredConstructor();
                    ctor.setAccessible(true);
                    Method update=scan.getDeclaredMethod("update",progress,boolean.class,boolean.class,boolean.class,
                            int.class,float.class,int.class,float.class,long.class);
                    update.setAccessible(true);
                    Object state=update.invoke(ctor.newInstance(),p,true,false,false,7,65f,0,0f,890L);
                    Method show=activity.getClass().getDeclaredMethod("showScan",progress,loader.loadClass(APP+"ScanGuide$State"),String.class,String.class);
                    show.setAccessible(true);
                    show.invoke(activity,p,state,"기준 높이 확인 중","");
                    if (!(boolean)read(state,"showToes")
                            || !((View)guide).isShown())
                        throw new AssertionError("Missing baseline guide");
                }else{
                    call(guide,"setGuide",loader.loadClass(APP+"ScanGuide$State"),null);
                    call(activity,"selectSpan",int.class,span);
                    field(activity,"compactGuidance").set(activity,"현재 관측 · 합성 지면");
                    Object scene=fixture(loader,span);
                    call(hud,"setScene",scene.getClass(),scene);
                    Object plan=read(hud,"plan");
                    boolean manual=span==100;
                    field(plan,"enabled").setBoolean(plan,true);
                    field(plan,"manual").setBoolean(plan,manual);
                    field(plan,"rise").setFloat(plan,manual?1.2f:0f);
                    field(plan,"lateralGrade").setFloat(plan,manual?-.018f:0f);
                    Method aim=plan.getClass().getDeclaredMethod("aim",float.class,float.class);
                    aim.setAccessible(true);
                    // Tap the flag base. The 10 m gap lies directly on this centreline.
                    float u=span==5?.54f:span==100?.47f:.5f;
                    if (!(boolean)aim.invoke(plan,u,.24f+.75f/span))
                        throw new AssertionError("Aim rejected at "+span+" m");
                    Method refresh=activity.getClass().getDeclaredMethod("refreshPlay");
                    refresh.setAccessible(true);
                    refresh.invoke(activity);
                    View chart=(View)read(activity,"chart");
                    boolean expanded=span==5;
                    if ((boolean)read(chart,"open")!=expanded) chart.performClick();
                    if ((boolean)read(chart,"open")!=expanded || !chart.isShown())
                        throw new AssertionError("Chart visibility at "+span+" m");
                    Object profile=read(plan,"profile");
                    if (profile==null || (int)read(profile,"span")!=span
                            || (boolean)read(profile,"manual")!=manual
                            || ((List<?>)read(plan,"lines")).isEmpty())
                        throw new AssertionError("Invalid profile/lines at "+span+" m");
                    int available=(int)read(profile,"available");
                    Object route=read(profile,"route");
                    if (span==10) {
                        int[] states=(int[])read(profile,"states");
                        if (route!=null || available==0 || available>=5 || states[2]!=0 || states[3]!=2)
                            throw new AssertionError("Missing/previous sample admitted or no live samples");
                    } else if (route==null || !((float)read(route,"speed")>0)
                            || (boolean)read(profile,"complete")==manual) {
                        throw new AssertionError("Forecast source at "+span+" m, available="+available);
                    }
                    ((View)read(activity,"scanBar")).setVisibility(View.GONE);
                }
                if (!hud.isShown() || hud.getWidth() <= 0 || hud.getHeight() <= 0)
                    throw new AssertionError("HUD is not visible");
            } catch (Throwable error) {
                failure.set(error);
            }
        });
        if (failure.get() != null) throw new AssertionError("Fixture setup failed", failure.get());
        snapshot(activity,name);
    }

    private final StringBuilder reliefResults=new StringBuilder();

    // Test-only synthetic grass. Invert the same pinhole projection and tilted
    // surface used by reliefScene so a blade and a grid point have the same
    // perspective. No AR session, photographs or field measurements are used.
    private static final float UP=.015f, CROSS=.115f, CAMERA=1.20f;
    private static float reliefHeight(float x,float depth){return UP*depth+CROSS*x;}
    private static float reliefX(float x,float depth){return 1.55f*x/depth;}
    private static float reliefY(float x,float depth){
        return .62f-1.5f*(CAMERA-reliefHeight(x,depth))/depth;
    }
    private static float grain(int x,int z){
        int n=x*0x6c8e9cf5+z*0x1b873593+17;
        n=(n^(n>>>16))*0x7feb352d;
        n=(n^(n>>>15))*0x846ca68b;
        return ((n^(n>>>16))&65535)/32768f-1f;
    }
    private static float patch(float x,float z){
        int ix=(int)Math.floor(x),iz=(int)Math.floor(z);
        float u=x-ix,v=z-iz;
        float a=grain(ix,iz)*(1-u)+grain(ix+1,iz)*u;
        float b=grain(ix,iz+1)*(1-u)+grain(ix+1,iz+1)*u;
        return a*(1-v)+b*v;
    }
    private static int clamp(int n){return Math.min(255,Math.max(0,n));}
    private static Bitmap syntheticTurf(int width,int height){
        Bitmap field=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
        int[] row=new int[width];
        for(int y=0;y<height;y++){
            float py=1f-2f*(y+.5f)/height;
            for(int i=0;i<width;i++){
                float ratio=(2f*(i+.5f)/width-1f)/1.55f;
                float inv=(.62f+1.5f*(UP+CROSS*ratio)-py)/(1.5f*CAMERA);
                float depth=1f/Math.max(.04f,inv),x=ratio*depth;
                // Light mowing passes, mottling and elongated flecks narrow in
                // the distance. Soften the distant edge outside the 6 m mesh.
                float pass=(depth+.31f*x)*.52f;
                float stripe=Math.max(-1,Math.min(1,12f*(Math.abs(pass-(float)Math.floor(pass)-.5f)-.25f)));
                float broad=patch(x*2f,depth*2f);
                float fine=patch(26f*x,16f*depth);
                float blade=patch(264f*x+28f*depth,86f*depth);
                float near=Math.max(0,Math.min(1,inv*3.2f));
                float light=7*stripe+11*broad+near*(14*fine+29*blade+13*grain(i,y));
                float far=Math.min(1,Math.max(0,(.115f-inv)*14f));
                if(far>0)light+=(12f*patch(20f*ratio,10f*py)+6f*grain(i,y)-light)*far;
                int r=clamp((int)(111+light-56*far));
                int g=clamp((int)(144+light-59*far));
                int b=clamp((int)(58+.67f*light-9*far));
                row[i]=0xff000000|(r<<16)|(g<<8)|b;
            }
            field.setPixels(row,0,width,0,y,width,1);
        }
        return field;
    }

    // Same projected surface in both frames. Provisional values are present
    // only on display nodes. Missing corners simulate a partially scanned lawn.
    private static Object reliefScene(ClassLoader loader,boolean preview,boolean verifying,boolean gap)
            throws ReflectiveOperationException {
        Class<?> f=float.class,b=boolean.class,i=int.class;
        Constructor<?> node=constructor(loader,"Node",i,i,f,f,f,b,b,b,f,i,f,b);
        Class<?> terrain=loader.loadClass(APP+"TerrainMap");
        Constructor<?> create=terrain.getDeclaredConstructor(float[].class,f,f,f,b,i);
        create.setAccessible(true);
        float[] matrix={1.55f,0,0,0, 0,1.5f,0,0, 0,-.62f,-1.001f,-1, 0,-1.8f,-.2f,0};
        Object map=create.newInstance(matrix,0f,CAMERA,0f,verifying,4);
        field(map,"initialCameraHeight").setFloat(map,1f);
        Method add=terrain.getDeclaredMethod("add",i,i,f,f);
        add.setAccessible(true);
        List<Object> nodes=new ArrayList<>();
        for(int iz=-23;iz<0;iz++)for(int ix=-13;ix<=13;ix++){
            float x=ix*.25f,depth=-iz*.25f,distance=(float)Math.hypot(x,depth);
            if(distance>6f || (ix< -7&&iz< -17) || (ix>5&&iz> -11))continue;
            if(gap&&ix==0&&iz==-10)continue;
            float h=reliefHeight(x,depth);
            if(!preview&&!verifying)add.invoke(map,ix,iz,h,.004f);
            float px=reliefX(x,depth),py=reliefY(x,depth);
            if(Math.abs(px)>1.16f||Math.abs(py)>1.16f)continue;
            Object point=node.newInstance(ix,iz,px,py,preview?0f:h,!preview,false,false,
                    .025f,1,distance,preview);
            if(preview)field(point,"previewHeight").setFloat(point,h);
            if((boolean)call(point,"measured")==preview)throw new AssertionError("Wrong preview state");
            nodes.add(point);
        }
        Object scene=constructor(loader,"Scene",List.class,f,List.class)
                .newInstance(nodes,0f,new ArrayList<>());
        field(scene,"map").set(scene,map);
        return scene;
    }

    private static void checkReadout(Activity activity,boolean visible) throws Exception {
        android.widget.TextView readout=(android.widget.TextView)read(activity,"cameraHeight");
        String label=readout.getText().toString().replace(" ","");
        if(readout.isShown()!=visible || visible&&!(label.contains("100")&&label.contains("120")
                &&label.contains("+20")))throw new AssertionError("Camera height indicator: "+label);
    }

    private void verifyRelief(Activity activity) throws Exception {
        Object hud=read(activity,"hud"),plan=read(hud,"plan");
        ClassLoader loader=activity.getClassLoader();
        View root=activity.getWindow().getDecorView();
        // Do not block the UI thread with synthetic turf generation.
        turf=syntheticTurf(root.getWidth(),root.getHeight());
        onMain(()->{
            checkReadout(activity,false);
            call(read(activity,"guideOverlay"),"setGuide",loader.loadClass(APP+"ScanGuide$State"),null);
            call(activity,"selectSpan",int.class,5);
            call(plan,"clear");
            field(hud,"grid").setBoolean(hud,true);
            field(hud,"heat").setBoolean(hud,true);
            ((View)read(activity,"scanBar")).setVisibility(View.GONE);
            View background=(View)((View)read(activity,"surface")).getParent();
            android.graphics.drawable.BitmapDrawable lawn=
                    new android.graphics.drawable.BitmapDrawable(activity.getResources(),turf);
            lawn.setFilterBitmap(false);
            background.setBackground(lawn);
        });
        for(boolean preview:new boolean[]{true,false}){
            Object scene=reliefScene(loader,preview,false,false);
            onMain(()->{
                field(activity,"compactGuidance").set(activity,preview?
                        "색상 미리보기 · 합성 지면\n높이 확인 중":"현재 관측 · 합성 지면");
                call(hud,"setScene",scene.getClass(),scene);
                call(activity,"refreshPlay");
                checkReadout(activity,true);
                Object profile=read(plan,"profile");
                if((boolean)read(plan,"aimed")||profile!=null&&read(profile,"route")!=null)
                    throw new AssertionError("Unexpected aiming or forecast");
                if(preview){
                    if(((View)read(activity,"chart")).isShown())throw new AssertionError("Provisional graph");
                    if(profile!=null){
                        int[] states=(int[])read(profile,"states");
                        float[] heights=(float[])read(profile,"heights");
                        for(int j=1;j<states.length;j++)if(states[j]!=0||Float.isFinite(heights[j]))
                            throw new AssertionError("Provisional height admitted at "+j);
                    }
                    for(Object line:(List<?>)read(plan,"lines"))
                        if((int)read(line,"state")!=0)throw new AssertionError("Measured preview range");
                }else if(profile==null||(int)read(profile,"available")<3
                        ||!((View)read(activity,"chart")).isShown())
                    throw new AssertionError("Admitted terrain did not restore profile");
            });
            snapshot(activity,preview?"synthetic-preview.png":"synthetic-ready.png");
        }
        onMain(()->{
            verifyMissingCentre(activity);
            verifyOccludedGrid(activity);
            ((View)((View)read(activity,"surface")).getParent()).setBackgroundColor(0xff414b25);
            turf=null;
            Object verifying=reliefScene(loader,true,true,false);
            call(hud,"setScene",verifying.getClass(),verifying);
            call(activity,"refreshPlay");
            checkReadout(activity,false);
            if(read(plan,"profile")!=null)throw new AssertionError("Unexpected profile during verification");
            Object blank=constructor(loader,"Scene",List.class).newInstance(new ArrayList<>());
            call(hud,"setScene",blank.getClass(),blank);
            call(activity,"refreshPlay");
            checkReadout(activity,false);
        });
    }

    // Omit just the 2.5 m centre reading. The same left-hand triangles are
    // still measured, but they must not gain a white wash across that gap.
    // Use the HUD itself, without the controls, on a transparent test canvas.
    private void verifyMissingCentre(Activity activity) throws Exception {
        View hud=(View)read(activity,"hud");
        Object partial=reliefScene(activity.getClassLoader(),false,false,true);
        int w=hud.getWidth(),h=hud.getHeight();
        Bitmap layer=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
        try{
            call(hud,"setScene",partial.getClass(),partial);
            hud.draw(new android.graphics.Canvas(layer));
            int clear=0,total=0,covered=0;
            for(int j=0;j<8;j++)for(int i=0;i<30;i++){
                float x=-1.13f+i*.024f;
                float depth=2.32f+j*.013f;
                int col=Math.round((1+reliefX(x,depth))*w*.5f);
                int row=Math.round((1-reliefY(x,depth))*h*.5f);
                if((layer.getPixel(col,row)>>>24)==0)clear++;
                depth=2.08f+j*.013f;
                col=Math.round((1+reliefX(x,depth))*w*.5f);
                row=Math.round((1-reliefY(x,depth))*h*.5f);
                if((layer.getPixel(col,row)>>>24)>10)covered++;
                total++;
            }
            // Allow isolated grid strokes, arrowheads and labels in the crop.
            if(clear*2<total||covered*2<total)
                throw new AssertionError("Missing-centre tint clear="+clear+" covered="+covered);
            reliefResults.append("SYNTHETIC_CENTRE_GAP_PASS clear=").append(clear)
                    .append(" supported=").append(covered).append(" samples=").append(total).append('\n');
        }finally{layer.recycle();}
    }

    // Use a sparse front object between a pair of grid vertices, and a separate
    // obstacle over one actual vertex. The map must retain the original reading.
    private void verifyOccludedGrid(Activity activity) throws Exception {
        Object scene=reliefScene(activity.getClassLoader(),false,false,false);
        Object map=read(scene,"map");
        Class<?> g=activity.getClassLoader().loadClass(APP+"GroundOcclusion");
        Constructor<?> create=g.getDeclaredConstructor();
        create.setAccessible(true);
        Object evidence=create.newInstance();
        Method begin=g.getDeclaredMethod("begin",long.class,long.class,float[].class);
        Method add=g.getDeclaredMethod("add",float.class,float.class,float.class);
        Method mask=scene.getClass().getDeclaredMethod("mask",g,long.class);
        begin.setAccessible(true);add.setAccessible(true);mask.setAccessible(true);
        begin.invoke(evidence,1L,100L,read(map,"matrix"));
        java.util.Map<?,?> nodes=(java.util.Map<?,?>)read(scene,"nodes");
        Object center=nodes.get((-4<<16)|(-10&65535)),right=nodes.get((2<<16)|(-10&65535));
        Method height=map.getClass().getDeclaredMethod("height",float.class,float.class);
        height.setAccessible(true);
        float before=(float)read(height.invoke(map,-1f,-2.5f),"height");
        for(float x:new float[]{-1f,.625f}){
            for(float step:new float[]{-.003f,.003f})
                add.invoke(evidence,reliefX(x,2.5f)+step,reliefY(x,2.5f),1.4f);
        }
        mask.invoke(scene,evidence,115L);
        if(!(boolean)read(center,"hidden")||(boolean)read(right,"hidden")
                ||!(boolean)read(right,"blockedX")||!(boolean)call(center,"measured")
                ||(float)read(height.invoke(map,-1f,-2.5f),"height")!=before)
            throw new AssertionError("Filtering leaked into observations or missed object");
        Object next=reliefScene(activity.getClassLoader(),false,false,false);
        mask.invoke(next,evidence,245L);
        java.util.Map<?,?> fresh=(java.util.Map<?,?>)read(next,"nodes");
        if((boolean)read(fresh.get((-4<<16)|(-10&65535)),"hidden")
                ||(boolean)read(fresh.get((2<<16)|(-10&65535)),"blockedX"))
            throw new AssertionError("Stale foreground mask");
        reliefResults.append("SYNTHETIC_OCCLUSION_PASS\n");
    }

    private Bitmap turf;
    // Evaluate real source-over colours, not absolute RGB: warm grass can
    // remain green even when a translucent blue patch is clearly visible.
    private static int red(int p){return (p>>16)&255;}
    private static int green(int p){return (p>>8)&255;}
    private static int shift(int before,int after){
        return (after&255)-(before&255)-red(after)+red(before);
    }
    private void countRelief(Bitmap image,String name){
        int low=0,high=0,pairs=0,detail=0,w=image.getWidth(),h=image.getHeight();
        if(turf==null||turf.getWidth()!=w||turf.getHeight()!=h)
            throw new AssertionError("Terrain and HUD are misaligned");
        int[] row=new int[w],base=new int[w];
        for(int y=h*36/100;y<h*59/100;y+=3){
            image.getPixels(row,0,w,0,y,w,1);
            turf.getPixels(base,0,w,0,y,w,1);
            for(int x=w/12;x<11*w/12;x+=3){
                // Reject bright mesh and text. Retain actual blue or warm
                // shifts relative to the same pixel in the original grass.
                int a=shift(base[x],row[x]),b=shift(base[x+2],row[x+2]);
                if(x<w*39/100&&a>22&&red(row[x])<red(base[x])-4)low++;
                else if(x>w*61/100&&a< -16&&red(row[x])>red(base[x])+7)high++;
                else continue;
                int before=green(base[x+2])-green(base[x]);
                if(Math.abs(a-b)>9||Math.abs(before)<12)continue;
                int after=green(row[x+2])-green(row[x]);
                pairs++;
                // Grain should remain the same way round, with at least half
                // its original local contrast and no spurious bright edges.
                if(before*after>0&&2*Math.abs(after)>=Math.abs(before)
                        &&Math.abs(after)<=Math.abs(before)+4)detail++;
            }
        }
        reliefResults.append(name).append(" sampled_low=").append(low)
                .append(" sampled_high=").append(high).append(" retained_texture=")
                .append(detail).append('/').append(pairs).append('\n');
        if(low<35||high<35)throw new AssertionError("Insufficient relief colours "+name+" "+low+"/"+high);
        if(pairs<60||detail*10<pairs*6)
            throw new AssertionError("Grass texture obscured "+name+" "+detail+"/"+pairs);
    }

    private void snapshot(Activity activity,String name) throws Exception {
        waitForIdleSync();
        java.util.concurrent.CountDownLatch layout=new java.util.concurrent.CountDownLatch(1);
        View root=activity.getWindow().getDecorView();
        runOnMainSync(()->{
            root.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener(){
                public boolean onPreDraw(){
                    root.getViewTreeObserver().removeOnPreDrawListener(this);
                    layout.countDown();
                    return true;
                }
            });
            root.invalidate();
        });
        if(!layout.await(5,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("No layout: "+name);
        AtomicReference<Bitmap> rendered=new AtomicReference<>();
        onMain(()->{
            if(name.equals("synthetic-device.png")||name.equals("synthetic-settings.png")||name.equals("synthetic-result.png")||name.equals("synthetic-profile.png")){
                View sheet=(View)read(activity,"sheet");
                if(name.equals("synthetic-profile.png")){
                    Object current=read(activity,"profiles");
                    if(!(boolean)call(current,"connected")||!call(current,"key").equals(read(activity,"panelScope")))
                        throw new AssertionError("Calibration view did not bind the connected camera");
                }
                if(sheet==null||!sheet.isShown()||sheet.getHeight()==0||sheet.getWidth()==0)
                    throw new AssertionError("Missing sheet "+name);
            }
            if(read(activity,"session")!=null)throw new AssertionError("Unexpected AR session");
            Bitmap image=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas=new android.graphics.Canvas(image);
            long start=System.nanoTime();
            root.draw(canvas);
            long elapsed=System.nanoTime()-start;
            if(name.equals("synthetic-preview.png")||name.equals("synthetic-ready.png")){
                Object hud=read(activity,"hud");
                int painted=(int)read(hud,"previewPainted");
                if((painted>0)!=name.equals("synthetic-preview.png"))
                    throw new AssertionError("Preview draw count "+painted+" on "+name);
                reliefResults.append(name).append(" software_snapshot_us=").append(elapsed/1000)
                        .append(" provisional=").append(painted).append('\n');
            }
            if(name.equals("synthetic-calibration.png"))checkStatusGuard(activity,root,image);
            rendered.set(image);
        });
        Bitmap shot=rendered.get();
        if(shot==null)throw new AssertionError("No screenshot");
        try (FileOutputStream out = new FileOutputStream(new File(getTargetContext().getCacheDir(), name))) {
            if(name.equals("synthetic-preview.png")||name.equals("synthetic-ready.png"))countRelief(shot,name);
            if (!shot.compress(Bitmap.CompressFormat.PNG, 100, out))
                throw new AssertionError("PNG compression failed");
        } finally {
            shot.recycle();
        }
    }

    private static Constructor<?> constructor(ClassLoader loader, String nested, Class<?>... signature)
            throws ReflectiveOperationException {
        Constructor<?> c = loader.loadClass(APP + "TerrainHudView$" + nested).getDeclaredConstructor(signature);
        c.setAccessible(true);
        return c;
    }

    private static Object fixture(ClassLoader loader, int span) throws ReflectiveOperationException {
        Class<?> f = float.class, b = boolean.class, i = int.class;
        Constructor<?> node = constructor(loader, "Node", i, i, f, f, f, b, b, b, f, i, f, b);
        Class<?> terrain=loader.loadClass(APP+"TerrainMap");
        Constructor<?> create=terrain.getDeclaredConstructor(float[].class,f,f,f,b,i);
        create.setAccessible(true);
        // Column-major pinhole transform, camera 1 m above the datum facing -Z.
        float[] matrix={1.55f,0,0,0, 0,1.5f,0,0, 0,-.52f,-1.001f,-1, 0,-1.5f,-.2f,0};
        Object map=create.newInstance(matrix,0f,1f,0f,false,1);
        Method add=terrain.getDeclaredMethod("add",i,i,f,f);
        Method previous=terrain.getDeclaredMethod("previous",i,i,f,f);
        add.setAccessible(true);
        previous.setAccessible(true);
        List<Object> nodes = new ArrayList<>();
        // Support from the full scanned patch. Only project cells in this camera's view.
        for(int iz=-64;iz<=-1;iz++){
            float depth=-iz*.25f;
            for(int ix=-32;ix<=32;ix++){
                float x=ix*.25f;
                float distance=(float)Math.hypot(x,depth);
                int step=distance<=6?1:4;
                if(ix%step!=0||iz%step!=0)continue;
                if(span==10 && Math.abs(x)<1 && depth>=3.5f && depth<=4.5f) continue;
                boolean saved=span==10 && Math.abs(x)<=1 && depth>=5.5f && depth<=6.5f;
                float h=.013f*depth+.024f*x+.014f*(float)Math.sin(.94f*depth);
                (saved?previous:add).invoke(map,ix,iz,h,saved?.05f:.004f);
                float px=1.55f*x/depth,py=.52f-1.5f*(1f-h)/depth;
                if(Math.abs(px)>1.18f || Math.abs(py)>1.18f)continue;
                nodes.add(node.newInstance(ix,iz,px,py,h,true,false,saved,.05f,step,distance,false));
            }
        }
        if(nodes.size()<100)throw new AssertionError("Too few visible terrain samples");
        Object scene=constructor(loader,"Scene",List.class,f,List.class)
                .newInstance(nodes,0f,new ArrayList<>());
        field(scene,"map").set(scene,map);
        return scene;
    }
}
