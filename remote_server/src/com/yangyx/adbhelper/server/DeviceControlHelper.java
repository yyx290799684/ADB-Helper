package com.yangyx.adbhelper.server;

import android.content.Context;
import android.media.AudioManager;
import android.os.Build;
import android.os.IBinder;
import android.os.Looper;

import java.lang.reflect.Method;

/**
 * 远端系统控制辅助类（通过 app_process 以 shell 身份调用真实系统服务，避免无效的 shell 子命令或伪造 Settings）。
 * 用法:
 *   CLASSPATH=/data/local/tmp/adbhelper_app_server.jar app_process / com.yangyx.adbhelper.server.DeviceControlHelper get-ringer-mode
 *   CLASSPATH=/data/local/tmp/adbhelper_app_server.jar app_process / com.yangyx.adbhelper.server.DeviceControlHelper set-ringer-mode <0|1|2>
 */
public final class DeviceControlHelper {

    private static final String SHELL_PKG = "com.android.shell";

    private DeviceControlHelper() {}

    public static void main(String[] args) {
        if (args == null || args.length == 0) {
            System.err.println("CTRL_ERROR:Missing command");
            System.exit(1);
            return;
        }

        try {
            prepareLooper();
            exemptHiddenApis();

            Context sysContext = obtainSystemContext();
            if (sysContext == null) {
                System.err.println("CTRL_ERROR:Failed to obtain system Context");
                System.exit(2);
                return;
            }

            Context shellContext = createShellContext(sysContext);
            Context effectiveContext = shellContext != null ? shellContext : sysContext;
            AudioManager am = (AudioManager) effectiveContext.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) {
                System.err.println("CTRL_ERROR:AudioManager is null");
                System.exit(3);
                return;
            }

            String cmd = args[0].trim();
            if ("get-ringer-mode".equals(cmd)) {
                int mode = am.getRingerMode();
                System.out.println("RINGER_MODE=" + mode);
                System.out.println("OK=true");
                System.out.flush();
                System.exit(0);
                return;
            }

            if ("set-ringer-mode".equals(cmd)) {
                if (args.length < 2) {
                    System.err.println("CTRL_ERROR:Missing target ringer mode (0/1/2)");
                    System.exit(1);
                    return;
                }
                int targetMode;
                try {
                    targetMode = Integer.parseInt(args[1].trim());
                } catch (NumberFormatException nfe) {
                    System.err.println("CTRL_ERROR:Invalid target mode: " + args[1]);
                    System.exit(1);
                    return;
                }
                if (targetMode != AudioManager.RINGER_MODE_SILENT
                        && targetMode != AudioManager.RINGER_MODE_VIBRATE
                        && targetMode != AudioManager.RINGER_MODE_NORMAL) {
                    System.err.println("CTRL_ERROR:Unsupported ringer mode: " + targetMode);
                    System.exit(1);
                    return;
                }

                handleSetRingerMode(am, shellContext != null, targetMode);
                return;
            }

            System.err.println("CTRL_ERROR:Unknown command: " + cmd);
            System.exit(1);
        } catch (Throwable t) {
            System.err.println("CTRL_ERROR:" + t.getClass().getSimpleName() + ":" + t.getMessage());
            t.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private static void handleSetRingerMode(AudioManager am, boolean hasShellContext, int targetMode) {
        Object iAudioService = getAudioServiceProxy();
        String lastError = null;

        // 1. 优先尝试 setRingerModeInternal（系统音量条/快捷面板同款接口，无需额外 DND 权限且不连带误开勿扰）
        if (iAudioService != null) {
            try {
                Method m = iAudioService.getClass().getMethod("setRingerModeInternal", int.class, String.class);
                m.invoke(iAudioService, targetMode, SHELL_PKG);
                sleepQuietly(40L);
            } catch (Throwable t) {
                lastError = unwrapError(t);
            }
        }

        int actual = am.getRingerMode();

        // 2. 若未达到目标状态，尝试授权限流并调用 setRingerModeExternal / AudioManager.setRingerMode
        if (actual != targetMode) {
            tryGrantShellNotificationPolicyAccess();
            if (iAudioService != null) {
                try {
                    Method m = iAudioService.getClass().getMethod("setRingerModeExternal", int.class, String.class);
                    m.invoke(iAudioService, targetMode, SHELL_PKG);
                    sleepQuietly(40L);
                } catch (Throwable t) {
                    lastError = unwrapError(t);
                }
            }
            actual = am.getRingerMode();
            if (actual != targetMode && hasShellContext) {
                try {
                    am.setRingerMode(targetMode);
                    sleepQuietly(40L);
                } catch (Throwable t) {
                    lastError = unwrapError(t);
                }
                actual = am.getRingerMode();
            }
        }

        // 3. 目标为静音(0)但仍处于正常响铃(2)时：尝试静音铃声/通知音流，或回退到振动静音模式(1)
        if (targetMode == AudioManager.RINGER_MODE_SILENT && actual == AudioManager.RINGER_MODE_NORMAL) {
            if (Build.VERSION.SDK_INT >= 23) {
                adjustMuteViaProxyOrManager(am, hasShellContext, iAudioService, AudioManager.STREAM_RING, AudioManager.ADJUST_MUTE);
                adjustMuteViaProxyOrManager(am, hasShellContext, iAudioService, AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_MUTE);
                sleepQuietly(40L);
                actual = am.getRingerMode();
            }

            if (actual == AudioManager.RINGER_MODE_NORMAL) {
                // 部分机型无 DND 策略权限时不允许直接置 0，但允许置 1 (RINGER_MODE_VIBRATE)
                if (iAudioService != null) {
                    try {
                        Method m = iAudioService.getClass().getMethod("setRingerModeInternal", int.class, String.class);
                        m.invoke(iAudioService, AudioManager.RINGER_MODE_VIBRATE, SHELL_PKG);
                        sleepQuietly(30L);
                    } catch (Throwable ignored) {}
                    if (am.getRingerMode() == AudioManager.RINGER_MODE_NORMAL) {
                        try {
                            Method m = iAudioService.getClass().getMethod("setRingerModeExternal", int.class, String.class);
                            m.invoke(iAudioService, AudioManager.RINGER_MODE_VIBRATE, SHELL_PKG);
                            sleepQuietly(30L);
                        } catch (Throwable ignored) {}
                    }
                }
                if (am.getRingerMode() == AudioManager.RINGER_MODE_NORMAL && hasShellContext) {
                    try {
                        am.setRingerMode(AudioManager.RINGER_MODE_VIBRATE);
                        sleepQuietly(30L);
                    } catch (Throwable ignored) {}
                }
                actual = am.getRingerMode();
            }
        }

        // 4. 目标为正常响铃(2)时：确保铃声与通知音流也解除静音（且当铃声音量为 0 导致无法退出静音时恢复最小可听音量）
        if (targetMode == AudioManager.RINGER_MODE_NORMAL) {
            if (Build.VERSION.SDK_INT >= 23) {
                try {
                    if (am.isStreamMute(AudioManager.STREAM_RING)) {
                        adjustMuteViaProxyOrManager(am, hasShellContext, iAudioService, AudioManager.STREAM_RING, AudioManager.ADJUST_UNMUTE);
                    }
                    if (am.isStreamMute(AudioManager.STREAM_NOTIFICATION)) {
                        adjustMuteViaProxyOrManager(am, hasShellContext, iAudioService, AudioManager.STREAM_NOTIFICATION, AudioManager.ADJUST_UNMUTE);
                    }
                } catch (Throwable ignored) {}
            }
            actual = am.getRingerMode();
            if (actual != AudioManager.RINGER_MODE_NORMAL) {
                try {
                    if (am.getStreamVolume(AudioManager.STREAM_RING) <= 0) {
                        int maxVol = am.getStreamMaxVolume(AudioManager.STREAM_RING);
                        int restoreVol = Math.max(1, maxVol / 3);
                        if (hasShellContext) {
                            am.setStreamVolume(AudioManager.STREAM_RING, restoreVol, 0);
                        } else if (iAudioService != null) {
                            Method m = iAudioService.getClass().getMethod("setStreamVolume", int.class, int.class, int.class, String.class);
                            m.invoke(iAudioService, AudioManager.STREAM_RING, restoreVol, 0, SHELL_PKG);
                        }
                    }
                    if (iAudioService != null) {
                        Method m = iAudioService.getClass().getMethod("setRingerModeInternal", int.class, String.class);
                        m.invoke(iAudioService, AudioManager.RINGER_MODE_NORMAL, SHELL_PKG);
                        sleepQuietly(40L);
                    }
                } catch (Throwable t) {
                    lastError = unwrapError(t);
                }
                actual = am.getRingerMode();
            }
        }

        boolean ok = (targetMode == AudioManager.RINGER_MODE_NORMAL && actual == AudioManager.RINGER_MODE_NORMAL)
                || (targetMode != AudioManager.RINGER_MODE_NORMAL && (actual == AudioManager.RINGER_MODE_SILENT || actual == AudioManager.RINGER_MODE_VIBRATE));

        System.out.println("RINGER_MODE=" + actual);
        System.out.println("OK=" + ok);
        if (!ok && lastError != null && !lastError.isEmpty()) {
            System.out.println("ERR=" + lastError);
        }
        System.out.flush();
        System.exit(ok ? 0 : 4);
    }

    private static void adjustMuteViaProxyOrManager(
            AudioManager am,
            boolean hasShellContext,
            Object iAudioService,
            int streamType,
            int direction
    ) {
        if (hasShellContext) {
            try {
                am.adjustStreamVolume(streamType, direction, 0);
                return;
            } catch (Throwable ignored) {}
        }
        if (iAudioService != null) {
            try {
                Method m = iAudioService.getClass().getMethod("adjustStreamVolume", int.class, int.class, int.class, String.class);
                m.invoke(iAudioService, streamType, direction, 0, SHELL_PKG);
            } catch (Throwable ignored) {}
        }
    }

    private static Object getAudioServiceProxy() {
        try {
            Class<?> smClass = Class.forName("android.os.ServiceManager");
            Method getService = smClass.getMethod("getService", String.class);
            IBinder binder = (IBinder) getService.invoke(null, Context.AUDIO_SERVICE);
            if (binder == null) return null;
            Class<?> stubClass = Class.forName("android.media.IAudioService$Stub");
            Method asInterface = stubClass.getMethod("asInterface", IBinder.class);
            return asInterface.invoke(null, binder);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void tryGrantShellNotificationPolicyAccess() {
        try {
            Class<?> smClass = Class.forName("android.os.ServiceManager");
            Method getService = smClass.getMethod("getService", String.class);
            IBinder binder = (IBinder) getService.invoke(null, Context.NOTIFICATION_SERVICE);
            if (binder == null) return;
            Class<?> stubClass = Class.forName("android.app.INotificationManager$Stub");
            Object iNm = stubClass.getMethod("asInterface", IBinder.class).invoke(null, binder);
            if (iNm == null) return;
            Method m = iNm.getClass().getMethod("setNotificationPolicyAccessGranted", String.class, boolean.class);
            m.invoke(iNm, SHELL_PKG, true);
        } catch (Throwable ignored) {
        }
    }

    private static Context createShellContext(Context sysContext) {
        try {
            return sysContext.createPackageContext(SHELL_PKG, Context.CONTEXT_IGNORE_SECURITY);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void prepareLooper() {
        try {
            if (Looper.getMainLooper() == null) {
                Looper.prepareMainLooper();
            }
        } catch (Throwable ignored) {
        }
    }

    private static void exemptHiddenApis() {
        if (Build.VERSION.SDK_INT < 28) return;
        try {
            Method forName = Class.class.getDeclaredMethod("forName", String.class);
            Method getDeclaredMethod = Class.class.getDeclaredMethod("getDeclaredMethod", String.class, Class[].class);
            Class<?> vmRuntimeClass = (Class<?>) forName.invoke(null, "dalvik.system.VMRuntime");
            Method getRuntime = (Method) getDeclaredMethod.invoke(vmRuntimeClass, "getRuntime", null);
            Method setExemptions = (Method) getDeclaredMethod.invoke(vmRuntimeClass, "setHiddenApiExemptions", new Class[]{String[].class});
            Object vmRuntime = getRuntime.invoke(null);
            if (vmRuntime != null) {
                setExemptions.invoke(vmRuntime, new Object[]{new String[]{"L"}});
            }
        } catch (Throwable ignored) {
        }
    }

    private static Context obtainSystemContext() {
        try {
            Class<?> atClass = Class.forName("android.app.ActivityThread");
            Object at = null;
            try {
                Method currentAt = atClass.getMethod("currentActivityThread");
                at = currentAt.invoke(null);
            } catch (Throwable ignored) {
            }
            if (at == null) {
                try {
                    Method systemMain = atClass.getMethod("systemMain");
                    at = systemMain.invoke(null);
                } catch (Throwable ignored) {
                }
            }
            if (at != null) {
                Method getSysCtx = atClass.getMethod("getSystemContext");
                Object ctx = getSysCtx.invoke(at);
                if (ctx instanceof Context) {
                    return (Context) ctx;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    private static String unwrapError(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur.getClass().getSimpleName() + ": " + (cur.getMessage() != null ? cur.getMessage() : "");
    }
}
