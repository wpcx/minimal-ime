package org.minimalime.keyboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

public final class Prefs {
    public static final String NAME = "settings";
    public static final String KEY_VIBRATE = "vibrate";
    public static final String KEY_THEME = "theme"; // 0 system, 1 light, 2 dark
    // v2 key: default dropped from 30 to 5, so old stored values
    // under "candidates" are ignored and everyone starts at 5.
    public static final String KEY_CANDIDATES = "candidates_v2"; // max candidates shown
    public static final int DEFAULT_CANDIDATES = 5;

    private Prefs() {
    }

    public static SharedPreferences get(Context ctx) {
        return ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static boolean vibrate(Context ctx) {
        return get(ctx).getBoolean(KEY_VIBRATE, true);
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
