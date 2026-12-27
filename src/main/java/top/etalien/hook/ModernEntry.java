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
    private static final ThreadLocal<Boolean> SDK_TRIGGERED = new ThreadLocal<Boolean>();
    private static final ThreadLocal<Boolean> AD_CLOSED = new ThreadLocal<Boolean>();
    private static volatile boolean FAKE_ACTIVE = false;
    /** Monotonic ad round id; a stale timer from a previous round must never act. */
    private static final java.util.concurrent.atomic.AtomicInteger ROUND =
            new java.util.concurrent.atomic.AtomicInteger(0);
    /** True once the SDK delivered a genuine (non-faked) reward callback. */
    private static volatile boolean REAL_REWARD_ARRIVED = false;
    /** True once an ad-network specific reward trigger has been fired for this round. */
    private static volatile boolean ADN_TRIGGER_FIRED = false;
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
                    SDK_TRIGGERED.set(Boolean.FALSE);
                    AD_CLOSED.set(Boolean.FALSE);
                    ROUND.incrementAndGet();
                    REAL_REWARD_ARRIVED = false;
                    ADN_TRIGGER_FIRED = false;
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

        // 6.5) Per-ad-network REAL reward triggers.
        // Each GroMore custom adapter exposes a "show" callback and a "reward" callback.
        // Firing the reward callback right after show makes the ad network run its own
        // reward verification / server-side report, so the server actually credits the time.
        installAdnTriggers(cl);

        // 7) Flow consumers: while a fake reward is in progress, never let the UI see failure
        // states (WaitReward/NoReward) and never show "获取奖励失败，请重试".
        try {
            final Class<?> flowCls = Class.forName("com.etalien.booster.entity.ETADFlow", false, cl);
            // RewardVideoHelper.l(ETADFlow) - also covers builds where the method name is different
            final Class<?> helper = Class.forName(CLS_HELPER, false, cl);
            for (Method m : helper.getDeclaredMethods()) {
                if (m.getParameterTypes().length == 1 && m.getParameterTypes()[0] == flowCls) {
                    hook(m).intercept(chain -> {
                        if (FAKE_ACTIVE) {
                            String n = enumName(chain.getArg(0));
                            if ("NoReward".equals(n) || "WaitReward".equals(n)) {
                                Object good = flowConstant(flowCls, "FloorReward");
                                if (good != null) return chain.proceed(new Object[]{good});
                            }
                        }
                        return chain.proceed();
                    });
                }
            }
            // MobleADTaskListAndProductActivity.P0(ETADFlow, boolean)
            hookFlowConsumer("com.etalien.booster.ui.MobleADTaskListAndProductActivity", cl, flowCls, 2);
            // PcHomeFragment / TranslateADFragment single-ETADFlow UI handlers
            hookFlowConsumer("com.etalien.booster.ui.PcHomeFragment", cl, flowCls, 1);
            hookFlowConsumer("com.etalien.booster.ui.TranslateADFragment", cl, flowCls, 1);
            log(Log.INFO, TAG, "flow consumer hooks installed");
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "hook flow consumers failed", t);
        }
    }

    private void hookFlowConsumer(String className, ClassLoader cl, final Class<?> flowCls, int paramCount) {
        try {
            Class<?> c = Class.forName(className, false, cl);
            for (final Method m : c.getDeclaredMethods()) {
                if (m.getParameterTypes().length != paramCount) continue;
                if (m.getParameterTypes()[0] != flowCls) continue;
                if (paramCount == 2 && m.getParameterTypes()[1] != boolean.class) continue;
                hook(m).intercept(chain -> {
                    if (FAKE_ACTIVE) {
                        String n = enumName(chain.getArg(0));
                        if (!"Reward".equals(n) && !"FloorReward".equals(n)) {
                            Object good = flowConstant(flowCls, "FloorReward");
                            if (good != null) {
                                if (paramCount == 1) return chain.proceed(new Object[]{good});
                                Object[] na = chain.getArgs().toArray(new Object[0]);
                                na[0] = good;
                                return chain.proceed(na);
                            }
                        }
                    }
                    return chain.proceed();
                });
            }
        } catch (Throwable t) {
            log(Log.INFO, TAG, "hookFlowConsumer " + className + " skipped: " + t);
        }
    }

    private static Object flowConstant(Class<?> flowCls, String name) {
        try {
            Field f = flowCls.getField(name);
            return f.get(null);
        } catch (Throwable t) {
            return null;
        }
    }

    private static String enumName(Object flow) {
        if (flow == null) return "null";
        try {
            return String.valueOf(flow.getClass().getMethod("name").invoke(flow));
        } catch (Throwable t) {
            return String.valueOf(flow);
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
                        final Object target = chain.getThisObject();
                        if (!Boolean.TRUE.equals(IN_FAKE.get()) && !Boolean.TRUE.equals(SDK_TRIGGERED.get())) {
                            SDK_TRIGGERED.set(Boolean.TRUE);
                            final int token = ROUND.incrementAndGet();
                            REAL_REWARD_ARRIVED = false;
                            ADN_TRIGGER_FIRED = false;
                            boolean ok = triggerSdkReward();
                            log(Log.INFO, TAG, "onAdShow round=" + token + " triggerSdkReward=" + ok);
                            main.postDelayed(() -> {
                                try {
                                    if (ROUND.get() != token) {
                                        log(Log.INFO, TAG, "stale round " + token + " (now " + ROUND.get() + "), skip");
                                        return;
                                    }
                                    if (REAL_REWARD_ARRIVED) {
                                        log(Log.INFO, TAG, "real reward already arrived, skip fallback");
                                        return;
                                    }
                                    if (Boolean.TRUE.equals(AD_CLOSED.get())) return;
                                    String flow = currentFlowName();
                                    log(Log.INFO, TAG, "post-check round=" + token + " flow=" + flow
                                            + " adnTrigger=" + ADN_TRIGGER_FIRED);
                                    if ("Reward".equals(flow) || "FloorReward".equals(flow)) {
                                        AD_CLOSED.set(Boolean.TRUE);
                                        call(target, "onSkippedVideo");
                                        call(target, "onAdClose");
                                        closeAdNow();
                                    } else {
                                        // No ad-network reward trigger matched this round.
                                        // Do NOT fake a success: a faked callback shows "成功" but the
                                        // server never credits the time. Let the ad keep playing so the
                                        // ad network can deliver its genuine reward callback.
                                        log(Log.INFO, TAG, "no adn trigger for this network -> "
                                                + "letting the ad play out for a genuine reward");
                                    }
                                } catch (Throwable t) {
                                    log(Log.ERROR, TAG, "post-SDK-reward check failed", t);
                                }
                            }, 3500);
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
                        boolean genuine = false;
                        try {
                            for (Object a : args) {
                                if (a instanceof Bundle) {
                                    Bundle b = (Bundle) a;
                                    String adn = b.getString("adnName");
                                    genuine = (adn != null && !"pangle".equals(adn))
                                            || b.containsKey("reward_extra_key_reward_name");
                                }
                            }
                        } catch (Throwable ignored) {}
                        if (genuine && !Boolean.TRUE.equals(IN_FAKE.get())) {
                            REAL_REWARD_ARRIVED = true;
                            log(Log.INFO, TAG, "GENUINE reward callback arrived (adn verified)");
                        }
                        Object r = chain.proceed();
                        if (!Boolean.TRUE.equals(IN_FAKE.get()) && !Boolean.TRUE.equals(AD_CLOSED.get())) {
                            AD_CLOSED.set(Boolean.TRUE);
                            log(Log.INFO, TAG, "real onRewardArrived -> close ad");
                            call(chain.getThisObject(), "onSkippedVideo");
                            call(chain.getThisObject(), "onAdClose");
                            closeAdNow();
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
        FAKE_ACTIVE = true;
        main.postDelayed(() -> FAKE_ACTIVE = false, 15000);
        try {
            call(listener, "onAdVideoBarClick");
            Bundle b = buildBundle();
            call(listener, "onRewardArrived", false, 0, b);
            call(listener, "onVideoComplete");
            // Force the app's ad-flow state to success immediately. The backup API request keeps
            // running in its own coroutine and the response hook (getIsVerify) also forces FloorReward.
            forceFlow("FloorReward");
            log(Log.INFO, TAG, "fake callbacks sent, forced flow=" + currentFlowName());
            AD_CLOSED.set(Boolean.TRUE);
            call(listener, "onSkippedVideo");
            call(listener, "onAdClose");
            closeAdNow();
            main.postDelayed(() -> IN_FAKE.set(Boolean.FALSE), 500);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "fakeFlow failed", t);
            IN_FAKE.set(Boolean.FALSE);
        }
    }

    /**
     * Ask the Pangle SDK itself to run its reward verification/report flow early instead of
     * faking the app callback. In Pangle 3.17.x this is TTRewardVideoActivity.q(int).
     */
    private boolean triggerSdkReward() {
        try {
            for (Activity a : allActivities()) {
                String cn = a.getClass().getName();
                boolean pangle = cn.contains("TTRewardVideoActivity")
                        || cn.contains("byazt")
                        || cn.contains("Stub_Standard")
                        || cn.contains("pangle")
                        || cn.contains("TTFullScreen");
                if (!pangle) continue;
                // TTRewardVideoActivity.q(int) is the Pangle reward entry: it builds trans_id,
                // posts the reward report to Pangle and then fires onRewardArrived.
                Method q = findMethodInHierarchy(a.getClass(), "q", int.class);
                if (q == null) {
                    log(Log.INFO, TAG, "pangle reward entry q(int) not found on " + cn);
                    continue;
                }
                q.setAccessible(true);
                try {
                    q.invoke(a, 0);
                    log(Log.INFO, TAG, "invoked pangle reward entry " + cn + ".q(0)");
                    return true;
                } catch (Throwable t) {
                    log(Log.ERROR, TAG, "pangle q(0) invoke failed on " + cn, t);
                }
            }
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "triggerSdkReward failed", t);
        }
        return false;
    }

    private static Method findMethodInHierarchy(Class<?> start, String name, Class<?> param) {
        Class<?> c = start;
        while (c != null && c != Object.class) {
            try {
                for (Method m : c.getDeclaredMethods()) {
                    if (m.getName().equals(name) && m.getParameterTypes().length == 1
                            && m.getParameterTypes()[0] == param) {
                        return m;
                    }
                }
            } catch (Throwable ignored) {}
            c = c.getSuperclass();
        }
        return null;
    }

    /**
     * Install show -> reward triggers for every GroMore custom adapter we know about.
     * The reward callback is what each ad network uses to run its own reward verification
     * and server-side report; firing it early is what makes the server credit the time.
     */
    private void installAdnTriggers(ClassLoader cl) {
        // 灵叶 / PTG (sdk 7007): FWSDK$7$1.onRewardVerify builds the signed reward request
        // and calls the linye reward service, then reports the reward to GroMore.
        hookShowThenReward(cl, "cj.mobile.ad.FWSDK$7$1", "onAdShow", "onRewardVerify");
        // 贝子 (sdk 4335)
        hookShowThenReward(cl, "com.bytedance.msdk.adapter.beizi.BeiZiCustomRewardVideoLoader$1$1",
                "onRewardedVideoAdShown", "onRewarded");
        // 优量汇 GDT (GroMore adapter, obfuscated)
        hookShowThenReward(cl, "v0.q$a", "onADShow", "onReward");
        // 穿山甲 Pangle 自定义适配
        hookShowThenReward(cl, "com.octopus.ad.gromore.OctopusRewardLoader$1$1",
                "onRewardVideoAdShown", "onRewarded");
        // 灵叶 second path: GroMore adapter listener (covers builds where FWSDK$7$1 is not used)
        hookShowThenReward(cl, "cj.mobile.help.gromore.LYRewardLoader$2", "onShow", "onReward");
        // 快手 KS: 跳转类广告（"看10秒拿奖励"），需要单独捕获 listener 后触发 onRewardVerify
        hookKsTrigger(cl);
    }

    private volatile Object ksListener;

    /**
     * 快手 KS 的 GroMore bridge (u0.m$b)：
     *   h()  -> 创建并注册 KsRewardVideoAd$RewardAdInteractionListener (u0.m$b$d$a)
     *   i(Activity) -> showRewardVideoAd
     * KS 的跳转类广告要求观看 10 秒或点击跳转才发奖励，这里在展示后直接触发 onRewardVerify。
     */
    private void hookKsTrigger(ClassLoader cl) {
        try {
            final Class<?> bridge = Class.forName("u0.m$b", false, cl);
            int installed = 0;
            for (final Method m : bridge.getDeclaredMethods()) {
                String n = m.getName();
                int pc = m.getParameterTypes().length;
                if (n.equals("h") && pc == 0) {
                    hook(m).intercept(chain -> {
                        Object r = chain.proceed();
                        try {
                            Object self = chain.getThisObject();
                            if (self != null) ksListener = findKsListener(self);
                            log(Log.INFO, TAG, "ks listener captured: " + ksListener);
                        } catch (Throwable t) {
                            log(Log.ERROR, TAG, "ks listener capture failed", t);
                        }
                        return r;
                    });
                    installed++;
                } else if (n.equals("i") && pc == 1) {
                    hook(m).intercept(chain -> {
                        Object r = chain.proceed();
                        final Object l = ksListener;
                        if (l != null) {
                            main.postDelayed(() -> {
                                try {
                                    for (Method mm : l.getClass().getDeclaredMethods()) {
                                        if (mm.getName().equals("onRewardVerify")
                                                && mm.getParameterTypes().length == 0) {
                                            mm.setAccessible(true);
                                            mm.invoke(l);
                                            ADN_TRIGGER_FIRED = true;
                                            log(Log.INFO, TAG, "adn reward triggered: ks onRewardVerify");
                                            return;
                                        }
                                    }
                                    log(Log.INFO, TAG, "ks onRewardVerify not found on " + l.getClass().getName());
                                } catch (Throwable t) {
                                    log(Log.ERROR, TAG, "ks reward trigger failed", t);
                                }
                            }, 400);
                        }
                        return r;
                    });
                    installed++;
                }
            }
            log(Log.INFO, TAG, "ks trigger installed (" + installed + " methods)");
        } catch (Throwable t) {
            log(Log.INFO, TAG, "ks trigger skipped: " + t);
        }
    }

    /** Walk the bridge object's fields looking for the KS reward interaction listener instance. */
    private Object findKsListener(Object bridge) {
        try {
            for (Field f : bridge.getClass().getDeclaredFields()) {
                f.setAccessible(true);
                Object v;
                try { v = f.get(bridge); } catch (Throwable ignored) { continue; }
                if (v == null) continue;
                String cn = v.getClass().getName();
                if (cn.endsWith("$a") && cn.contains("m$b$d")) return v;
                // one level deeper: u0.m$b$d holds the listener in its own field
                for (Field f2 : v.getClass().getDeclaredFields()) {
                    f2.setAccessible(true);
                    Object v2;
                    try { v2 = f2.get(v); } catch (Throwable ignored) { continue; }
                    if (v2 == null) continue;
                    String cn2 = v2.getClass().getName();
                    if (cn2.endsWith("$a") && cn2.contains("m$b$d")) return v2;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private void hookShowThenReward(ClassLoader cl, String className, String showMethod, String rewardMethod) {
        try {
            final Class<?> c = Class.forName(className, false, cl);
            for (final Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(showMethod)) continue;
                hook(m).intercept(chain -> {
                    Object r = chain.proceed();
                    final Object self = chain.getThisObject();
                    if (self != null) {
                        main.postDelayed(() -> invokeAdnReward(self, rewardMethod), 300);
                    }
                    return r;
                });
                log(Log.INFO, TAG, "adn trigger installed: " + className + "." + showMethod
                        + " -> " + rewardMethod);
                return;
            }
            log(Log.INFO, TAG, "adn trigger: " + showMethod + " not found on " + className);
        } catch (Throwable t) {
            log(Log.INFO, TAG, "adn trigger skipped " + className + ": " + t);
        }
    }

    private void invokeAdnReward(Object self, String rewardMethod) {
        try {
            for (Method mm : self.getClass().getDeclaredMethods()) {
                if (!mm.getName().equals(rewardMethod)) continue;
                Class<?>[] ps = mm.getParameterTypes();
                Object[] argv = buildAdnRewardArgs(ps);
                if (argv == null) continue;
                mm.setAccessible(true);
                mm.invoke(self, argv);
                ADN_TRIGGER_FIRED = true;
                log(Log.INFO, TAG, "adn reward triggered: " + self.getClass().getName()
                        + "." + rewardMethod);
                return;
            }
            log(Log.INFO, TAG, "adn reward method not found: " + rewardMethod
                    + " on " + self.getClass().getName());
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "adn reward trigger failed: " + rewardMethod, t);
        }
    }

    private Object[] buildAdnRewardArgs(Class<?>[] ps) {
        if (ps.length == 0) return new Object[0];
        if (ps.length == 2 && ps[0] == boolean.class) return new Object[]{Boolean.TRUE, null};
        if (ps.length == 1 && Map.class.isAssignableFrom(ps[0])) {
            Map<String, Object> map = new java.util.HashMap<String, Object>();
            map.put("transId", newTransId());
            return new Object[]{map};
        }
        // LYRewardLoader$2.onReward(String transId)
        if (ps.length == 1 && ps[0] == String.class) return new Object[]{newTransId()};
        return null;
    }

    private void forceFlow(String enumName) {
        try {
            Class<?> helper = Class.forName(CLS_HELPER, false, appCl);
            Field af = helper.getDeclaredField("a");
            af.setAccessible(true);
            Object inst = af.get(null);
            Class<?> flowCls = Class.forName("com.etalien.booster.entity.ETADFlow", false, appCl);
            Object flow = flowConstant(flowCls, enumName);
            if (flow == null) {
                log(Log.ERROR, TAG, "forceFlow: enum " + enumName + " not found");
                return;
            }
            // find setter by signature (name may differ between 3.17.x builds)
            Method setter = null;
            for (Method m : helper.getDeclaredMethods()) {
                if (m.getParameterTypes().length == 1 && m.getParameterTypes()[0] == flowCls) {
                    setter = m;
                    break;
                }
            }
            if (setter != null) {
                setter.setAccessible(true);
                setter.invoke(inst, flow);
                log(Log.INFO, TAG, "forceFlow via " + setter.getName());
            } else {
                Field gf = helper.getDeclaredField("g");
                gf.setAccessible(true);
                gf.set(null, flow);
                log(Log.INFO, TAG, "forceFlow via static field g");
            }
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
