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
    private LinearLayout expandedInner;
    private Button expandButton;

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

        expandButton = new Button(this);
        expandButton.setText("展开");
        expandButton.setTextSize(13);
        expandButton.setMinWidth(0);
        expandButton.setMinimumWidth(0);
        expandButton.setMinHeight(0);
        expandButton.setMinimumHeight(0);
        expandButton.setPadding((int) (8 * density), 0, (int) (8 * density), 0);
        expandButton.setBackgroundColor(0x00000000);
        expandButton.setTextColor(dark ? 0xFFFFFFFF : 0xFF111111);
        expandButton.setOnClickListener(v -> {
            expanded = !expanded;
            expandButton.setText(expanded ? "收起" : "展开");
            candidateExpanded.setVisibility(expanded ? View.VISIBLE : View.GONE);
            if (expanded) fillExpanded(dark);
        });
        bar.addView(expandButton);

        // Always-visible hide button at the right end of the
        // candidate bar: a small downward chevron (self-drawn, so it
        // never depends on a font glyph). Tapping it commits any
        // composing text, then slides the keyboard away.
        View hideButton = new View(this) {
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
                canvas.drawLine(cx - w, cy - h, cx, cy + h, paint);
                canvas.drawLine(cx, cy + h, cx + w, cy - h, paint);
            }
        };
        hideButton.setLayoutParams(new LinearLayout.LayoutParams(
                (int) (44 * density), ViewGroup.LayoutParams.MATCH_PARENT));
        hideButton.setContentDescription("隐藏键盘");
        hideButton.setOnClickListener(v -> hideKeyboard());
        bar.addView(hideButton);
        root.addView(bar);

        candidateExpanded = new ScrollView(this);
        candidateExpanded.setVisibility(View.GONE);
        candidateExpanded.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (int) (150 * density)));
        expandedInner = new LinearLayout(this);
        expandedInner.setOrientation(LinearLayout.VERTICAL);
        candidateExpanded.addView(expandedInner);
        root.addView(candidateExpanded);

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
        if (candidateExpanded != null) candidateExpanded.setVisibility(View.GONE);
        if (expandButton != null) expandButton.setText("展开");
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
        Button b = new Button(this);
        b.setText(c.word);
        b.setTextSize(20);
        b.setAllCaps(false);
        b.setBackgroundColor(0x00000000);
        b.setTextColor(index == 0
                ? (dark ? 0xFF9EC1E8 : 0xFF3A6EA5)
                : (dark ? 0xFFFFFFFF : 0xFF111111));
        float density = getResources().getDisplayMetrics().density;
        b.setPadding((int) (6 * density), 0, (int) (6 * density), 0);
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
        if (expanded) fillExpanded(dark);
    }

    private void fillExpanded(boolean dark) {
        expandedInner.removeAllViews();
        int perRow = 5;
        for (int start = 0; start < candidates.size(); start += perRow) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = start; i < Math.min(start + perRow, candidates.size()); i++) {
                Button b = candidateButton(candidates.get(i), i, dark);
                b.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                row.addView(b);
            }
            expandedInner.addView(row);
        }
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
