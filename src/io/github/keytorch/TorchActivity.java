package io.github.keytorch;

import android.Manifest;
import android.app.Activity;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Фонарик для кнопочного Ctyon CT07 (без root, стандартный Camera API):
 *   ←/→ или 1–3 — вкладки (Свет · SOS · Морзе),
 *   0 — быстрый SOS с любой вкладки,
 *   OK — вкл/выкл или запуск передачи,
 *   ↑/↓ — стробоскоп / скорость Морзе / список слов,
 *   # — звук (в SOS) или повтор (в Морзе), * — звук (в плеере Морзе),
 *   левая софт — меню настроек, правая софт — назад / выход.
 */
public final class TorchActivity extends Activity implements TorchService.Listener {
    private static final float[] FONT = {0.88f, 1f, 1.12f, 1.25f};
    private static final String[] FONT_NAMES = {"Мелкий", "Обычный", "Крупный", "Очень крупный"};

    private static final int M_STROBE = 0, M_SPEED = 1, M_REPEAT = 2, M_SOUND = 3,
            M_COLOR = 4, M_THEME = 5, M_FONT = 6, M_EXIT = 7;

    private FrameLayout root;
    private TorchView view;
    private SharedPreferences prefs;

    private int seed, font;
    private boolean dark;
    private String customText = "";

    private EditText edit;
    private int inputDown = -1;
    private boolean inputCancel;
    private boolean pendingCameraRetry;

    private final ContentObserver mouseObserver = new ContentObserver(new Handler()) {
        @Override
        public void onChange(boolean self) {
            MouseMode.removeSelf(TorchActivity.this);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        MouseMode.removeSelf(this);
        super.onCreate(b);
        prefs = getSharedPreferences("torch", MODE_PRIVATE);
        seed = clamp(prefs.getInt("seed", ThemeColors.defaultSeed(this, 4)), 0, ThemeColors.SEEDS.length - 1);
        dark = prefs.getBoolean("dark", true);
        font = clamp(prefs.getInt("font", 1), 0, FONT.length - 1);

        view = new TorchView(this);
        view.setFocusable(false);
        view.speed = clamp(prefs.getInt("speed", 1), 0, TorchService.SPEED_UNIT_MS.length - 1);
        view.strobeIdx = clamp(prefs.getInt("strobe", 0), 0, TorchService.STROBE_HALF_MS.length - 1);
        view.repeat = prefs.getBoolean("repeat", true);
        view.sound = prefs.getBoolean("sound", false);
        customText = prefs.getString("customText", "");
        rebuildMorseRows();

        root = new FrameLayout(this);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        root.addView(view);
        setContentView(root);
        view.setFontScale(FONT[font]);
        applyTheme();
        syncFromService();
    }

    @Override
    protected void onResume() {
        super.onResume();
        MouseMode.removeSelf(this);
        getContentResolver().registerContentObserver(MouseMode.URI, false, mouseObserver);
        TorchService.listener = this;
        syncFromService();
        applyWindowFlags();
    }

    @Override
    protected void onPause() {
        super.onPause();
        getContentResolver().unregisterContentObserver(mouseObserver);
        TorchService.listener = null;
        savePrefs();
    }

    private void savePrefs() {
        prefs.edit()
                .putInt("seed", seed)
                .putBoolean("dark", dark)
                .putInt("font", font)
                .putInt("speed", view.speed)
                .putInt("strobe", view.strobeIdx)
                .putBoolean("repeat", view.repeat)
                .putBoolean("sound", view.sound)
                .putString("customText", customText)
                .apply();
    }

    private void syncFromService() {
        TorchService s = TorchService.get();
        if (s != null) {
            view.serviceMode = s.mode;
            view.lampOn = s.lampOn;
            view.activeChar = s.activeChar;
            view.activeSym = s.activeSym;
            if (s.mode == TorchService.MODE_MORSE && s.currentText != null && !s.currentText.isEmpty()
                    && view.playerPlan == null) {
                view.playerPlan = Morse.compile(s.currentText, false);
                view.morsePlayerOpen = true;
            }
        } else {
            view.serviceMode = TorchService.MODE_OFF;
            view.lampOn = false;
            view.activeChar = -1;
            view.activeSym = -1;
        }
        view.invalidate();
    }

    private void applyTheme() {
        ThemeColors t = ThemeColors.from(ThemeColors.SEEDS[seed], dark);
        view.t = t;
        Window w = getWindow();
        w.setStatusBarColor(t.surfaceContainer);
        w.setNavigationBarColor(t.surfaceContainerHigh);
        w.getDecorView().setSystemUiVisibility(dark ? 0 : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        view.invalidate();
    }

    private void applyWindowFlags() {
        Window w = getWindow();
        if (view.serviceMode != TorchService.MODE_OFF) {
            w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    @Override
    public void onTorchState(int mode, boolean lampOn, int charIdx, int symIdx, String error) {
        view.serviceMode = mode;
        view.lampOn = lampOn;
        view.activeChar = charIdx;
        view.activeSym = symIdx;
        applyWindowFlags();
        if (error != null) {
            if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
                    && !pendingCameraRetry) {
                pendingCameraRetry = true;
                requestPermissions(new String[]{Manifest.permission.CAMERA}, 10);
            } else {
                view.showSnack(error);
            }
        }
        view.invalidate();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        pendingCameraRetry = false;
        if (code == 10 && res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED) {
            view.showSnack("Доступ к вспышке выдан");
        }
    }

    // ---------------- список Морзе ----------------

    private void rebuildMorseRows() {
        List<TorchView.MorseRow> list = new ArrayList<TorchView.MorseRow>();
        String hint = customText.isEmpty() ? "Кириллица, латиница, цифры" : ("Последний: " + customText);
        list.add(new TorchView.MorseRow(true, false, "✎ Ввести свой текст…", "Т9", hint, false));
        if (!customText.isEmpty()) {
            list.add(new TorchView.MorseRow(false, true, customText, "Свой текст",
                    Morse.toDisplay(customText), false));
        }
        for (int i = 0; i < Morse.PRESETS.length; i++) {
            Morse.Preset p = Morse.PRESETS[i];
            list.add(new TorchView.MorseRow(false, false, p.text, p.desc,
                    Morse.toDisplay(p.text), p.prosign));
        }
        view.morseRows = list.toArray(new TorchView.MorseRow[list.size()]);
        if (view.morseSel >= view.morseRows.length) view.morseSel = 0;
    }

    // ---------------- управление режимами ----------------

    private void toggleLed() {
        if (view.serviceMode == TorchService.MODE_STEADY || view.serviceMode == TorchService.MODE_STROBE) {
            TorchService.stop(this);
        } else {
            if (view.strobeIdx == 0) TorchService.startSteady(this);
            else TorchService.startStrobe(this, view.strobeIdx);
        }
        applyWindowFlags();
    }

    private void toggleSos() {
        if (view.serviceMode == TorchService.MODE_SOS) {
            TorchService.stop(this);
        } else {
            TorchService.startSos(this, view.speed, view.sound);
        }
        applyWindowFlags();
    }

    private void startPlayerMorse() {
        if (view.playerPlan == null || view.playerPlan.isEmpty()) {
            view.showSnack("Нет символов для Морзе");
            return;
        }
        TorchService.startMorse(this, view.playerPlan.text, view.playerProsign,
                view.speed, view.repeat, view.sound);
        applyWindowFlags();
    }

    private void pushLiveParams() {
        TorchService s = TorchService.get();
        if (s != null && s.mode != TorchService.MODE_OFF) {
            s.updateLiveParams(view.speed, view.repeat, view.sound, view.strobeIdx);
        }
        applyWindowFlags();
    }

    private void switchTab(int next) {
        int t = (next + 3) % 3;
        if (view.tab == t) return;
        view.tab = t;
        if (t != TorchView.TAB_MORSE) view.morsePlayerOpen = false;
        applyWindowFlags();
        view.invalidate();
    }

    // ---------------- меню настроек ----------------

    private void openMenu() {
        TorchView.Sheet sh = new TorchView.Sheet();
        sh.title = "Настройки";
        sh.main = new String[]{
                "Режим света", "Скорость Морзе", "Повтор Морзе", "Звук Морзе",
                "Цвет темы", "Тёмная тема", "Размер шрифта", "Выход"
        };
        sh.adjust = new boolean[]{true, true, true, true, true, true, true, false};
        sh.value = new String[sh.main.length];
        view.sheet = sh;
        refreshMenuValues();
        view.invalidate();
    }

    private void refreshMenuValues() {
        TorchView.Sheet sh = view.sheet;
        if (sh == null) return;
        sh.value[M_STROBE] = TorchService.STROBE_NAMES[view.strobeIdx];
        sh.value[M_SPEED] = TorchService.SPEED_NAMES[view.speed];
        sh.value[M_REPEAT] = view.repeat ? "Цикл" : "1 раз";
        sh.value[M_SOUND] = view.sound ? "Вкл" : "Выкл";
        sh.value[M_COLOR] = ThemeColors.SEED_NAMES[seed];
        sh.value[M_THEME] = dark ? "Тёмная" : "Светлая";
        sh.value[M_FONT] = FONT_NAMES[font];
        sh.value[M_EXIT] = null;
    }

    private void adjustMenu(int delta) {
        TorchView.Sheet sh = view.sheet;
        if (sh == null) return;
        switch (sh.sel) {
            case M_STROBE: {
                int c = TorchService.STROBE_NAMES.length;
                view.strobeIdx = (view.strobeIdx + delta + c) % c;
                applyLedStrobeChange();
                break;
            }
            case M_SPEED:
                view.speed = (view.speed + delta + TorchService.SPEED_UNIT_MS.length)
                        % TorchService.SPEED_UNIT_MS.length;
                pushLiveParams();
                break;
            case M_REPEAT:
                view.repeat = !view.repeat;
                pushLiveParams();
                break;
            case M_SOUND:
                view.sound = !view.sound;
                pushLiveParams();
                break;
            case M_COLOR:
                seed = (seed + delta + ThemeColors.SEEDS.length) % ThemeColors.SEEDS.length;
                applyTheme();
                break;
            case M_THEME:
                dark = !dark;
                applyTheme();
                break;
            case M_FONT:
                font = (font + delta + FONT.length) % FONT.length;
                view.setFontScale(FONT[font]);
                break;
            case M_EXIT:
                if (delta == 0) exitApp();
                return;
        }
        refreshMenuValues();
        savePrefs();
        view.invalidate();
    }

    private void exitApp() {
        TorchService.stop(this);
        savePrefs();
        finish();
    }

    // ---------------- ввод текста для Морзе (TT9) ----------------

    private void openInput() {
        inputDown = -1;
        view.sheet = null;
        view.inputOpen = true;
        ThemeColors t = view.t;

        edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16 * view.sp);
        edit.setTextColor(t.onSurface);
        edit.setHighlightColor(ThemeColors.withAlpha(t.primary, 0x60));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(t.surfaceContainerHighest);
        bg.setCornerRadius(10 * view.d);
        bg.setStroke(Math.max(1, Math.round(2 * view.d)), t.primary);
        edit.setBackground(bg);
        int pad = Math.round(8 * view.d);
        edit.setPadding(pad, pad / 2, pad, pad / 2);

        edit.setText(customText);
        if (!customText.isEmpty()) edit.selectAll();
        view.inputPreview = Morse.toDisplay(customText);

        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {}

            @Override
            public void onTextChanged(CharSequence s, int st, int b, int c) {
                view.inputPreview = Morse.toDisplay(s != null ? s.toString() : "");
                view.invalidate();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        edit.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView tv, int action, KeyEvent e) {
                if (action == EditorInfo.IME_ACTION_DONE) {
                    confirmInput();
                    return true;
                }
                return false;
            }
        });

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP);
        lp.topMargin = Math.round(view.inputCardTop() + view.inputTitleH());
        lp.leftMargin = lp.rightMargin = Math.round(20 * view.d);

        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        root.addView(edit, lp);
        edit.requestFocus();
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(edit, 0);
        view.invalidate();
    }

    private void closeInput() {
        if (edit == null) return;
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        imm.hideSoftInputFromWindow(edit.getWindowToken(), 0);
        edit.setInputType(InputType.TYPE_NULL);
        imm.restartInput(edit);
        edit.clearFocus();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        root.removeView(edit);
        root.requestFocus();
        imm.restartInput(root);
        imm.hideSoftInputFromWindow(root.getWindowToken(), 0);
        edit = null;
        view.inputOpen = false;
        view.invalidate();
    }

    private void confirmInput() {
        if (edit == null) return;
        String entered = edit.getText().toString().trim();
        Morse.Plan p = Morse.compile(entered, false);
        if (p.isEmpty()) {
            view.showSnack("Введите буквы или цифры");
            return;
        }
        customText = p.text;
        savePrefs();
        closeInput();
        rebuildMorseRows();
        view.morseSel = 1;
        view.playerPlan = p;
        view.playerDesc = "Свой текст";
        view.playerProsign = false;
        view.morsePlayerOpen = true;
        startPlayerMorse();
        view.invalidate();
    }

    private void backspace() {
        if (edit == null) return;
        Editable t = edit.getText();
        int s = edit.getSelectionStart(), e = edit.getSelectionEnd();
        if (s < 0) s = e = t.length();
        if (s != e) t.delete(Math.min(s, e), Math.max(s, e));
        else if (s > 0) t.delete(s - 1, s);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (edit == null) return super.dispatchKeyEvent(e);
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SOFT_LEFT:
                if (down && e.getRepeatCount() == 0) inputDown = code;
                else if (!down && inputDown == code) confirmInput();
                return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_SOFT_RIGHT:
                if (down) {
                    if (e.getRepeatCount() == 0) {
                        inputDown = code;
                        inputCancel = edit.length() == 0;
                    }
                    if (!inputCancel) backspace();
                    view.invalidate();
                } else if (inputDown == code && inputCancel) {
                    closeInput();
                }
                return true;
            case KeyEvent.KEYCODE_CALL:
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_DPAD_DOWN:
                return true;
        }
        boolean r = super.dispatchKeyEvent(e);
        view.invalidate();
        return r;
    }

    // ---------------- обработка кнопок ----------------

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        boolean first = e.getRepeatCount() == 0;

        if (view.sheet != null) {
            return sheetKeyDown(code, first);
        }

        if (code == KeyEvent.KEYCODE_0) {
            if (first) {
                view.tab = TorchView.TAB_SOS;
                view.morsePlayerOpen = false;
                toggleSos();
                view.invalidate();
            }
            return true;
        }

        if (code >= KeyEvent.KEYCODE_1 && code <= KeyEvent.KEYCODE_3) {
            if (first) switchTab(code - KeyEvent.KEYCODE_1);
            return true;
        }

        if (code == KeyEvent.KEYCODE_MENU || code == KeyEvent.KEYCODE_SOFT_LEFT) {
            if (first) openMenu();
            return true;
        }

        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_SOFT_RIGHT) {
            if (first) {
                if (view.tab == TorchView.TAB_MORSE && view.morsePlayerOpen) {
                    if (view.serviceMode == TorchService.MODE_MORSE) TorchService.stop(this);
                    view.morsePlayerOpen = false;
                    applyWindowFlags();
                    view.invalidate();
                } else {
                    exitApp();
                }
            }
            return true;
        }

        if (code == KeyEvent.KEYCODE_CALL) return true;

        switch (view.tab) {
            case TorchView.TAB_LED:
                return ledKeyDown(code, first);
            case TorchView.TAB_SOS:
                return sosKeyDown(code, first);
            case TorchView.TAB_MORSE:
                return view.morsePlayerOpen ? morsePlayerKeyDown(code, first) : morseListKeyDown(code, first);
        }
        return super.onKeyDown(code, e);
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent e) {
        if (edit != null) return super.onKeyUp(code, e);
        switch (code) {
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SOFT_LEFT:
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_SOFT_RIGHT:
            case KeyEvent.KEYCODE_CALL:
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                return true;
        }
        return super.onKeyUp(code, e);
    }

    private boolean sheetKeyDown(int code, boolean first) {
        TorchView.Sheet sh = view.sheet;
        int n = sh.size();
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
                sh.sel = first ? (sh.sel + n - 1) % n : Math.max(0, sh.sel - 1);
                view.invalidate();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                sh.sel = first ? (sh.sel + 1) % n : Math.min(n - 1, sh.sel + 1);
                view.invalidate();
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (sh.adjust[sh.sel]) adjustMenu(-1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (sh.adjust[sh.sel]) adjustMenu(1);
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (first) {
                    if (sh.sel == M_EXIT) exitApp();
                    else adjustMenu(1);
                }
                return true;
            case KeyEvent.KEYCODE_BACK:
            case KeyEvent.KEYCODE_SOFT_RIGHT:
            case KeyEvent.KEYCODE_MENU:
            case KeyEvent.KEYCODE_SOFT_LEFT:
                if (first) {
                    view.sheet = null;
                    view.invalidate();
                }
                return true;
        }
        return true;
    }

    private boolean ledKeyDown(int code, boolean first) {
        int count = TorchService.STROBE_NAMES.length;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (first) switchTab(view.tab - 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (first) switchTab(view.tab + 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
            case KeyEvent.KEYCODE_STAR:
                if (first) {
                    view.strobeIdx = (view.strobeIdx + 1) % count;
                    applyLedStrobeChange();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
            case KeyEvent.KEYCODE_POUND:
                if (first) {
                    view.strobeIdx = (view.strobeIdx + count - 1) % count;
                    applyLedStrobeChange();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (first) toggleLed();
                return true;
        }
        return false;
    }

    private void applyLedStrobeChange() {
        if (view.serviceMode == TorchService.MODE_STEADY || view.serviceMode == TorchService.MODE_STROBE) {
            if (view.strobeIdx == 0) TorchService.startSteady(this);
            else TorchService.startStrobe(this, view.strobeIdx);
        }
        view.invalidate();
    }

    private boolean sosKeyDown(int code, boolean first) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (first) switchTab(view.tab - 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (first) switchTab(view.tab + 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (first) {
                    view.speed = (view.speed + 1) % TorchService.SPEED_UNIT_MS.length;
                    pushLiveParams();
                    view.invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (first) {
                    view.speed = (view.speed + TorchService.SPEED_UNIT_MS.length - 1)
                            % TorchService.SPEED_UNIT_MS.length;
                    pushLiveParams();
                    view.invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_STAR:
            case KeyEvent.KEYCODE_POUND:
                if (first) {
                    view.sound = !view.sound;
                    pushLiveParams();
                    view.invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (first) toggleSos();
                return true;
        }
        return false;
    }

    private boolean morseListKeyDown(int code, boolean first) {
        int n = view.morseRows.length;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (first) switchTab(view.tab - 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (first) switchTab(view.tab + 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (n > 0) {
                    view.morseSel = first ? (view.morseSel + n - 1) % n : Math.max(0, view.morseSel - 1);
                    view.invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (n > 0) {
                    view.morseSel = first ? (view.morseSel + 1) % n : Math.min(n - 1, view.morseSel + 1);
                    view.invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_STAR:
                if (n > 0) {
                    view.morseSel = Math.max(0, view.morseSel - view.morseVisibleRows());
                    view.invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_POUND:
                if (n > 0) {
                    view.morseSel = Math.min(n - 1, view.morseSel + view.morseVisibleRows());
                    view.invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (first && n > 0) {
                    TorchView.MorseRow row = view.morseRows[view.morseSel];
                    if (row.isInputAction) {
                        openInput();
                    } else {
                        view.playerPlan = Morse.compile(row.text, row.prosign);
                        view.playerDesc = row.desc;
                        view.playerProsign = row.prosign;
                        view.morsePlayerOpen = true;
                        startPlayerMorse();
                        view.invalidate();
                    }
                }
                return true;
        }
        return false;
    }

    private boolean morsePlayerKeyDown(int code, boolean first) {
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (first) {
                    if (view.serviceMode == TorchService.MODE_MORSE) TorchService.stop(this);
                    view.morsePlayerOpen = false;
                    applyWindowFlags();
                    view.invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (first) {
                    view.speed = (view.speed + 1) % TorchService.SPEED_UNIT_MS.length;
                    pushLiveParams();
                    view.invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (first) {
                    view.speed = (view.speed + TorchService.SPEED_UNIT_MS.length - 1)
                            % TorchService.SPEED_UNIT_MS.length;
                    pushLiveParams();
                    view.invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_STAR:
                if (first) {
                    view.sound = !view.sound;
                    pushLiveParams();
                    view.invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_POUND:
                if (first) {
                    view.repeat = !view.repeat;
                    pushLiveParams();
                    view.invalidate();
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
                if (first) {
                    if (view.serviceMode == TorchService.MODE_MORSE) {
                        TorchService.stop(this);
                    } else {
                        startPlayerMorse();
                    }
                    view.invalidate();
                }
                return true;
        }
        return false;
    }

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
