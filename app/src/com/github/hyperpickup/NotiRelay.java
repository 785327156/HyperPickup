package com.github.hyperpickup;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

/** Modern-process notification relay to the module's authenticated provider. */
public final class NotiRelay {
    private static final String TAG = "PICKUPDEBUG";
    private static final Uri PROVIDER_URI = Uri.parse("content://" + RuntimePaths.PKG + ".provider");

    private NotiRelay() { }

    private static Context nmsContext(Object service) {
        try { return (Context) ModernHookRuntime.getField(service, "mContext"); }
        catch (Throwable ignored) { return null; }
    }

    public static void relayHit(Object service, String pkg, String text, java.util.List<String> codes) {
        relayAsync(service, pkg, text, false, "NOTI-HIT codes=" + codes);
    }

    public static void relayMissed(Object service, String pkg, String text) {
        relayAsync(service, pkg, text, true, "NOTI-MISSED");
    }

    private static void relayAsync(Object service, final String pkg, final String text,
                                   final boolean miss, final String logTag) {
        final Object nms = service;
        try {
            new Thread(() -> {
                Bundle result = relay(nms, pkg, text, miss);
                Log.i(TAG, logTag + " from " + pkg + " result=" + result);
            }, "pickup-noti-relay").start();
        } catch (Throwable t) {
            Log.e(TAG, "relay thread err", t);
        }
    }

    private static Bundle relay(Object service, String pkg, String text, boolean miss) {
        try {
            Context ctx = nmsContext(service);
            if (ctx == null) {
                Log.w(TAG, "noti relay skip: no NMS context");
                return null;
            }
            Bundle extras = new Bundle();
            extras.putString("sender", "通知:" + pkg);
            extras.putString("body", text);
            extras.putBoolean("miss", miss);
            extras.putLong("ts", System.currentTimeMillis());
            return ctx.getContentResolver().call(PROVIDER_URI, "onSms", null, extras);
        } catch (Throwable t) {
            Log.e(TAG, "noti relay err", t);
            return null;
        }
    }
}
