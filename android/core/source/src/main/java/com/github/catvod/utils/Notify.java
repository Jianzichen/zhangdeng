package com.github.catvod.utils;

import android.content.Context;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Host-provided parent-first shadow of CatVod's {@code com.github.catvod.utils.Notify}.
 *
 * <p>Because {@link dalvik.system.DexClassLoader} delegates to the host classloader first,
 * third-party Type-3 spider JARs calling {@code Notify.show(...)} resolve to this shadow class:
 * no Android system Toast or blocking ProgressDialog is displayed, while every intercepted call
 * is recorded with caller stack frame, spider context, and message for audit verification.
 *
 * <p>No system Toast hooking, no reflection hacks, and no modification to any spider JAR.
 */
public final class Notify {

    private static final String TAG = "SpiderNotifyShadow";
    private static final int MAX_AUDIT_EVENTS = 200;

    private static final Notify INSTANCE = new Notify();
    private static final ThreadLocal<String> ACTIVE_CONTEXT = new ThreadLocal<>();
    private static final CopyOnWriteArrayList<InterceptedEvent> EVENTS = new CopyOnWriteArrayList<>();

    public static final class InterceptedEvent {
        public final long timestampMs;
        public final String spiderContext;
        public final String caller;
        public final String method;
        public final String message;

        public InterceptedEvent(
            long timestampMs,
            String spiderContext,
            String caller,
            String method,
            String message
        ) {
            this.timestampMs = timestampMs;
            this.spiderContext = spiderContext;
            this.caller = caller;
            this.method = method;
            this.message = message;
        }

        @Override
        public String toString() {
            return "ctx=" + spiderContext + " | caller=" + caller + " | " + method + " | msg=" + message;
        }
    }

    private Notify() {
    }

    public static Notify get() {
        return INSTANCE;
    }

    public static void setActiveContext(String contextLabel) {
        ACTIVE_CONTEXT.set(contextLabel);
    }

    public static void clearActiveContext() {
        ACTIVE_CONTEXT.remove();
    }

    public static List<InterceptedEvent> getInterceptedEvents() {
        return Collections.unmodifiableList(new ArrayList<>(EVENTS));
    }

    public static void clearInterceptedEvents() {
        EVENTS.clear();
    }

    public static void show(int resId) {
        record("show(int)", "resId=" + resId);
    }

    public static void show(String text) {
        record("show(String)", text == null ? "" : text);
    }

    public static void show(Context context, String text) {
        record("show(Context,String)", text == null ? "" : text);
    }

    public static void show(Context context, int resId) {
        record("show(Context,int)", "resId=" + resId);
    }

    public static void progress(Context context) {
        record("progress(Context)", "<progress-suppressed>");
    }

    public static void dismiss() {
        record("dismiss()", "<dismiss-suppressed>");
    }

    private static void record(String method, String message) {
        String ctx = ACTIVE_CONTEXT.get();
        if (ctx == null || ctx.isEmpty()) {
            ctx = Thread.currentThread().getName();
        }
        String caller = resolveExternalCaller();
        InterceptedEvent event = new InterceptedEvent(
            System.currentTimeMillis(),
            ctx,
            caller,
            method,
            message
        );
        if (EVENTS.size() >= MAX_AUDIT_EVENTS) {
            try {
                EVENTS.remove(0);
            } catch (IndexOutOfBoundsException ignored) {
            }
        }
        EVENTS.add(event);
        try {
            Log.i(TAG, "[intercepted] " + event);
        } catch (Throwable ignored) {
            // Safe in pure JVM unit tests where android.util.Log may not be mocked
        }
    }

    private static String resolveExternalCaller() {
        StackTraceElement[] stack = Thread.currentThread().getStackTrace();
        for (StackTraceElement frame : stack) {
            String cls = frame.getClassName();
            if (cls.equals(Thread.class.getName()) ||
                cls.equals(Notify.class.getName()) ||
                cls.startsWith("dalvik.system.") ||
                cls.startsWith("java.lang.Thread")) {
                continue;
            }
            return cls + "." + frame.getMethodName() + ":" + frame.getLineNumber();
        }
        return "unknown";
    }
}
