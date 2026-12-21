package org.minimalime.keyboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;

public final class Prefs {
    public static final String NAME = "settings";
    public static final String KEY_VIBRATE = "vibrate";
    public static final String KEY_THEME = "theme"; // 0 system, 1 light, 2 dark
    public static final String KEY_CANDIDATES = "candidates"; // max candidates shown

    private Prefs() {
    }

    public static SharedPreferences get(Context ctx) {
        return ctx.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static boolean vibrate(Context ctx) {
        return get(ctx).getBoolean(KEY_VIBRATE, true);
    }

    public static int candidateLimit(Context ctx) {
        return get(ctx).getInt(KEY_CANDIDATES, 30);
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
