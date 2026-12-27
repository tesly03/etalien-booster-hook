package top.etalien.hook;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Modern libxposed API (101) entry for LSPosed 2.x.
 * Hooks only 外星仔加速器 (com.etalien.booster): 免广告领时长.
 */
public class ModernEntry extends XposedModule {

    private static final String TAG = "EtBoosterHook";
    private static final String PKG = "com.etalien.booster";
    private static final String CLS_HELPER = "com.etalien.booster.tools.RewardVideoHelper";
    private static final String CLS_LISTENER = "com.etalien.booster.tools.RewardVideoHelper$loadRewardVideoAd$2$onRewardVideoCached$1";
    private static final String CLS_LOADER2 = "com.etalien.booster.tools.RewardVideoHelper$loadRewardVideoAd$2";
    private static final String CLS_BACKUP_RESP = "com.etalien.booster.ebooster.core.apis.client.account.PcAdCallbackBackupResponse";

    private static final ThreadLocal<Boolean> IN_FAKE = new ThreadLocal<Boolean>();
    private static final ThreadLocal<Boolean> LOAD_FAKED = new ThreadLocal<Boolean>();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Set<Class<?>> hookedListeners = new HashSet<Class<?>>();
    private final Set<Class<?>> hookedAdClasses = new HashSet<Class<?>>();
    private ClassLoader appCl;
    private Class<?> listenerClass;
    private Class<?> rvtClass;
    private Class<?> fnClass;

    private static String newTransId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(new Date());
    }

    private Bundle buildBundle() {
        Bundle b = new Bundle();
        b.putString("adnName", "pangle");
        b.putString("reason", "");
        b.putDouble("ecpm", 100000.0);
        b.putInt("errorCode", 20000);
        b.putBoolean("isGroMoreServerSideVerify", true);
        b.putInt("reward_extra_key_reward_amount", 1);
        b.putString("errorMsg", "");
        b.putString("transId", newTransId());
        return b;
    }

    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        if (!PKG.equals(param.getPackageName())) return;
        log(Log.INFO, TAG, "onPackageLoaded: " + param.getPackageName());
        try {
            install(param.getDefaultClassLoader());
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "install failed", t);
        }
    }

    private void install(ClassLoader cl) {
        this.appCl = cl;

        // 1) RewardVideoHelper load/interceptor hooks + local limiter reset
        try {
            final Class<?> helper = Class.forName(CLS_HELPER, false, cl);
            rvtClass = Class.forName("com.etalien.booster.entity.RewardVideoType", false, cl);
            fnClass = Class.forName("kotlin.jvm.functions.Function1", false, cl);
            Method load = helper.getDeclaredMethod("i", Activity.class, rvtClass, fnClass);
            hook(load).intercept(chain -> {
                try {
                    setStaticLong(helper, "k", 0L);
                    setStaticInt(helper, "l", 0);
                    LOAD_FAKED.set(Boolean.FALSE);
                } catch (Throwable ignored) {}
                return chain.proceed();
            });
            Method h = helper.getDeclaredMethod("h");
            hook(h).intercept(chain -> {
                chain.proceed();
                return true;
            });
            log(Log.INFO, TAG, "RewardVideoHelper hooks installed");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "hook RewardVideoHelper failed", t);
        }

        // 2) Known listener class (also discovered dynamically later)
        try {
            listenerClass = Class.forName(CLS_LISTENER, false, cl);
            hookListenerClass(listenerClass);
        } catch (Throwable t) {
            log(Log.INFO, TAG, "static listener class not found, will discover dynamically: " + t);
        }

        // 3) Ad load listener: discover ad object class + fallback on load error
        try {
            final Class<?> loader2 = Class.forName(CLS_LOADER2, false, cl);
            for (Method m : loader2.getDeclaredMethods()) {
                if (m.getName().equals("onRewardVideoCached")) {
                    hook(m).intercept(chain -> {
                        try {
                            for (Object a : chain.getArgs()) {
                                if (a != null && a.getClass().getName().startsWith("com.bytedance.sdk.openadsdk")) {
                                    hookAdObject(a);
                                }
                            }
                        } catch (Throwable ignored) {}
                        return chain.proceed();
                    });
                } else if (m.getName().equals("onError")) {
                    hook(m).intercept(chain -> {
                        if (Boolean.TRUE.equals(LOAD_FAKED.get())) return chain.proceed();
                        try {
                            Object self = chain.getThisObject();
                            Object type = getField(self, "a");
                            Object cb = getField(self, "b");
                            LOAD_FAKED.set(Boolean.TRUE);
                            log(Log.INFO, TAG, "ad load failed -> synthetic reward");
                            Object l = newListener(type, cb);
                            call(l, "onAdShow");
                            return null;
                        } catch (Throwable t) {
                            log(Log.ERROR, TAG, "synthetic reward failed", t);
                            return chain.proceed();
                        }
                    });
                }
            }
            log(Log.INFO, TAG, "loader hooks installed");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "hook loader2 failed", t);
        }

        // 4) Backup response always verified
        try {
            Class<?> resp = Class.forName(CLS_BACKUP_RESP, false, cl);
            for (Method m : resp.getDeclaredMethods()) {
                if (m.getName().equals("getIsVerify")) {
                    hook(m).intercept(chain -> {
                        chain.proceed();
                        return true;
                    });
                }
            }
            log(Log.INFO, TAG, "getIsVerify hook installed");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "hook getIsVerify failed", t);
        }

        // 5) Bypass local prefs limits
        try {
            final Class<?> prefs = Class.forName("k2.b", false, cl);
            for (Method m : prefs.getDeclaredMethods()) {
                if (m.getName().equals("d")) {
                    hook(m).intercept(chain -> {
                        if (!chain.getArgs().isEmpty()
                                && "REWARD_DAILY_COUNT".equals(String.valueOf(chain.getArg(0)))) {
                            return 0;
                        }
                        return chain.proceed();
                    });
                } else if (m.getName().equals("g")) {
                    hook(m).intercept(chain -> {
                        if (!chain.getArgs().isEmpty()
                                && "REWARD_DATE".equals(String.valueOf(chain.getArg(0)))) {
                            return today();
                        }
                        return chain.proceed();
                    });
                }
            }
            log(Log.INFO, TAG, "prefs hooks installed");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "hook prefs failed", t);
        }

        // 6) Daily max count config -> large value
        try {
            final Class<?> cfg = Class.forName("com.etalien.booster.a", false, cl);
            for (Method m : cfg.getDeclaredMethods()) {
                if (m.getName().equals("d") && m.getParameterTypes().length == 0) {
                    hook(m).intercept(chain -> {
                        chain.proceed();
                        return 10000;
                    });
                }
            }
            log(Log.INFO, TAG, "config hook installed");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "hook config failed", t);
        }
    }

    private void hookAdObject(final Object ad) {
        try {
            final Class<?> adClass = ad.getClass();
            if (!hookedAdClasses.add(adClass)) return;
            for (final Method m : adClass.getDeclaredMethods()) {
                if (m.getName().equals("setRewardAdInteractionListener")) {
                    hook(m).intercept(chain -> {
                        Object r = chain.proceed();
                        try {
                            if (!chain.getArgs().isEmpty()) {
                                Object l = chain.getArg(0);
                                if (l != null) hookListenerClass(l.getClass());
                            }
                        } catch (Throwable ignored) {}
                        return r;
                    });
                }
            }
            log(Log.INFO, TAG, "hook ad class: " + adClass.getName());
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "hookAdObject failed", t);
        }
    }

    private void hookListenerClass(final Class<?> listener) {
        if (listener == null || !hookedListeners.add(listener)) return;
        log(Log.INFO, TAG, "hook listener class: " + listener.getName());
        try {
            for (final Method m : listener.getDeclaredMethods()) {
                if (m.getName().equals("onAdShow")) {
                    hook(m).intercept(chain -> {
                        Object r = chain.proceed();
                        if (!Boolean.TRUE.equals(IN_FAKE.get())) {
                            log(Log.INFO, TAG, "onAdShow -> fake reward flow");
                            fakeFlow(chain.getThisObject());
                        }
                        return r;
                    });
                } else if (m.getName().equals("onRewardArrived")) {
                    hook(m).intercept(chain -> {
                        Object[] args = chain.getArgs().toArray(new Object[0]);
                        try {
                            for (Object a : args) {
                                if (a instanceof Bundle) {
                                    Bundle b = (Bundle) a;
                                    Object tid = b.get("transId");
                                    if (tid == null || tid.toString().trim().isEmpty() || "null".equals(tid.toString())) {
                                        b.putString("transId", newTransId());
                                    }
                                    if (!b.containsKey("isGroMoreServerSideVerify")) {
                                        b.putBoolean("isGroMoreServerSideVerify", true);
                                    }
                                    if (!b.containsKey("reward_extra_key_reward_amount")) {
                                        b.putInt("reward_extra_key_reward_amount", 1);
                                    }
                                }
                            }
                        } catch (Throwable ignored) {}
                        // Bundle was mutated in place; no need to pass a modified args array
                        // (passing boxed primitive args to proceed(Object[]) can fail on some API 101 builds).
                        Object r = chain.proceed();
                        if (!Boolean.TRUE.equals(IN_FAKE.get())) {
                            log(Log.INFO, TAG, "real onRewardArrived -> close ad");
                            call(chain.getThisObject(), "onSkippedVideo");
                            call(chain.getThisObject(), "onAdClose");
                            closeOrResumeAd();
                        }
                        return r;
                    });
                }
            }
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "hookListenerClass failed", t);
        }
    }

    private void fakeFlow(final Object listener) {
        if (listener == null || Boolean.TRUE.equals(IN_FAKE.get())) return;
        IN_FAKE.set(Boolean.TRUE);
        try {
            call(listener, "onAdVideoBarClick");
            Bundle b = buildBundle();
            call(listener, "onRewardArrived", false, 0, b);
            call(listener, "onVideoComplete");
            // Force the app's ad-flow state to success immediately. The backup API request keeps
            // running in its own coroutine and the response hook (getIsVerify) also forces FloorReward.
            forceFlow("FloorReward");
            log(Log.INFO, TAG, "fake callbacks sent, forced flow=" + currentFlowName());
            call(listener, "onSkippedVideo");
            call(listener, "onAdClose");
            closeAdNow();
            main.postDelayed(() -> IN_FAKE.set(Boolean.FALSE), 500);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "fakeFlow failed", t);
            IN_FAKE.set(Boolean.FALSE);
        }
    }

    private void forceFlow(String enumName) {
        try {
            Class<?> helper = Class.forName(CLS_HELPER, false, appCl);
            Field af = helper.getDeclaredField("a");
            af.setAccessible(true);
            Object inst = af.get(null);
            Class<?> flowCls = Class.forName("com.etalien.booster.entity.ETADFlow", false, appCl);
            Field ef = flowCls.getDeclaredField(enumName);
            ef.setAccessible(true);
            Object flow = ef.get(null);
            call(inst, "l", flow);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "forceFlow failed: " + t);
        }
    }

    private String currentFlowName() {
        try {
            Class<?> helper = Class.forName(CLS_HELPER, false, appCl);
            Field f = helper.getDeclaredField("g");
            f.setAccessible(true);
            Object flow = f.get(null);
            if (flow == null) return "null";
            Method name = flow.getClass().getMethod("name");
            return String.valueOf(name.invoke(flow));
        } catch (Throwable t) {
            return "unknown(" + t + ")";
        }
    }

    private void closeAdNow() {
        try {
            java.util.List<Activity> acts = allActivities();
            Activity ad = null;
            for (Activity a : acts) {
                String cn = a.getClass().getName();
                log(Log.INFO, TAG, "activity: " + cn + (a.isFinishing() ? " (finishing)" : ""));
                if (cn.startsWith(PKG)) continue;
                if (cn.contains("bytedance") || cn.contains("openadsdk") || cn.contains("TTFullScreen")
                        || cn.contains("Stub") || cn.contains("Ad")) {
                    ad = a;
                    break;
                }
            }
            if (ad == null) {
                for (Activity a : acts) {
                    if (!a.getClass().getName().startsWith(PKG)) { ad = a; break; }
                }
            }
            if (ad != null) {
                log(Log.INFO, TAG, "finishing ad activity: " + ad.getClass().getName());
                ad.finish();
            } else {
                log(Log.INFO, TAG, "no ad activity found, top=" + topActivityName());
                // Ad was rendered inside the app's own activity: refresh it manually.
                main.postDelayed(() -> {
                    try {
                        Activity top = topActivity();
                        if (top != null && top.getClass().getName().startsWith(PKG)) {
                            call(top, "onResume");
                        }
                    } catch (Throwable ignored) {}
                }, 450);
            }
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "closeAdNow failed", t);
        }
    }

    private static java.util.List<Activity> allActivities() {
        java.util.List<Activity> out = new java.util.ArrayList<Activity>();
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method cur = at.getDeclaredMethod("currentActivityThread");
            cur.setAccessible(true);
            Object thread = cur.invoke(null);
            if (thread == null) return out;
            Field mf = at.getDeclaredField("mActivities");
            mf.setAccessible(true);
            Map<?, ?> acts = (Map<?, ?>) mf.get(thread);
            for (Object rec : acts.values()) {
                try {
                    Field af = rec.getClass().getDeclaredField("activity");
                    af.setAccessible(true);
                    Object act = af.get(rec);
                    if (act instanceof Activity) {
                        Activity a = (Activity) act;
                        if (!a.isFinishing() && !a.isDestroyed()) out.add(a);
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return out;
    }

    private static String topActivityName() {
        Activity a = topActivity();
        return a == null ? "null" : a.getClass().getName();
    }

    private Object newListener(Object type, Object cb) throws Exception {
        if (listenerClass == null) {
            listenerClass = Class.forName(CLS_LISTENER, false, appCl);
        }
        Constructor<?> ctor = listenerClass.getDeclaredConstructor(rvtClass, fnClass);
        ctor.setAccessible(true);
        return ctor.newInstance(type, cb);
    }

    private void closeOrResumeAd() {
        main.postDelayed(() -> {
            try {
                Activity a = topActivity();
                if (a == null) return;
                String cn = a.getClass().getName();
                log(Log.INFO, TAG, "top activity: " + cn);
                if (cn.startsWith(PKG + ".")) {
                    call(a, "onResume");
                } else {
                    a.finish();
                }
            } catch (Throwable t) {
                log(Log.ERROR, TAG, "closeOrResumeAd failed", t);
            }
        }, 350);
    }

    private static Activity topActivity() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method cur = at.getDeclaredMethod("currentActivityThread");
            cur.setAccessible(true);
            Object thread = cur.invoke(null);
            if (thread == null) return null;
            Field mf = at.getDeclaredField("mActivities");
            mf.setAccessible(true);
            Map<?, ?> acts = (Map<?, ?>) mf.get(thread);
            Activity best = null;
            long bestTime = Long.MIN_VALUE;
            for (Object rec : acts.values()) {
                Field af = rec.getClass().getDeclaredField("activity");
                af.setAccessible(true);
                Object act = af.get(rec);
                if (!(act instanceof Activity)) continue;
                Activity a = (Activity) act;
                if (a.isFinishing() || a.isDestroyed()) continue;
                long t = 0;
                try {
                    Field tf = rec.getClass().getDeclaredField("lastVisibleTime");
                    tf.setAccessible(true);
                    t = tf.getLong(rec);
                } catch (Throwable ignored) {}
                if (best == null || t >= bestTime) {
                    best = a;
                    bestTime = t;
                }
            }
            return best;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object getField(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    private static void setStaticLong(Class<?> c, String name, long v) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        f.setLong(null, v);
    }

    private static void setStaticInt(Class<?> c, String name, int v) throws Exception {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        f.setInt(null, v);
    }

    private static Object call(Object target, String name, Object... args) {
        if (target == null) return null;
        try {
            Class<?> c = target.getClass();
            while (c != null) {
                for (Method m : c.getDeclaredMethods()) {
                    if (m.getName().equals(name) && m.getParameterTypes().length == args.length
                            && !Modifier.isAbstract(m.getModifiers())) {
                        m.setAccessible(true);
                        return m.invoke(target, args);
                    }
                }
                c = c.getSuperclass();
            }
        } catch (Throwable t) {
            Log.e(TAG, "call " + name + " failed: " + t);
        }
        return null;
    }
}
