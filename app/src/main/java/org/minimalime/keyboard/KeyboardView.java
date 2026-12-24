package org.minimalime.keyboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import java.util.ArrayList;
import java.util.List;

/**
* Custom-drawn keyboard. Modes: Chinese 26-key, English 26-key,
* number pad, symbol panel. No other panels exist.
*
* The enlarged key-preview bubble is drawn by PreviewOverlay, a
* transparent view layered over the whole input view in ImeService
* (not a PopupWindow: popup windows are unreliable inside the IME
* window on some devices and simply never appeared). Drawing the
* bubble in root coordinates keeps it inside the IME window, so
* first-row bubbles paint over the candidate-bar area instead of
* being clipped at this view's top edge (v1.4 drew it in this
* view's onDraw and first-row bubbles were clipped away). The
* bubble height (52dp) plus gap fits inside the 54dp candidate
* bar above the keyboard.
*
* Shift and Enter icons are drawn with Canvas paths, not font
* glyphs: the ⇧/⏎ glyphs are missing or faint in some device fonts.
*/
public final class KeyboardView extends View {

public enum Mode { ZH, EN, NUM, SYM}

public interface Listener {
void onKey(String code);
}

static final class Key {
final String label;
final String code;
float x, y, w, h;
boolean accent;
boolean textLabel;

Key(String label, String code) {
this.label = label;
this.code = code;
}

Key accent() {
accent = true;
return this;
}

/** Function/text label: drawn at the unified label size. */
Key textLabel() {
textLabel = true;
return this;
}
}

private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
private final List<List<Key>> rows = new ArrayList<>();
private final List<Key> allKeys = new ArrayList<>();
private Mode mode = Mode.ZH;
private Mode returnMode = Mode.ZH;
private boolean caps = false;
private boolean capsLock = false;
private int symbolPage = 0;
private boolean dark = false;
private Key pressed;
// Multi-touch: each finger tracks its own key, so fast
// two-thumb typing cannot swallow keys (previously one shared
// pressed key meant the second finger overwrote the first and
// its lift fired nothing).
private final java.util.Map<Integer, Key> activePointers =
new java.util.HashMap<>();
private Listener listener;
private PreviewOverlay previewOverlay;
private final Handler handler = new Handler(Looper.getMainLooper());
private Runnable repeatTask;
private boolean repeatFired = false;

private static final String[][] SYMBOLS = {
{"，", "。", "？", "！", "、", "；", "：", "…", "—", "·"},
{"“", "”", "‘", "’", "《", "》", "〈", "〉", "（", "）"},
{"", "〔", "〕", "「", "」", "『", "』", "％", "‰"},
{"@", "#", "¥", "$", "€", "£", "%", "*", "+", "="},
{"-", "_", "/", "\\", "|", "~", "^", "&", "<", ">"},
{".", ",", "?", "!", ";", ":", "'", "\"", "(", ")"},
{"[", "]", "{", "}", "`", "°", "℃", "§", "©", "®"},
{"×", "÷", "±", "≈", "≠", "≤", "≥", "√", "∞", "π"},
};

public KeyboardView(Context ctx) {
super(ctx);
// Software layer so the preview bubble can paint above this
// view's top edge (hardware display lists clip to bounds).
setLayerType(View.LAYER_TYPE_SOFTWARE, null);
buildRows();
}

@Override
protected void onAttachedToWindow() {
super.onAttachedToWindow();
// Let the first-row preview bubble draw up into the candidate
// bar area: no ancestor may clip its children.
ViewParent p = getParent();
while (p instanceof ViewGroup) {
ViewGroup g = (ViewGroup) p;
g.setClipChildren(false);
g.setClipToPadding(false);
p = g.getParent();
}
}

public void setListener(Listener l) {
listener = l;
}

public void setPreviewOverlay(PreviewOverlay overlay) {
previewOverlay = overlay;
if (overlay != null) overlay.keyboard = this;
}

@Override
public void invalidate() {
super.invalidate();
// Keep the preview bubble in sync with pressed-state changes.
if (previewOverlay != null) previewOverlay.invalidate();
}

/**
* Transparent overlay covering the whole input view; draws the
* enlarged preview bubble above the pressed key in root
* coordinates so first-row bubbles are never clipped.
*/
public static final class PreviewOverlay extends View {
private KeyboardView keyboard;

public PreviewOverlay(Context ctx) {
super(ctx);
setClickable(false);
setFocusable(false);
}

@Override
protected void onDraw(Canvas canvas) {
if (keyboard == null || keyboard.pressed == null) return;
keyboard.layoutKeys();
int[] kbLoc = new int[2];
int[] myLoc = new int[2];
keyboard.getLocationInWindow(kbLoc);
getLocationInWindow(myLoc);
canvas.save();
canvas.translate(kbLoc[0] - myLoc[0], kbLoc[1] - myLoc[1]);
keyboard.drawPreviewBubble(canvas, keyboard.pressed);
canvas.restore();
}
}

public void setDark(boolean dark) {
this.dark = dark;
invalidate();
}

public Mode getMode() {
return mode;
}

public boolean isCaps() {
return caps || capsLock;
}

public void setMode(Mode m) {
if (m == Mode.NUM || m == Mode.SYM) {
if (mode == Mode.ZH || mode == Mode.EN) returnMode = mode;
}
mode = m;
pressed = null;
buildRows();
requestLayout();
invalidate();
}

public Mode getReturnMode() {
return returnMode;
}

/** Returns true if the key was a mode/shift key handled internally. */
public boolean handleInternal(String code) {
switch (code) {
case "MODE_EN":
setMode(Mode.EN);
return true;
case "MODE_ZH":
setMode(Mode.ZH);
return true;
case "MODE_NUM":
setMode(Mode.NUM);
return true;
case "MODE_SYM":
setMode(Mode.SYM);
return true;
case "MODE_BACK":
setMode(returnMode);
return true;
case "SHIFT":
if (capsLock) {
capsLock = false;
caps = false;
} else if (caps) {
capsLock = true;
} else {
caps = true;
}
buildRows();
invalidate();
return true;
case "SYM_PAGE":
symbolPage = (symbolPage + 1) % 2;
buildRows();
invalidate();
return true;
default:
return false;
}
}

/** After typing a letter in English mode, drop one-shot shift. */
public void afterLetter() {
if (mode == Mode.EN && caps &&!capsLock) {
caps = false;
buildRows();
invalidate();
}
}

private void buildRows() {
rows.clear();
allKeys.clear();
switch (mode) {
case ZH:
addLetterRows(true);
break;
case EN:
addLetterRows(false);
break;
case NUM:
addNumberRows();
break;
case SYM:
addSymbolRows();
break;
}
for (List<Key> row: rows) allKeys.addAll(row);
}

private List<Key> rowOf(String letters) {
List<Key> row = new ArrayList<>();
for (int i = 0; i < letters.length(); i++) {
String ch = letters.substring(i, i + 1);
// Chinese keyboard: key faces (and preview bubble, which draws the
// label) always show uppercase, but the code stays lowercase so
// pinyin composing/candidate lookup is unchanged.
// English keyboard: label and code follow caps state as before.
if (mode == Mode.ZH) {
row.add(new Key(ch.toUpperCase(), "CHAR:" + ch));
} else {
String label = isCaps()? ch.toUpperCase(): ch;
row.add(new Key(label, "CHAR:" + label));
}
}
return row;
}

private void addLetterRows(boolean zh) {
if (!zh) {
// English keyboard carries a number row on top.
rows.add(rowOf("1234567890"));
}
rows.add(rowOf("qwertyuiop"));
rows.add(rowOf("asdfghjkl"));
List<Key> r3 = new ArrayList<>();
if (zh) {
r3.add(new Key("符", "MODE_SYM").accent().textLabel());
} else {
// Label unused for drawing (icon is canvas-drawn); kept as
// a plain description of the key.
r3.add(new Key("SHIFT", "SHIFT").accent());
}
r3.addAll(rowOf("zxcvbnm"));
r3.add(new Key("⌫", "DEL").accent());
rows.add(r3);

List<Key> r4 = new ArrayList<>();
if (zh) {
r4.add(new Key("123", "MODE_NUM").accent().textLabel());
r4.add(new Key("中/英", "MODE_EN").accent().textLabel());
r4.add(new Key("，", "CHAR:，").textLabel());
r4.add(new Key("空格", "SPACE").textLabel());
r4.add(new Key("。", "CHAR:。").textLabel());
r4.add(new Key("符", "MODE_SYM").accent().textLabel());
} else {
r4.add(new Key("123", "MODE_NUM").accent().textLabel());
r4.add(new Key("中/英", "MODE_ZH").accent().textLabel());
r4.add(new Key(",", "CHAR:,").textLabel());
r4.add(new Key("空格", "SPACE").textLabel());
r4.add(new Key(".", "CHAR:.").textLabel());
r4.add(new Key("符", "MODE_SYM").accent().textLabel());
}
r4.add(new Key("ENTER", "ENTER").accent());
rows.add(r4);
}

private void addNumberRows() {
String[][] grid = {
{"1", "2", "3", "⌫"},
{"4", "5", "6", "-"},
{"7", "8", "9", "."},
{returnMode == Mode.ZH? "中文": "ABC", "0", "空格", "ENTER"},
};
String[][] codes = {
{"CHAR:1", "CHAR:2", "CHAR:3", "DEL"},
{"CHAR:4", "CHAR:5", "CHAR:6", "CHAR:-"},
{"CHAR:7", "CHAR:8", "CHAR:9", "CHAR:."},
{"MODE_BACK", "CHAR:0", "SPACE", "ENTER"},
};
for (int r = 0; r < grid.length; r++) {
List<Key> row = new ArrayList<>();
for (int c = 0; c < grid[r].length; c++) {
Key k = new Key(grid[r][c], codes[r][c]);
if (c == 3 || r == 3 && c!= 1) k.accent();
// Bottom-row text labels (中文/ABC/空格) use the unified label size;
// digits and -/. stay at the large single-character size.
if (r == 3 && (c == 0 || c == 2)) k.textLabel();
row.add(k);
}
rows.add(row);
}
}

private void addSymbolRows() {
int base = symbolPage * 4;
for (int r = 0; r < 4; r++) {
List<Key> row = new ArrayList<>();
for (String s: SYMBOLS[base + r]) {
row.add(new Key(s, "CHAR:" + s));
}
rows.add(row);
}
List<Key> r5 = new ArrayList<>();
r5.add(new Key(returnMode == Mode.ZH? "中文": "ABC", "MODE_BACK").accent().textLabel());
r5.add(new Key(symbolPage == 0? "更多": "返回", "SYM_PAGE").accent().textLabel());
r5.add(new Key("空格", "SPACE").textLabel());
r5.add(new Key("⌫", "DEL").accent());
r5.add(new Key("ENTER", "ENTER").accent());
rows.add(r5);
}

private float rowHeightPx() {
return rowHeightPx(0);
}

public static boolean isCompact(android.content.Context ctx) {
// Phones / small screens: narrow smallest width, or short
// height (landscape phone). Large screens keep tall keys.
android.content.res.Configuration c =
ctx.getResources().getConfiguration();
return c.smallestScreenWidthDp < 600 || c.screenHeightDp < 500;
}

private float rowHeightPx(int rowIndex) {
float density = getResources().getDisplayMetrics().density;
// Large screen: 26-key rows 84dp, number/symbol 70dp,
// English number row 56dp. Small screen (phone): 58/50/42dp
// so the keyboard does not cover half the display.
boolean compact = isCompact(getContext());
if (mode == Mode.EN && rowIndex == 0) {
return (compact ? 42f : 56f) * density;
}
boolean letters = mode == Mode.ZH || mode == Mode.EN;
if (compact) return (letters ? 58f : 50f) * density;
return (letters ? 84f : 70f) * density;
}

@Override
protected void onMeasure(int widthSpec, int heightSpec) {
int w = MeasureSpec.getSize(widthSpec);
float totalH = 0;
for (int i = 0; i < rows.size(); i++) totalH += rowHeightPx(i);
int h = (int) totalH + getPaddingTop() + getPaddingBottom();
setMeasuredDimension(w, h);
}

private void layoutKeys() {
float density = getResources().getDisplayMetrics().density;
float gap = 4f * density;
float pad = 4f * density;
float availW = getWidth() - pad * 2;
float yCursor = pad;
for (int r = 0; r < rows.size(); r++) {
float rowH = rowHeightPx(r);
List<Key> row = rows.get(r);
float totalWeight = 0;
for (Key k: row) totalWeight += weightOf(k);
// Centre the short second letter row (asdfghjkl, 9 keys) inside the
// same 10-unit grid as the first row: reserve one extra unit so the
// half-key indent on each side cannot push the last key off-screen.
boolean indentRow = (mode == Mode.ZH && r == 1) || (mode == Mode.EN && r == 2);
if (indentRow) totalWeight += 1f;
float unit = (availW - gap * (row.size() - 1)) / totalWeight;
float x = pad;
if (indentRow) x += unit * 0.5f;
for (Key k: row) {
k.w = unit * weightOf(k);
k.h = rowH - gap;
k.x = x;
k.y = yCursor;
x += k.w + gap;
}
yCursor += rowH;
}
}

private float weightOf(Key k) {
// Number pad is a strict 4-column grid: every key the same width so
// columns line up across rows.
if (mode == Mode.NUM) return 1f;
switch (k.code) {
case "SPACE":
return 3.2f;
case "DEL":
case "SHIFT":
return 1.4f;
case "ENTER":
return mode == Mode.SYM? 1.4f: 1.5f;
case "MODE_EN":
case "MODE_ZH":
case "MODE_NUM":
case "MODE_SYM":
case "MODE_BACK":
case "SYM_PAGE":
return 1.3f;
default:
return 1f;
}
}

// ---- drawing ----

private int textColor() {
return dark? 0xFFFFFFFF: 0xFF111111;
}

/** Solid-icon colour: black on light theme, white on dark. */
private int solidColor() {
return dark? 0xFFFFFFFF: 0xFF000000;
}

@Override
protected void onDraw(Canvas canvas) {
layoutKeys();
float density = getResources().getDisplayMetrics().density;
int bg = dark? 0xFF1C1C1E: 0xFFECECF0;
int keyBg = dark? 0xFF3A3A3C: 0xFFFFFFFF;
int accentBg = dark? 0xFF2C2C2E: 0xFFD8D8DE;
int pressedBg = dark? 0xFF55555A: 0xFFB9C6D6;
canvas.drawColor(bg);
RectF rect = new RectF();
for (Key k: allKeys) {
rect.set(k.x, k.y, k.x + k.w, k.y + k.h);
paint.setStyle(Paint.Style.FILL);
paint.setColor(k == pressed? pressedBg: (k.accent? accentBg: keyBg));
canvas.drawRoundRect(rect, 8f * density, 8f * density, paint);
drawKeyContent(canvas, k, k.x + k.w / 2f, k.y + k.h / 2f, 1f);
}
// Preview bubble is drawn by PreviewOverlay (see above), not here:
// drawing it in this view clipped first-row bubbles at the top edge.
}

/**
* Draw a key's label or icon centred at (cx, cy).
* scale 1 = normal key size, larger for the preview bubble.
*/
private void drawKeyContent(Canvas canvas, Key k, float cx, float cy, float scale) {
float density = getResources().getDisplayMetrics().density;
if ("SHIFT".equals(k.code)) {
drawShiftIcon(canvas, cx, cy, 26f * density * scale);
return;
}
if ("ENTER".equals(k.code)) {
drawEnterIcon(canvas, cx, cy, 30f * density * scale);
return;
}
paint.setStyle(Paint.Style.FILL);
paint.setColor(textColor());
paint.setTextAlign(Paint.Align.CENTER);
// Single letters/digits/symbols: 23. All function/text labels
// (123, 中/英, 空格, 符, bottom punctuation, 中文/ABC, 更多/返回):
// one unified 18 so the bottom row looks consistent.
float size = (k.textLabel? 18f: 23f) * scale;
paint.setTextSize(size * density);
Paint.FontMetrics fm = paint.getFontMetrics();
float ty = cy - (fm.ascent + fm.descent) / 2f;
canvas.drawText(k.label, cx, ty, paint);
}

/** Up-arrow outline path centred at (cx, cy), given total height. */
private Path shiftArrowPath(float cx, float cy, float height) {
float w = height * 0.82f; // head width
float shaft = height * 0.36f; // shaft width
float top = cy - height / 2f;
float headBottom = cy - height * 0.02f;
float bottom = cy + height / 2f;
Path p = new Path();
p.moveTo(cx, top);
p.lineTo(cx + w / 2f, headBottom);
p.lineTo(cx + shaft / 2f, headBottom);
p.lineTo(cx + shaft / 2f, bottom);
p.lineTo(cx - shaft / 2f, bottom);
p.lineTo(cx - shaft / 2f, headBottom);
p.lineTo(cx - w / 2f, headBottom);
p.close();
return p;
}

/**
* Shift icon, canvas-drawn:
* normal = hollow outline, one-shot caps = half-filled with an
* underline, caps lock = solid black (white in dark mode).
*/
private void drawShiftIcon(Canvas canvas, float cx, float cy, float height) {
float density = getResources().getDisplayMetrics().density;
Path arrow = shiftArrowPath(cx, cy, height);
if (capsLock) {
paint.setStyle(Paint.Style.FILL);
paint.setColor(solidColor());
canvas.drawPath(arrow, paint);
return;
}
if (caps) {
// Half-filled: fill the lower half, outline the whole
// arrow, and add an underline bar.
canvas.save();
canvas.clipRect(cx - height, cy, cx + height, cy + height);
paint.setStyle(Paint.Style.FILL);
paint.setColor(solidColor());
canvas.drawPath(arrow, paint);
canvas.restore();
paint.setStyle(Paint.Style.STROKE);
paint.setStrokeWidth(2f * density);
paint.setStrokeJoin(Paint.Join.ROUND);
paint.setColor(textColor());
canvas.drawPath(arrow, paint);
float barW = height * 0.82f;
float barY = cy + height / 2f + 4f * density;
paint.setStyle(Paint.Style.FILL);
paint.setColor(solidColor());
canvas.drawRect(cx - barW / 2f, barY, cx + barW / 2f,
barY + 3f * density, paint);
return;
}
paint.setStyle(Paint.Style.STROKE);
paint.setStrokeWidth(2f * density);
paint.setStrokeJoin(Paint.Join.ROUND);
paint.setColor(textColor());
canvas.drawPath(arrow, paint);
}

/**
* Solid return/enter icon, canvas-drawn: a filled arrow pointing
* left with its stem rising on the right (⏎ shape, filled).
* width = total icon width.
*/
private void drawEnterIcon(Canvas canvas, float cx, float cy, float width) {
float h = width * 0.72f;
float left = cx - width / 2f;
float right = cx + width / 2f;
float top = cy - h / 2f;
float bottom = cy + h / 2f;
float headX = left + width * 0.34f; // where arrow head meets shaft
float shaftTop = cy - h * 0.08f;
float shaftBottom = cy + h * 0.26f;
float stemLeft = right - width * 0.20f;
Path p = new Path();
p.moveTo(left, cy + h * 0.09f); // arrow tip (left)
p.lineTo(headX, shaftTop - h * 0.30f); // head top
p.lineTo(headX, shaftTop);
p.lineTo(stemLeft, shaftTop);
p.lineTo(stemLeft, top);
p.lineTo(right, top);
p.lineTo(right, shaftBottom);
p.lineTo(headX, shaftBottom);
p.lineTo(headX, shaftBottom + h * 0.30f); // head bottom
p.close();
paint.setStyle(Paint.Style.FILL);
paint.setColor(solidColor());
canvas.drawPath(p, paint);
}

/**
* Enlarged preview bubble drawn directly above the pressed key.
* Height 52dp + 4dp gap fits in the 54dp candidate bar, so even
* first-row bubbles stay inside the IME window.
*/
private void drawPreviewBubble(Canvas canvas, Key k) {
float density = getResources().getDisplayMetrics().density;
float bubbleH = 52f * density;
float gap = 4f * density;

float contentW;
if ("SHIFT".equals(k.code) || "ENTER".equals(k.code)) {
contentW = 44f * density;
} else {
paint.setTextSize((k.label.length() > 2? 22f: 34f) * density);
contentW = paint.measureText(k.label) + 28f * density;
}
float bubbleW = Math.max(Math.max(k.w, 56f * density), contentW);
bubbleW = Math.min(bubbleW, getWidth() - 8f * density);

float cx = k.x + k.w / 2f;
float left = cx - bubbleW / 2f;
left = Math.max(4f * density,
Math.min(left, getWidth() - 4f * density - bubbleW));
float top = k.y - gap - bubbleH;
RectF rect = new RectF(left, top, left + bubbleW, top + bubbleH);

// soft shadow
paint.setStyle(Paint.Style.FILL);
paint.setColor(dark? 0x66000000: 0x33000000);
RectF shadow = new RectF(rect);
shadow.offset(0, 2f * density);
canvas.drawRoundRect(shadow, 12f * density, 12f * density, paint);
// bubble body + border
paint.setColor(dark? 0xFF48484A: 0xFFFFFFFF);
canvas.drawRoundRect(rect, 12f * density, 12f * density, paint);
paint.setStyle(Paint.Style.STROKE);
paint.setStrokeWidth(Math.max(1f, density));
paint.setColor(dark? 0xFF636366: 0xFFC7C7CC);
canvas.drawRoundRect(rect, 12f * density, 12f * density, paint);

// enlarged content (scale ~1.45 of normal key content)
float bcx = left + bubbleW / 2f;
float bcy = top + bubbleH / 2f;
if ("SHIFT".equals(k.code)) {
drawShiftIcon(canvas, bcx, bcy, 36f * density);
} else if ("ENTER".equals(k.code)) {
drawEnterIcon(canvas, bcx, bcy, 42f * density);
} else {
paint.setStyle(Paint.Style.FILL);
paint.setColor(textColor());
paint.setTextAlign(Paint.Align.CENTER);
paint.setTextSize((k.label.length() > 2? 22f: 34f) * density);
Paint.FontMetrics fm = paint.getFontMetrics();
float ty = bcy - (fm.ascent + fm.descent) / 2f;
canvas.drawText(k.label, bcx, ty, paint);
}
}

@Override
protected void onDetachedFromWindow() {
activePointers.clear();
pressed = null;
stopRepeat();
super.onDetachedFromWindow();
}

private Key keyAt(float x, float y) {
for (Key k: allKeys) {
if (x >= k.x && x <= k.x + k.w && y >= k.y && y <= k.y + k.h) return k;
}
return null;
}

@Override
public boolean onTouchEvent(MotionEvent e) {
switch (e.getActionMasked()) {
case MotionEvent.ACTION_DOWN:
case MotionEvent.ACTION_POINTER_DOWN: {
layoutKeys();
int idx = e.getActionIndex();
Key k = keyAt(e.getX(idx), e.getY(idx));
activePointers.put(e.getPointerId(idx), k);
pressed = k;
invalidate();
if (k != null && "DEL".equals(k.code)) startRepeat();
return true;
}
case MotionEvent.ACTION_MOVE: {
// Slide-to-correct only for the most recent finger.
for (int i = 0; i < e.getPointerCount(); i++) {
int id = e.getPointerId(i);
Key old = activePointers.get(id);
Key k = keyAt(e.getX(i), e.getY(i));
if (k != old) {
activePointers.put(id, k);
if (pressed == old) {
stopRepeat();
pressed = k;
if (k != null && "DEL".equals(k.code)) startRepeat();
}
}
}
invalidate();
return true;
}
case MotionEvent.ACTION_UP:
case MotionEvent.ACTION_POINTER_UP: {
int idx = e.getActionIndex();
int id = e.getPointerId(idx);
Key down = activePointers.remove(id);
Key k = keyAt(e.getX(idx), e.getY(idx));
Key target = (k != null && k == down) ? k : down;
if (down != null && "DEL".equals(down.code)) stopRepeat();
pressed = activePointers.isEmpty() ? null
: activePointers.values().iterator().next();
invalidate();
if (target != null && listener != null && !repeatFired) {
listener.onKey(target.code);
}
if (activePointers.isEmpty()) repeatFired = false;
performClick();
return true;
}
case MotionEvent.ACTION_CANCEL: {
stopRepeat();
activePointers.clear();
pressed = null;
repeatFired = false;
invalidate();
return true;
}
default:
return super.onTouchEvent(e);
}
}

@Override
public boolean performClick() {
return super.performClick();
}

private Key findDelKey() {
for (Key k : allKeys) if ("DEL".equals(k.code)) return k;
return null;
}

private void startRepeat() {
stopRepeat();
repeatTask = new Runnable() {
@Override
public void run() {
if (activePointers.containsValue(findDelKey()) && listener!= null) {
repeatFired = true;
listener.onKey("DEL");
handler.postDelayed(this, 60);
}
}
};
handler.postDelayed(repeatTask, 450);
}

private void stopRepeat() {
if (repeatTask!= null) {
handler.removeCallbacks(repeatTask);
repeatTask = null;
}
}
}
