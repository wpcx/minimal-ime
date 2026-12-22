package org.minimalime.keyboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

public final class Prefs {
    public static final String NAME = "settings";
    // v2 key: vibration now defaults off, old stored value ignored.
    public static final String KEY_VIBRATE = "vibrate_v2";
    public static final String KEY_THEME = "theme"; // 0 system, 1 light, 2 dark
    // v3 key: default is now 15 for the 26-key keyboard, so old
    // stored values are ignored and everyone starts at 15.
    public static final String KEY_CANDIDATES = "candidates_v3"; // max candidates shown
    public static final int DEFAULT_CANDIDATES = 15;

    private Prefs() {
    }

    public static SharedPreferences get(Context ctx) {
        // Device-protected storage so settings are readable before
        // first unlock (lock screen / setup wizard) when this IME
        // is the system default. Falls back to normal storage if
        // anything goes wrong.
        try {
            Context dps = ctx.createDeviceProtectedStorageContext();
            if (dps != null) {
                return dps.getSharedPreferences(NAME, Context.MODE_PRIVATE);
            }
        } catch (Exception ignored) {
        }
        return ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static boolean vibrate(Context ctx) {
        return get(ctx).getBoolean(KEY_VIBRATE, false);
    }

    public static int candidateLimit(Context ctx) {
        int v = get(ctx).getInt(KEY_CANDIDATES, DEFAULT_CANDIDATES);
        // Any positive number the user typed is honoured; clamp only
        // against nonsense / runaway values.
        if (v < 1) return DEFAULT_CANDIDATES;
        return Math.min(v, 999);
    }

    public static boolean dark(Context ctx) {
        int theme = get(ctx).getInt(KEY_THEME, 0);
        if (theme == 1) return false;
        if (theme == 2) return true;
        int night = ctx.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return night == Configuration.UI_MODE_NIGHT_YES;
    }
}
