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
    private final Map<String, Integer> boost = new HashMap<>();

    @Override
    public void onCreate() {
        super.onCreate();
        loadBoost();
        dict.setBoost(boost);
        new Thread(() -> {
            dict.load(getApplicationContext());
            if (composing.length() > 0) {
                android.os.Handler h = new android.os.Handler(getMainLooper());
                h.post(() -> refreshCandidates());
            }
        }, "dict-load").start();
    }

    private void loadBoost() {
        SharedPreferences sp = getSharedPreferences("learning", MODE_PRIVATE);
        for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
            if (e.getValue() instanceof Integer) {
                boost.put(e.getKey(), (Integer) e.getValue());
            }
        }
    }

    private void saveBoost(String word) {
        int v = boost.containsKey(word) ? boost.get(word) + 1 : 1;
        boost.put(word, v);
        getSharedPreferences("learning", MODE_PRIVATE)
                .edit().putInt(word, v).apply();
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

        // candidate bar
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        int barH = (int) (54 * density);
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
        InputRootLayout frame = new InputRootLayout(this);
        frame.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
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
        numericField = type == InputType.TYPE_CLASS_NUMBER
                || type == InputType.TYPE_CLASS_PHONE
                || type == InputType.TYPE_CLASS_DATETIME;
        if (keyboard != null) {
            keyboard.setDark(Prefs.dark(this));
            keyboard.setMode(numericField
                    ? KeyboardView.Mode.NUM : KeyboardView.Mode.ZH);
        }
        refreshCandidates();
    }

    @Override
    public void onFinishInputView(boolean finishingInput) {
        commitComposingRaw();
        super.onFinishInputView(finishingInput);
    }

    /** Commit any composing text and slide the keyboard away. */
    private void hideKeyboard() {
        commitComposingRaw();
        requestHideSelf(0);
    }

    @Override
    public void onWindowShown() {
        super.onWindowShown();
        watchOutsideTouches();
    }

    /**
     * Tapping anywhere outside the keyboard (the app area above it)
     * hides the keyboard. By default an IME window never sees those
     * touches, so the keyboard stayed up after input was done
     * unless the host app hid it. FLAG_WATCH_OUTSIDE_TOUCH makes the
     * system also deliver an ACTION_OUTSIDE event to this window;
     * the touch itself still goes to the app underneath, so taps
     * keep working normally (including tapping another input field,
     * which re-opens the keyboard for that field).
     */
    private void watchOutsideTouches() {
        try {
            android.view.Window window = getWindow().getWindow();
            if (window == null) return;
            window.addFlags(WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
            window.getDecorView().setOnTouchListener((v, event) -> {
                if (event.getAction() == MotionEvent.ACTION_OUTSIDE) {
                    hideKeyboard();
                }
                return false;
            });
        } catch (Exception ignored) {
            // The 隐藏 button still works if this ever fails.
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (composing.length() > 0) {
                composing.setLength(0);
                InputConnection ic = getCurrentInputConnection();
                if (ic != null) ic.finishComposingText();
                refreshCandidates();
            } else {
                hideKeyboard();
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    // ---- key handling ----

    @Override
    public void onKey(String code) {
        vibrate();
        if (keyboard.handleInternal(code)) {
            if (!code.equals("SHIFT") && !code.equals("SYM_PAGE")) {
                commitComposingRaw();
            }
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        boolean zh = keyboard.getMode() == KeyboardView.Mode.ZH;

        if (code.startsWith("CHAR:")) {
            String ch = code.substring(5);
            if (zh && ch.length() == 1 && ch.charAt(0) >= 'a' && ch.charAt(0) <= 'z') {
                composing.append(ch);
                ic.setComposingText(composing.toString(), 1);
                refreshCandidates();
            } else {
                commitComposingRaw();
                ic.commitText(ch, 1);
                if (keyboard.getMode() == KeyboardView.Mode.EN) keyboard.afterLetter();
            }
            return;
        }

        switch (code) {
            case "DEL":
                if (composing.length() > 0) {
                    composing.deleteCharAt(composing.length() - 1);
                    if (composing.length() == 0) {
                        ic.finishComposingText();
                    } else {
                        ic.setComposingText(composing.toString(), 1);
                    }
                    refreshCandidates();
                } else {
                    ic.deleteSurroundingText(1, 0);
                }
                break;
            case "SPACE":
                if (zh && !candidates.isEmpty()) {
                    pickCandidate(0);
                } else if (composing.length() > 0) {
                    commitComposingRaw();
                } else {
                    ic.commitText(" ", 1);
                }
                break;
            case "ENTER":
                if (composing.length() > 0) {
                    commitComposingRaw();
                } else {
                    sendDownUpKeyEvents(android.view.KeyEvent.KEYCODE_ENTER);
                }
                break;
            default:
                break;
        }
    }

    private void commitComposingRaw() {
        if (composing.length() == 0) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) {
            ic.commitText(composing.toString(), 1);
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
            candidates = dict.query(composing.toString(), Prefs.candidateLimit(this));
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
        expandButton.setVisibility(candidates.size() > 5 ? View.VISIBLE : View.INVISIBLE);
        candidateRow.removeAllViews();
        for (int i = 0; i < candidates.size(); i++) {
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
                    candidates.size() > 5 || overflow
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
        // Column rule by word length, packed into rows of 20 units
        // (flow layout like the reference screenshot):
        // 1 character = 4 units (5 columns), 2 = 5, 3 = 8,
        // 4 = 10 (2 columns), 5 or more = 13.
        LinearLayout row = null;
        int used = 0;
        for (int i = 0; i < candidates.size(); i++) {
            Dict.Candidate c = candidates.get(i);
            int len = c.word.length();
            int span = len <= 1 ? 4 : len == 2 ? 5 : len == 3 ? 8 : len == 4 ? 10 : 13;
            if (row == null || used + span > 20) {
                if (row != null && used < 20) {
                    View spacer = new View(this);
                    spacer.setLayoutParams(new LinearLayout.LayoutParams(
                            0, (int) (56 * density), 20 - used));
                    row.addView(spacer);
                }
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                expandedInner.addView(row);
                used = 0;
            }
            Button b = candidateButton(c, i, dark, false);
            b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            b.setPadding((int) (16 * density), 0, (int) (8 * density), 0);
            b.setBackgroundColor(dark ? 0xFF2C2C2E : 0xFFFFFFFF);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, (int) (56 * density), span);
            int m = (int) (4 * density);
            lp.setMargins(m, m, m, m);
            b.setLayoutParams(lp);
            row.addView(b);
            used += span;
        }
        if (row != null && used < 20) {
            View spacer = new View(this);
            spacer.setLayoutParams(new LinearLayout.LayoutParams(
                    0, (int) (56 * density), 20 - used));
            row.addView(spacer);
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
            View content = getChildAt(0);
            int contentHeightSpec = MeasureSpec.getMode(heightSpec)
                    == MeasureSpec.UNSPECIFIED
                    ? MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                    : MeasureSpec.makeMeasureSpec(
                            MeasureSpec.getSize(heightSpec),
                            MeasureSpec.AT_MOST);
            content.measure(widthSpec, contentHeightSpec);
            int w = content.getMeasuredWidth();
            int h = content.getMeasuredHeight();
            if (getChildCount() > 1) {
                getChildAt(1).measure(
                        MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            }
            setMeasuredDimension(w, h);
        }

        @Override
        protected void onLayout(boolean changed, int l, int t, int r, int b) {
            for (int i = 0; i < getChildCount(); i++) {
                getChildAt(i).layout(0, 0, r - l, b - t);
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
