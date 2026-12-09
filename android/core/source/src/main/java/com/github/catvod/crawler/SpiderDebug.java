package com.github.catvod.crawler;

import android.util.Log;

/**
 * Standard CatVod SpiderDebug logging helper used by many Type 3 Jar spiders.
 */
public class SpiderDebug {
    private static final String TAG = "SpiderDebug";

    public static void log(Throwable th) {
        if (th != null) {
            Log.d(TAG, th.getMessage() != null ? th.getMessage() : th.getClass().getSimpleName(), th);
        }
    }

    public static void log(String msg) {
        if (msg != null) {
            Log.d(TAG, msg);
        }
    }
}
