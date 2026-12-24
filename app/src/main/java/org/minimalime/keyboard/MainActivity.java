package org.minimalime.keyboard;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Settings and enable guide. Plain text and switches only:
 * no links, no feedback entries, no store entries, no dialogs.
 */
public final class MainActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (20 * density);
        SharedPreferences sp = Prefs.get(this);

        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);

        root.addView(title("极简输入法"));
        root.addView(body("只有中文拼音、英文、数字、标点和特殊符号。\n"
                + "完全离线运行，不联网，不收集任何输入内容。"));

        root.addView(title("启用方法"));
        root.addView(body("1. 点下面的按钮，打开系统输入法设置。\n"
                + "2. 在列表中找到「极简输入法」并打开开关。\n"
                + "3. 回到任意输入框，长按空格或用系统键盘切换按钮，把当前输入法换成「极简输入法」。"));
        Button openSettings = new Button(this);
        openSettings.setText("打开系统输入法设置");
        openSettings.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        root.addView(openSettings);

        root.addView(title("设置"));

        Switch vibrate = new Switch(this);
        vibrate.setText("按键震动");
        vibrate.setTextSize(16);
        vibrate.setChecked(sp.getBoolean(Prefs.KEY_VIBRATE, false));
        vibrate.setOnCheckedChangeListener((b, checked) ->
                sp.edit().putBoolean(Prefs.KEY_VIBRATE, checked).apply());
        root.addView(vibrate);

        TextView themeLabel = body("外观");
        root.addView(themeLabel);
        LinearLayout themeRow = new LinearLayout(this);
        themeRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] themeNames = {"跟随系统", "浅色", "深色"};
        Button[] themeButtons = new Button[3];
        for (int i = 0; i < 3; i++) {
            final int value = i;
            Button b = new Button(this);
            b.setText(themeNames[i]);
            b.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            b.setOnClickListener(v -> {
                sp.edit().putInt(Prefs.KEY_THEME, value).apply();
                markSelected(themeButtons, value);
            });
            themeButtons[i] = b;
            themeRow.addView(b);
        }
        markSelected(themeButtons, sp.getInt(Prefs.KEY_THEME, 0));
        root.addView(themeRow);

        root.addView(body("候选词个数（默认 15，可填任意数字）"));
        LinearLayout candRow = new LinearLayout(this);
        candRow.setOrientation(LinearLayout.HORIZONTAL);
        EditText candInput = new EditText(this);
        candInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        candInput.setText(String.valueOf(Prefs.candidateLimit(this)));
        candInput.setHint("例如 15");
        candInput.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        candRow.addView(candInput);
        TextView candStatus = body("");
        Button candSave = new Button(this);
        candSave.setText("保存");
        candSave.setOnClickListener(v -> {
            String text = candInput.getText().toString().trim();
            int value;
            try {
                value = Integer.parseInt(text);
            } catch (NumberFormatException e) {
                value = -1;
            }
            if (value < 1 || value > 999) {
                candStatus.setText("请输入 1 到 999 之间的数字。");
                candInput.setText(String.valueOf(Prefs.candidateLimit(this)));
                return;
            }
            sp.edit().putInt(Prefs.KEY_CANDIDATES, value).apply();
            candStatus.setText("已保存：候选词个数 " + value + "。");
        });
        candRow.addView(candSave);
        root.addView(candRow);
        root.addView(candStatus);

        root.addView(title("使用说明"));
        root.addView(body("中文：26 键全拼，点候选词上屏，空格选第一个候选。\n"
                + "支持连续拼音整句候选，也支持简拼，例如输入 nh 可选「你好」。\n"
                + "英文：点「中/英」切换，左下角上箭头键为大小写，连点两次锁定大写（实心黑色箭头）。\n"
                + "数字：点「123」进入数字键盘。\n"
                + "符号：点「符」进入标点和特殊符号面板，「更多」翻页。\n"
                + "长按删除键可连续删除。候选词间隔较宽，一行放不下时点候选栏右侧小箭头展开查看全部候选。"));

        root.addView(title("关于"));
        root.addView(body("版本 1.10.0\n"
                + "本应用不申请联网权限，词库打包在应用内，输入内容只保存在本机。\n"
                + "中文词库来自开源项目雾凇拼音（rime-ice）的基础词库与通用规范汉字表，"
                + "按 GNU 通用公共许可证第 3 版（GPL-3.0）使用。\n"
                + "本应用代码为原创实现，按 GPL-3.0 发布。"));

        setContentView(scroll);
    }

    private void markSelected(Button[] buttons, int selected) {
        for (int i = 0; i < buttons.length; i++) {
            buttons[i].setAlpha(i == selected ? 1.0f : 0.45f);
        }
    }

    private TextView title(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(20);
        float density = getResources().getDisplayMetrics().density;
        tv.setPadding(0, (int) (18 * density), 0, (int) (8 * density));
        return tv;
    }

    private TextView body(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(15);
        tv.setLineSpacing(0, 1.35f);
        float density = getResources().getDisplayMetrics().density;
        tv.setPadding(0, (int) (4 * density), 0, (int) (8 * density));
        return tv;
    }
}
