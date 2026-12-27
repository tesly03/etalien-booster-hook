package top.etalien.hook;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Standalone LSPosed/Xposed module for 外星仔加速器 (com.etalien.booster) 3.17.x.
 * Only implements the 外星仔 booster feature set: 免广告领时长.
 */
public class MainHook implements IXposedHookLoadPackage {

    private static final String PKG = "com.etalien.booster";
    private static final String CLS_HELPER = "com.etalien.booster.tools.RewardVideoHelper";
    private static final String CLS_LISTENER = "com.etalien.booster.tools.RewardVideoHelper$loadRewardVideoAd$2$onRewardVideoCached$1";
    private static final String CLS_LOADER2 = "com.etalien.booster.tools.RewardVideoHelper$loadRewardVideoAd$2";
    private static final String CLS_BACKUP_RESP = "com.etalien.booster.ebooster.core.apis.client.account.PcAdCallbackBackupResponse";
    private static final String ETAD_FLOW = "com.etalien.booster.entity.ETADFlow";

    private static final ThreadLocal<Boolean> IN_FAKE = new ThreadLocal<Boolean>();
    private static final ThreadLocal<Boolean> LOAD_FAKED = new ThreadLocal<Boolean>();
    private static final java.util.Set<Class<?>> HOOKED_LISTENER_CLASSES =
            java.util.Collections.synchronizedSet(new java.util.HashSet<Class<?>>());
    private static final java.util.Set<Class<?>> HOOKED_AD_CLASSES =
            java.util.Collections.synchronizedSet(new java.util.HashSet<Class<?>>());
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static void log(String msg) {
        XposedBridge.log("[EtBoosterHook] " + msg);
    }

    private static Class<?> findClassSafe(String name, ClassLoader cl) {
        try { return XposedHelpers.findClass(name, cl); } catch (Throwable t) { log("class not found: " + name + " (" + t + ")"); return null; }
    }

    private static Object getStaticFieldSafe(Class<?> c, String name) {
        try { return XposedHelpers.getStaticObjectField(c, name); } catch (Throwable t) { return null; }
    }

    private static Object callSafe(Object target, String method, Object... args) {
        try { return XposedHelpers.callMethod(target, method, args); } catch (Throwable t) { log("call " + method + " err: " + t); return null; }
    }

    private static String newTransId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(new Date());
    }

    private static Bundle buildBundle() {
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
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!PKG.equals(lpparam.packageName)) return;
        ClassLoader cl = lpparam.classLoader;
        log("installing hooks in " + lpparam.processName);
        hookRewardHelper(cl);
        hookListener(cl);
        hookLoadFailure(cl);
        hookBackupResponse(cl);
        hookPrefs(cl);
        hookConfig(cl);
        log("hooks installed");
    }

    private void hookRewardHelper(final ClassLoader cl) {
        final Class<?> helper = findClassSafe(CLS_HELPER, cl);
        if (helper == null) return;
        final Class<?> rvt = findClassSafe("com.etalien.booster.entity.RewardVideoType", cl);
        final Class<?> fn = findClassSafe("kotlin.jvm.functions.Function1", cl);
        if (rvt != null && fn != null) {
            try {
                XposedHelpers.findAndHookMethod(helper, "i", Activity.class, rvt, fn, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        // bypass 30s interval / daily limiter state before loadRewardVideoAd runs
                        try { XposedHelpers.setStaticLongField(helper, "k", 0L); } catch (Throwable ignored) {}
                        try { XposedHelpers.setStaticIntField(helper, "l", 0); } catch (Throwable ignored) {}
                        LOAD_FAKED.set(Boolean.FALSE);
                    }
                });
            } catch (Throwable t) { log("hook load err: " + t); }
        }
        try {
            XposedHelpers.findAndHookMethod(helper, "h", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) { param.setResult(true); }
            });
        } catch (Throwable t) { log("hook h err: " + t); }
    }

    private void hookListener(final ClassLoader cl) {
        final Class<?> listener = findClassSafe(CLS_LISTENER, cl);
        if (listener != null) hookListenerClass(listener);
    }

    /** Dynamically hook a RewardAdInteractionListener implementation class. */
    private void hookListenerClass(final Class<?> listener) {
        if (listener == null || !HOOKED_LISTENER_CLASSES.add(listener)) return;
        log("hook listener class: " + listener.getName());

        try {
            XposedBridge.hookAllMethods(listener, "onAdShow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(IN_FAKE.get())) return;
                    log("onAdShow -> fake reward flow");
                    fakeFlow(param.thisObject);
                }
            });
        } catch (Throwable t) { log("hook onAdShow err: " + t); }

        try {
            XposedBridge.hookAllMethods(listener, "onRewardArrived", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args.length >= 3 && param.args[2] instanceof Bundle) {
                            Bundle b = (Bundle) param.args[2];
                            Object tid = b.get("transId");
                            if (tid == null || tid.toString().trim().isEmpty() || "null".equals(tid.toString())) {
                                b.putString("transId", newTransId());
                            }
                            if (!b.containsKey("isGroMoreServerSideVerify")) b.putBoolean("isGroMoreServerSideVerify", true);
                            if (!b.containsKey("reward_extra_key_reward_amount")) b.putInt("reward_extra_key_reward_amount", 1);
                        }
                    } catch (Throwable ignored) {}
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(IN_FAKE.get())) return;
                    log("real onRewardArrived -> close ad");
                    callSafe(param.thisObject, "onSkippedVideo");
                    callSafe(param.thisObject, "onAdClose");
                    closeOrResumeAd();
                }
            });
        } catch (Throwable t) { log("hook onRewardArrived err: " + t); }
    }

    private void hookLoadFailure(final ClassLoader cl) {
        final Class<?> loader2 = findClassSafe(CLS_LOADER2, cl);
        final Class<?> listener = findClassSafe(CLS_LISTENER, cl);
        if (loader2 == null || listener == null) return;
        try {
            // Whenever the app receives a loaded TTRewardVideoAd, hook the concrete ad class setter so
            // the listener class is discovered even if its generated name differs in another 3.17.x build.
            XposedBridge.hookAllMethods(loader2, "onRewardVideoCached", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        for (Object arg : param.args) {
                            if (arg != null && arg.getClass().getName().startsWith("com.bytedance.sdk.openadsdk")) {
                                hookAdObject(arg);
                            }
                        }
                    } catch (Throwable ignored) {}
                }
            });
        } catch (Throwable t) { log("hook onRewardVideoCached err: " + t); }
        try {
            XposedBridge.hookAllMethods(loader2, "onError", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    if (Boolean.TRUE.equals(LOAD_FAKED.get())) return;
                    try {
                        Object type = XposedHelpers.getObjectField(param.thisObject, "a");
                        Object cb = XposedHelpers.getObjectField(param.thisObject, "b");
                        LOAD_FAKED.set(Boolean.TRUE);
                        param.setResult(null);
                        log("ad load failed -> synthetic reward");
                        Object l = XposedHelpers.newInstance(listener, type, cb);
                        XposedHelpers.callMethod(l, "onAdShow");
                    } catch (Throwable t) { log("loadFailure fake err: " + t); }
                }
            });
        } catch (Throwable t) { log("hook onError err: " + t); }
    }

    private void hookAdObject(final Object ad) {
        try {
            final Class<?> adClass = ad.getClass();
            if (!HOOKED_AD_CLASSES.add(adClass)) return;
            XposedBridge.hookAllMethods(adClass, "setRewardAdInteractionListener", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (param.args.length > 0 && param.args[0] != null) {
                            hookListenerClass(param.args[0].getClass());
                        }
                    } catch (Throwable ignored) {}
                }
            });
            log("hook ad class: " + adClass.getName());
        } catch (Throwable t) { log("hookAdObject err: " + t); }
    }

    private void hookBackupResponse(final ClassLoader cl) {
        final Class<?> resp = findClassSafe(CLS_BACKUP_RESP, cl);
        if (resp == null) return;
        try {
            XposedBridge.hookAllMethods(resp, "getIsVerify", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    param.setResult(true);
                }
            });
            log("getIsVerify hook installed");
        } catch (Throwable t) { log("hook getIsVerify err: " + t); }
    }

    private void hookPrefs(final ClassLoader cl) {
        final Class<?> prefs = findClassSafe("k2.b", cl);
        if (prefs == null) return;
        try {
            XposedBridge.hookAllMethods(prefs, "d", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args.length >= 1 && "REWARD_DAILY_COUNT".equals(String.valueOf(param.args[0]))) {
                        param.setResult(0);
                    }
                }
            });
            XposedBridge.hookAllMethods(prefs, "g", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args.length >= 1 && "REWARD_DATE".equals(String.valueOf(param.args[0]))) {
                        param.setResult(today());
                    }
                }
            });
            log("prefs hooks installed");
        } catch (Throwable t) { log("hook prefs err: " + t); }
    }

    private void hookConfig(final ClassLoader cl) {
        final Class<?> a = findClassSafe("com.etalien.booster.a", cl);
        if (a == null) return;
        try {
            XposedBridge.hookAllMethods(a, "d", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args.length == 0) param.setResult(10000);
                }
            });
        } catch (Throwable t) { log("hook config err: " + t); }
    }

    private void fakeFlow(final Object listener) {
        if (listener == null || Boolean.TRUE.equals(IN_FAKE.get())) return;
        IN_FAKE.set(Boolean.TRUE);
        try {
            callSafe(listener, "onAdVideoBarClick");
            Bundle b = buildBundle();
            XposedHelpers.callMethod(listener, "onRewardArrived", false, 0, b);
            callSafe(listener, "onVideoComplete");
            callSafe(listener, "onSkippedVideo");
            callSafe(listener, "onAdClose");
            closeOrResumeAd();
        } catch (Throwable t) {
            log("fakeFlow err: " + t);
        } finally {
            IN_FAKE.set(Boolean.FALSE);
        }
    }

    private void closeOrResumeAd() {
        MAIN.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    final Activity a = topActivity();
                    if (a == null) return;
                    String cn = a.getClass().getName();
                    log("top activity: " + cn);
                    if (cn.startsWith(PKG + ".")) {
                        // ad was displayed inside the app's own activity; refresh the page instead of closing it
                        try { XposedHelpers.callMethod(a, "onResume"); } catch (Throwable ignored) {}
                    } else {
                        a.finish();
                    }
                } catch (Throwable t) { log("closeOrResumeAd err: " + t); }
            }
        }, 350);
    }

    private static Activity topActivity() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object thread = XposedHelpers.callStaticMethod(at, "currentActivityThread");
            if (thread == null) return null;
            Map<?, ?> acts = (Map<?, ?>) XposedHelpers.getObjectField(thread, "mActivities");
            Activity best = null;
            long bestTime = Long.MIN_VALUE;
            for (Object rec : acts.values()) {
                Object act = XposedHelpers.getObjectField(rec, "activity");
                if (!(act instanceof Activity)) continue;
                Activity a = (Activity) act;
                if (a.isFinishing() || a.isDestroyed()) continue;
                long t = 0;
                try { t = XposedHelpers.getLongField(rec, "lastVisibleTime"); } catch (Throwable ignored) {}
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
}
