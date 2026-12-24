package org.minimalime.keyboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal offline input method: Chinese pinyin (26-key), English,
 * numbers and punctuation/symbols only. No network, no clipboard,
 * no accounts, no external links of any kind.
 */
public final class ImeService extends InputMethodService implements KeyboardView.Listener {

    private final Dict dict = new Dict();
    private KeyboardView keyboard;
    private InputRootLayout inputFrame;
    private LinearLayout root;
    private LinearLayout candidateRow;
    private HorizontalScrollView candidateScroll;
    private ScrollView candidateExpanded;
    private LinearLayout expandedPanel;
    private LinearLayout expandedInner;
    private View expandButton;

    private final StringBuilder composing = new StringBuilder();
    private List<Dict.Candidate> candidates = java.util.Collections.emptyList();
    private boolean expanded = false;
    private boolean numericField = false;
    private boolean passwordField = false;
    private final Map<String, Integer> boost = new HashMap<>();

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            loadBoost();
        } catch (Exception ignored) {
            // Learning data must never block the keyboard.
        }
        dict.setBoost(boost);
        new Thread(() -> {
            try {
                dict.load(getApplicationContext());
            } catch (Exception ignored) {
                // Dictionary failure still leaves EN/NUM keyboards.
            }
            if (composing.length() > 0) {
                android.os.Handler h = new android.os.Handler(getMainLooper());
                h.post(() -> refreshCandidates());
            }
        }, "dict-load").start();
    }

    private void loadBoost() {
        SharedPreferences sp = learningPrefs();
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            if (e.getValue() instanceof Integer) {
                boost.put(e.getKey(), (Integer) e.getValue());
            }
        }
    }

    private SharedPreferences learningPrefs() {
        try {
            Context dps = createDeviceProtectedStorageContext();
            if (dps != null) {
                return dps.getSharedPreferences("learning", MODE_PRIVATE);
            }
        } catch (Exception ignored) {
        }
        return getSharedPreferences("learning", MODE_PRIVATE);
    }

    private void saveBoost(String word) {
        if (passwordField) return; // never learn from password fields
        int v = boost.containsKey(word) ? boost.get(word) + 1 : 1;
        boost.put(word, v);
        learningPrefs().edit().putInt(word, v).apply();
    }

    @Override
    public View onCreateInputView() {
        boolean dark = Prefs.dark(this);
        float density = getResources().getDisplayMetrics().density;

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(dark ? 0xFF1C1C1E : 0xFFECECF0);
        // Allow the keyboard's key-preview bubble to paint up into
        // the candidate-bar area for first-row keys.
        root.setClipChildren(false);
        root.setClipToPadding(false);
        // Keep keys clear of the navigation/gesture bar when the
        // IME window extends behind it (system-default use).
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int bottom = 0;
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    bottom = insets.getInsets(
                            android.view.WindowInsets.Type.navigationBars()).bottom;
                } else {
                    bottom = insets.getSystemWindowInsetBottom();
                }
            } catch (Exception ignored) {
            }
            v.setPadding(0, 0, 0, bottom);
            return insets;
        });

        // candidate bar
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int barH = (int) ((KeyboardView.isCompact(this) ? 46 : 54) * density);
        bar.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, barH));

        // Typed pinyin is intentionally not shown in the candidate bar;
        // only candidate words appear there.
        candidateScroll = new HorizontalScrollView(this);
        candidateScroll.setHorizontalScrollBarEnabled(false);
        candidateScroll.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        candidateRow = new LinearLayout(this);
        candidateRow.setOrientation(LinearLayout.HORIZONTAL);
        candidateRow.setGravity(Gravity.CENTER_VERTICAL);
        candidateScroll.addView(candidateRow);
        bar.addView(candidateScroll);

        // Side arrow at the right of the candidate bar (like the
        // reference screenshot): a small self-drawn chevron, no
        // text. Tapping it opens the expanded candidate panel;
        // it appears only when candidates overflow one row.
        expandButton = chevronView(0, dark, density);
        expandButton.setLayoutParams(new LinearLayout.LayoutParams(
                (int) (40 * density), ViewGroup.LayoutParams.MATCH_PARENT));
        expandButton.setContentDescription("展开候选");
        expandButton.setOnClickListener(v -> {
            setExpanded(!expanded);
            if (expanded) fillExpanded(dark);
        });
        bar.addView(expandButton);

        // Always-visible hide button at the right end of the
        // candidate bar: a small downward chevron (self-drawn, so it
        // never depends on a font glyph). Tapping it commits any
        // composing text, then slides the keyboard away.
        View hideButton = chevronView(1, dark, density);
        hideButton.setLayoutParams(new LinearLayout.LayoutParams(
                (int) (44 * density), ViewGroup.LayoutParams.MATCH_PARENT));
        hideButton.setContentDescription("隐藏键盘");
        hideButton.setOnClickListener(v -> hideKeyboard());
        bar.addView(hideButton);
        root.addView(bar);

        // Expanded candidate panel, following the reference
        // screenshot: candidate cards on the left, a side rail on
        // the right with up/down paging arrows and a blue 返回
        // button. The panel lives INSIDE the input method: it
        // takes the keyboard's place at the same height instead
        // of stacking above it and growing the window.
        expandedPanel = new LinearLayout(this);
        expandedPanel.setOrientation(LinearLayout.HORIZONTAL);
        expandedPanel.setVisibility(View.GONE);
        expandedPanel.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (240 * density)));
        candidateExpanded = new ScrollView(this);
        candidateExpanded.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        expandedInner = new LinearLayout(this);
        expandedInner.setOrientation(LinearLayout.VERTICAL);
        candidateExpanded.addView(expandedInner);
        expandedPanel.addView(candidateExpanded);

        LinearLayout rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setLayoutParams(new LinearLayout.LayoutParams(
                (int) (60 * density), ViewGroup.LayoutParams.MATCH_PARENT));
        View pageUp = chevronView(2, dark, density);
        pageUp.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        pageUp.setContentDescription("候选上一页");
        pageUp.setOnClickListener(v ->
                candidateExpanded.smoothScrollBy(0, -candidateExpanded.getHeight()));
        rail.addView(pageUp);
        View pageDown = chevronView(1, dark, density);
        pageDown.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        pageDown.setContentDescription("候选下一页");
        pageDown.setOnClickListener(v ->
                candidateExpanded.smoothScrollBy(0, candidateExpanded.getHeight()));
        rail.addView(pageDown);
        Button back = new Button(this);
        back.setText("返回");
        back.setTextSize(16);
        back.setTextColor(0xFFFFFFFF);
        back.setBackgroundColor(0xFF2F6BFF);
        back.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        back.setOnClickListener(v -> setExpanded(false));
        rail.addView(back);
        expandedPanel.addView(rail);
        root.addView(expandedPanel);

        keyboard = new KeyboardView(this);
        keyboard.setDark(dark);
        keyboard.setListener(this);
        root.addView(keyboard);

        // Transparent overlay over the whole input view draws the
        // enlarged key-preview bubble in root coordinates, so
        // first-row bubbles paint over the candidate bar instead of
        // being clipped at the keyboard's top edge.
        //
        // Height must wrap the content (candidate bar + expanded
        // candidates + keyboard). A plain FrameLayout with a
        // MATCH_PARENT-height overlay measures that child against
        // the full window height spec, which stretched the IME
        // window to full screen in v1.6 and pushed the keyboard
        // to the top. InputRootLayout measures the content first
        // and forces the overlay to exactly the content size, so
        // the overlay can never inflate the window height.
        // Full-screen transparent intercept layer (test build):
        // taps above the keyboard are caught by the IME itself and
        // hide it, instead of penetrating to the app underneath.
        // No window outside-touch flags and no back-key handling,
        // which blocked Xiaomi edge-swipe back in v1.9-v1.9.6.
        // Keyboard content stays pinned to the bottom.
        InputRootLayout frame = new InputRootLayout(this);
        inputFrame = frame;
        frame.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        View spacer = new View(this);
        spacer.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                // Pass-through zones (input-bar band above the
                // keyboard where the app send button sits, and
                // the top strip where window close buttons sit)
                // are excluded from the touchable region; if an
                // OEM ignores the region, still refuse to hide
                // for taps there.
                float dens = getResources().getDisplayMetrics().density;
                float y = event.getY();
                int kbTop = root != null ? root.getTop() : v.getHeight();
                boolean inBand = y >= kbTop - 144 * dens && y < kbTop;
                boolean inTopStrip = y < 80 * dens;
                if (!inBand && !inTopStrip) hideKeyboard();
            }
            return true;
        });
        frame.addView(spacer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(root, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        KeyboardView.PreviewOverlay overlay =
                new KeyboardView.PreviewOverlay(this);
        keyboard.setPreviewOverlay(overlay);
        frame.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        return frame;
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        composing.setLength(0);
        expanded = false;
        if (expandedPanel != null) setExpanded(false);
        int type = info.inputType & InputType.TYPE_MASK_CLASS;
        int variation = info.inputType & InputType.TYPE_MASK_VARIATION;
        numericField = type == InputType.TYPE_CLASS_NUMBER
                || type == InputType.TYPE_CLASS_PHONE
                || type == InputType.TYPE_CLASS_DATETIME;
        passwordField = variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
        if (keyboard != null) {
            keyboard.setDark(Prefs.dark(this));
            // Password fields: English (or numeric) only, no
            // candidates, no learning.
            keyboard.setMode(numericField
                    ? KeyboardView.Mode.NUM
                    : passwordField ? KeyboardView.Mode.EN
                    : KeyboardView.Mode.ZH);
        }
        refreshCandidates();
        if (inputFrame != null) {
            inputFrame.post(() -> inputFrame.requestLayout());
        }
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        discardComposing();
        super.onFinishInputView(finishingInput);
    }

    /** Drop unconfirmed pinyin and slide the keyboard away. */
    private void hideKeyboard() {
        discardComposing();
        requestHideSelf(0);
    }

    @Override
    public void onComputeInsets(Insets outInsets) {
        super.onComputeInsets(outInsets);
        try {
            if (inputFrame == null || root == null) return;
            float dens = getResources().getDisplayMetrics().density;
            int[] frameLoc = new int[2];
            inputFrame.getLocationInWindow(frameLoc);
            int frameW = inputFrame.getWidth();
            int frameH = inputFrame.getHeight();
            int top;
            if (root.getHeight() > 0 && frameH > 0) {
                top = frameLoc[1] + root.getTop();
            } else {
                View decor = getWindow().getWindow().getDecorView();
                int decorH = decor.getHeight();
                if (decorH <= 0) {
                    decorH = getResources().getDisplayMetrics().heightPixels;
                }
                if (frameW <= 0) frameW = decor.getWidth();
                if (frameH <= 0) frameH = decorH;
                // candidate bar + 4 letter rows (compact-aware)
                top = decorH - Math.round(
                        (KeyboardView.isCompact(this) ? 278f : 390f) * dens);
            }
            if (top < 0) top = 0;
            outInsets.contentTopInsets = top;
            outInsets.visibleTopInsets = top;
            // Touchable region excludes two pass-through zones so
            // taps there reach the app and never hide the
            // keyboard: the 144dp input-bar band directly above
            // the keyboard (app send button / input field) and
            // the 80dp top strip (window close buttons). Between
            // them the spacer still catches taps for
            // tap-elsewhere-to-dismiss without penetration.
            int winW = frameLoc[0] + frameW;
            int winH = frameLoc[1] + frameH;
            if (winW > 0 && winH > 0 && top > 0) {
                int bandTop = top - Math.round(144f * dens);
                int stripBottom = Math.round(80f * dens);
                if (bandTop < stripBottom) bandTop = stripBottom;
                outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION;
                outInsets.touchableRegion.set(0, stripBottom, winW, bandTop);
                outInsets.touchableRegion.union(
                        new android.graphics.Rect(0, top, winW, winH));
            } else {
                outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_FRAME;
            }
        } catch (Exception ignored) {
        }
    }


    // ---- key handling ----

    @Override
    public void onKey(String code) {
        vibrate();
        if (keyboard.handleInternal(code)) {
            if (!code.equals("SHIFT") && !code.equals("SYM_PAGE")) {
                discardComposing();
            }
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        boolean zh = keyboard.getMode() == KeyboardView.Mode.ZH;

        if (code.startsWith("CHAR:")) {
            String ch = code.substring(5);
            if (zh && ch.length() == 1 && ch.charAt(0) >= 'a' && ch.charAt(0) <= 'z') {
                // Unconfirmed pinyin is never filled into the
                // input box; it only drives the candidate bar.
                composing.append(ch);
                refreshCandidates();
            } else {
                discardComposing();
                ic.commitText(ch, 1);
                if (keyboard.getMode() == KeyboardView.Mode.EN) keyboard.afterLetter();
            }
            return;
        }

        switch (code) {
            case "DEL":
                if (composing.length() > 0) {
                    composing.deleteCharAt(composing.length() - 1);
                    refreshCandidates();
                } else {
                    ic.deleteSurroundingText(1, 0);
                }
                break;
            case "SPACE":
                if (zh && !candidates.isEmpty()) {
                    pickCandidate(0);
                } else if (composing.length() > 0) {
                    discardComposing();
                } else {
                    ic.commitText(" ", 1);
                }
                break;
            case "ENTER":
                if (zh && !candidates.isEmpty()) {
                    pickCandidate(0);
                } else if (composing.length() > 0) {
                    discardComposing();
                } else {
                    sendDownUpKeyEvents(android.view.KeyEvent.KEYCODE_ENTER);
                }
                break;
            default:
                break;
        }
    }

    /** Drop unconfirmed pinyin without filling the input box. */
    private void discardComposing() {
        if (composing.length() == 0) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) {
            ic.finishComposingText();
        }
        composing.setLength(0);
        candidates = java.util.Collections.emptyList();
        refreshCandidateBar();
    }

    private void pickCandidate(int index) {
        if (index < 0 || index >= candidates.size()) return;
        Dict.Candidate c = candidates.get(index);
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        ic.commitText(c.word, 1);
        saveBoost(c.word);
        // User preference: picking a candidate clears all typed pinyin,
        // even if the candidate only matched part of it.
        composing.setLength(0);
        ic.finishComposingText();
        if (expanded) setExpanded(false);
        refreshCandidates();
    }

    // ---- candidates UI ----

    private void refreshCandidates() {
        if (composing.length() == 0) {
            candidates = java.util.Collections.emptyList();
        } else {
            // Fetch at least 200 so every homophone (including
            // rare characters) stays reachable in the expanded
            // panel; the bar itself shows the configured count.
            candidates = dict.query(composing.toString(),
                    Math.max(Prefs.candidateLimit(this), 200));
        }
        refreshCandidateBar();
    }

    private Button candidateButton(Dict.Candidate c, int index, boolean dark) {
        return candidateButton(c, index, dark, true);
    }

    private Button candidateButton(Dict.Candidate c, int index, boolean dark,
                                   boolean spaced) {
        Button b = new Button(this);
        b.setText(c.word);
        b.setTextSize(20);
        b.setAllCaps(false);
        b.setBackgroundColor(0x00000000);
        b.setTextColor(index == 0
                ? (dark ? 0xFF9EC1E8 : 0xFF3A6EA5)
                : (dark ? 0xFFFFFFFF : 0xFF111111));
        if (spaced) {
            // Candidate words sit 4 characters apart in the bar:
            // 2 characters of padding on each side (one character =
            // the 20sp candidate text size). The first word stays
            // near the left edge.
            float scaledDensity =
                    getResources().getDisplayMetrics().scaledDensity;
            float density = getResources().getDisplayMetrics().density;
            int pad = (int) (40 * scaledDensity);
            int left = index == 0 ? (int) (12 * density) : pad;
            b.setPadding(left, 0, pad, 0);
        } else {
            float density = getResources().getDisplayMetrics().density;
            b.setPadding((int) (6 * density), 0, (int) (6 * density), 0);
        }
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setOnClickListener(v -> pickCandidate(index));
        return b;
    }

    private void refreshCandidateBar() {
        if (candidateRow == null) return;
        boolean dark = Prefs.dark(this);
        int shown = Math.min(candidates.size(), Prefs.candidateLimit(this));
        expandButton.setVisibility(candidates.size() > shown ? View.VISIBLE : View.INVISIBLE);
        candidateRow.removeAllViews();
        for (int i = 0; i < shown; i++) {
            candidateRow.addView(candidateButton(candidates.get(i), i, dark));
        }
        candidateScroll.scrollTo(0, 0);
        // With the wide spacing, even 5 candidates may not fit one
        // row: show 展开 whenever the row actually overflows (the
        // bar also scrolls sideways), not only above 5 candidates.
        candidateRow.post(() -> {
            boolean overflow = candidateRow.getWidth()
                    > candidateScroll.getWidth();
            expandButton.setVisibility(
                    candidates.size() > shown || overflow
                            ? View.VISIBLE : View.INVISIBLE);
        });
        if (expanded) fillExpanded(dark);
    }

    /**
     * Show/hide the expanded candidate panel inside the IME: the
     * panel replaces the keyboard at exactly the keyboard's
     * height, so the input method never grows taller and nothing
     * is stacked above it.
     */
    private void setExpanded(boolean show) {
        expanded = show;
        if (expandButton != null) {
            expandButton.setContentDescription(show ? "收起候选" : "展开候选");
        }
        if (expandedPanel == null) return;
        if (show && keyboard != null && keyboard.getHeight() > 0) {
            ViewGroup.LayoutParams lp = expandedPanel.getLayoutParams();
            lp.height = keyboard.getHeight();
            expandedPanel.setLayoutParams(lp);
        }
        expandedPanel.setVisibility(show ? View.VISIBLE : View.GONE);
        if (keyboard != null) {
            keyboard.setVisibility(show ? View.GONE : View.VISIBLE);
        }
    }

    private void fillExpanded(boolean dark) {
        expandedInner.removeAllViews();
        float density = getResources().getDisplayMetrics().density;
        // Candidate width follows word length (measured text plus
        // padding), never stretched across a large screen. Words
        // flow left to right and wrap when the row is full.
        int rowCapacity = getResources().getDisplayMetrics().widthPixels
                - (int) (72 * density); // minus right rail + margins
        android.graphics.Paint paint = new android.graphics.Paint();
        paint.setTextSize(20 * getResources().getDisplayMetrics().scaledDensity);
        LinearLayout row = null;
        int used = 0;
        for (int i = 0; i < candidates.size(); i++) {
            Dict.Candidate c = candidates.get(i);
            int w = (int) paint.measureText(c.word) + (int) (40 * density);
            w = Math.max(w, (int) (64 * density));
            w = Math.min(w, rowCapacity);
            if (row == null || used + w > rowCapacity) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                expandedInner.addView(row);
                used = 0;
            }
            Button b = candidateButton(c, i, dark, false);
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, 0, 0, 0);
            b.setBackgroundColor(dark ? 0xFF2C2C2E : 0xFFFFFFFF);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    w, (int) (52 * density));
            int m = (int) (4 * density);
            lp.setMargins(m, m, m, m);
            b.setLayoutParams(lp);
            row.addView(b);
            used += w + 2 * m;
        }
        candidateExpanded.scrollTo(0, 0);
    }


    /** Self-drawn chevron: direction 0 = right, 1 = down, 2 = up. */
    private View chevronView(int direction, boolean dark, float density) {
        return new View(this) {
            @Override
            protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                paint.setColor(dark ? 0xFFFFFFFF : 0xFF111111);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2.5f * density);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                float cx = getWidth() / 2f;
                float cy = getHeight() / 2f;
                float w = 8 * density;
                float h = 5 * density;
                if (direction == 0) {
                    canvas.drawLine(cx - h, cy - w, cx + h, cy, paint);
                    canvas.drawLine(cx + h, cy, cx - h, cy + w, paint);
                } else if (direction == 1) {
                    canvas.drawLine(cx - w, cy - h, cx, cy + h, paint);
                    canvas.drawLine(cx, cy + h, cx + w, cy - h, paint);
                } else {
                    canvas.drawLine(cx - w, cy + h, cx, cy - h, paint);
                    canvas.drawLine(cx, cy - h, cx + w, cy + h, paint);
                }
            }
        };
    }

    /**
     * Root container for the input view: child 0 is the content
     * (candidate bar + expanded candidates + keyboard), child 1 is
     * the transparent preview-bubble overlay. The container's size
     * is exactly the content's measured size (wrap-content height);
     * the overlay is then measured to that same size. This stops a
     * MATCH_PARENT overlay from being measured against the full
     * window height and stretching the IME window full-screen.
     * When expanded candidates toggle visibility, the content
     * re-measures and the overlay follows automatically.
     */
    private static final class InputRootLayout extends FrameLayout {
        InputRootLayout(Context ctx) {
            super(ctx);
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int w = MeasureSpec.getSize(widthSpec);
            int h = MeasureSpec.getSize(heightSpec);
            // child 0: full-screen transparent intercept layer
            getChildAt(0).measure(
                    MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            // child 1: keyboard content, wrap height
            View content = getChildAt(1);
            content.measure(widthSpec,
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST));
            // child 2: preview bubble overlay, full size
            if (getChildCount() > 2) {
                getChildAt(2).measure(
                        MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            }
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            int w = r - l;
            int h = b - t;
            getChildAt(0).layout(0, 0, w, h);
            View content = getChildAt(1);
            int ch = content.getMeasuredHeight();
            content.layout(0, h - ch, w, h);
            if (getChildCount() > 2) {
                getChildAt(2).layout(0, 0, w, h);
            }
        }
    }

    private void vibrate() {
        if (!Prefs.vibrate(this)) return;
        Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (v == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createOneShot(12, VibrationEffect.DEFAULT_AMPLITUDE));
        } else {
            v.vibrate(12);
        }
    }
}
