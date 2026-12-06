package io.github.keytorch;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.util.DisplayMetrics;
import android.view.View;

/**
 * Весь экран KeyTorch рисует один кастомный View (Material You, без дерева виджетов,
 * hardwareAccelerated=false). Вкладки: Свет (LED + строб) · SOS · Морзе.
 */
final class TorchView extends View {
    static final int TAB_LED = 0;
    static final int TAB_SOS = 1;
    static final int TAB_MORSE = 2;
    static final String[] TAB_NAMES = {"Свет", "SOS", "Морзе"};

    static final class Sheet {
        String title;
        String[] main = new String[0];
        String[] value;
        boolean[] adjust;
        int sel, top;

        int size() {
            return main.length;
        }
    }

    static final class MorseRow {
        final boolean isInputAction;
        final boolean isCustom;
        final String text;
        final String desc;
        final String morse;
        final boolean prosign;

        MorseRow(boolean isInputAction, boolean isCustom, String text, String desc, String morse, boolean prosign) {
            this.isInputAction = isInputAction;
            this.isCustom = isCustom;
            this.text = text;
            this.desc = desc;
            this.morse = morse;
            this.prosign = prosign;
        }
    }

    ThemeColors t;
    Sheet sheet;

    int tab = TAB_LED;
    int serviceMode = TorchService.MODE_OFF;
    boolean lampOn;
    int activeChar = -1;
    int activeSym = -1;

    int strobeIdx = 0;
    int speed = 1;
    boolean repeat = true;
    boolean sound = false;

    MorseRow[] morseRows = new MorseRow[0];
    int morseSel = 0;
    int morseTop = 0;
    boolean morsePlayerOpen = false;
    Morse.Plan playerPlan;
    String playerDesc = "";
    boolean playerProsign = false;

    boolean inputOpen = false;
    String inputPreview = "";

    private String snack;

    final float d, baseSp;
    float sp, fontScale = 1f;
    private float pad, tabH, softH;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final RectF r = new RectF();
    private final Path path = new Path();

    private final Runnable hideSnack = new Runnable() {
        @Override
        public void run() {
            snack = null;
            invalidate();
        }
    };

    TorchView(Context c) {
        super(c);
        DisplayMetrics dm = c.getResources().getDisplayMetrics();
        d = dm.density;
        baseSp = dm.scaledDensity;
        sp = baseSp;
        text.setTextAlign(Paint.Align.LEFT);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeCap(Paint.Cap.ROUND);
    }

    void setFontScale(float s) {
        fontScale = s;
        sp = baseSp * s;
        relayout();
        invalidate();
    }

    void showSnack(String s) {
        snack = s;
        removeCallbacks(hideSnack);
        postDelayed(hideSnack, 1800);
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        relayout();
    }

    private void relayout() {
        pad = 8 * d;
        tabH = Math.max(34 * d, 14.5f * sp * 2.2f);
        softH = Math.max(30 * d, 15 * sp * 1.9f);
    }

    float inputCardTop() {
        return 14 * d;
    }

    float inputTitleH() {
        return Math.max(32 * d, 16 * sp * 2f);
    }

    // ---------------- отрисовка ----------------

    @Override
    protected void onDraw(Canvas c) {
        if (t == null) return;
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;

        c.drawColor(t.surface);
        drawTabBar(c, w);

        float contentTop = tabH + 4 * d;
        float contentBottom = h - softH;

        if (tab == TAB_LED) {
            drawLedTab(c, w, contentTop, contentBottom);
        } else if (tab == TAB_SOS) {
            drawSosTab(c, w, contentTop, contentBottom);
        } else if (tab == TAB_MORSE) {
            if (morsePlayerOpen) {
                drawMorsePlayer(c, w, contentTop, contentBottom);
            } else {
                drawMorseList(c, w, contentTop, contentBottom);
            }
        }

        if (inputOpen) {
            fill.setColor(t.scrim);
            c.drawRect(0, 0, w, h, fill);
            drawInputCard(c, w, h);
        } else if (sheet != null) {
            fill.setColor(t.scrim);
            c.drawRect(0, 0, w, h, fill);
            drawSheet(c, w, h);
        }

        drawSoftBar(c, w, h);
        if (snack != null) drawSnack(c, w, h);
    }

    private void drawTabBar(Canvas c, int w) {
        fill.setColor(t.surfaceContainer);
        c.drawRect(0, 0, w, tabH, fill);

        float margin = 6 * d;
        float gap = 5 * d;
        float cellW = (w - 2 * margin - 2 * gap) / 3f;
        float pillTop = 4 * d;
        float pillBot = tabH - 4 * d;
        float rad = (pillBot - pillTop) / 2f;

        text.setTypeface(medium);
        float ts = Math.min(14.5f * sp, 16.5f * d);
        text.setTextSize(ts);

        for (int i = 0; i < 3; i++) {
            float x = margin + i * (cellW + gap);
            boolean sel = (i == tab);
            if (sel) {
                fill.setColor(t.primaryContainer);
                r.set(x, pillTop, x + cellW, pillBot);
                c.drawRoundRect(r, rad, rad, fill);
                text.setColor(t.onPrimaryContainer);
            } else {
                text.setColor(t.onSurfaceVariant);
            }
            String label = TAB_NAMES[i];
            float tw = text.measureText(label);
            float baseY = (pillTop + pillBot) / 2f - (text.ascent() + text.descent()) / 2f;
            c.drawText(label, x + (cellW - tw) / 2f, baseY, text);

            boolean activeOnTab = (i == TAB_LED && (serviceMode == TorchService.MODE_STEADY || serviceMode == TorchService.MODE_STROBE))
                    || (i == TAB_SOS && serviceMode == TorchService.MODE_SOS)
                    || (i == TAB_MORSE && serviceMode == TorchService.MODE_MORSE);
            if (activeOnTab) {
                fill.setColor(t.primary);
                c.drawCircle(x + cellW - 7 * d, pillTop + 6 * d, 3.2f * d, fill);
            }
        }
    }

    // ---------------- Вкладка 1: Свет (LED + стробоскоп) ----------------

    private void drawLedTab(Canvas c, int w, float top, float bot) {
        boolean active = (serviceMode == TorchService.MODE_STEADY || serviceMode == TorchService.MODE_STROBE);
        boolean lit = active && lampOn;
        float availH = bot - top;
        float cx = w / 2f;
        float cy = top + availH * 0.33f;
        float rad = Math.min(w * 0.25f, availH * 0.24f);

        if (lit) {
            fill.setColor(ThemeColors.withAlpha(t.primary, 0x30));
            c.drawCircle(cx, cy, rad * 1.38f, fill);
            fill.setColor(ThemeColors.withAlpha(t.primary, 0x55));
            c.drawCircle(cx, cy, rad * 1.18f, fill);
        }

        fill.setColor(active ? t.primary : t.surfaceContainerHigh);
        c.drawCircle(cx, cy, rad, fill);

        if (!active) {
            stroke.setColor(t.outlineVariant);
            stroke.setStrokeWidth(2 * d);
            c.drawCircle(cx, cy, rad, stroke);
        }

        drawTorchGlyph(c, cx, cy, rad * 0.54f, active ? t.onPrimary : t.onSurfaceVariant, lit);

        float statusY = cy + rad + 26 * d;
        text.setTypeface(medium);
        text.setTextSize(20 * sp);
        text.setColor(active ? t.primary : t.onSurface);
        String stText = active ? "ВКЛЮЧЁН" : "ВЫКЛЮЧЕН";
        c.drawText(stText, cx - text.measureText(stText) / 2f, statusY, text);

        float pillH = Math.max(38 * d, 15.5f * sp * 2.3f);
        float pillTop = Math.min(statusY + 14 * d, bot - pillH - 36 * d);
        drawSettingPill(c, w, pillTop, pillH, "Режим (↑↓)", TorchService.STROBE_NAMES[strobeIdx]);

        float dotsY = pillTop + pillH + 12 * d;
        float dotGap = 12 * d;
        float startX = cx - (TorchService.STROBE_NAMES.length - 1) * dotGap / 2f;
        for (int i = 0; i < TorchService.STROBE_NAMES.length; i++) {
            fill.setColor(i == strobeIdx ? t.primary : t.outlineVariant);
            c.drawCircle(startX + i * dotGap, dotsY, i == strobeIdx ? 3.5f * d : 2.5f * d, fill);
        }

        text.setTypeface(regular);
        text.setTextSize(12.5f * sp);
        text.setColor(t.onSurfaceVariant);
        String hint = "0 — быстрый SOS · ←→ вкладки";
        c.drawText(hint, cx - text.measureText(hint) / 2f, bot - 6 * d, text);
    }

    private void drawTorchGlyph(Canvas c, float cx, float cy, float sz, int color, boolean rays) {
        fill.setColor(color);
        stroke.setColor(color);
        stroke.setStrokeWidth(Math.max(2f, sz * 0.14f));
        path.reset();
        float topY = cy - sz * 0.45f;
        float headBot = cy - sz * 0.05f;
        float botY = cy + sz * 0.85f;
        path.moveTo(cx - sz * 0.48f, topY);
        path.lineTo(cx + sz * 0.48f, topY);
        path.lineTo(cx + sz * 0.24f, headBot);
        path.lineTo(cx + sz * 0.24f, botY);
        path.lineTo(cx - sz * 0.24f, botY);
        path.lineTo(cx - sz * 0.24f, headBot);
        path.close();
        c.drawPath(path, fill);

        if (rays) {
            float rTop = topY - sz * 0.42f;
            float rBot = topY - sz * 0.16f;
            c.drawLine(cx, rBot, cx, rTop, stroke);
            c.drawLine(cx - sz * 0.34f, rBot + sz * 0.04f, cx - sz * 0.56f, rTop + sz * 0.12f, stroke);
            c.drawLine(cx + sz * 0.34f, rBot + sz * 0.04f, cx + sz * 0.56f, rTop + sz * 0.12f, stroke);
        }
    }

    // ---------------- Вкладка 2: SOS ----------------

    private void drawSosTab(Canvas c, int w, float top, float bot) {
        boolean running = (serviceMode == TorchService.MODE_SOS);
        boolean lit = running && lampOn;
        float cx = w / 2f;
        float availH = bot - top;

        float cy = top + availH * 0.27f;
        float rad = Math.min(w * 0.23f, availH * 0.20f);
        int sosRed = 0xFFD93025;
        if (lit) {
            fill.setColor(0x40D93025);
            c.drawCircle(cx, cy, rad * 1.38f, fill);
            fill.setColor(0x70D93025);
            c.drawCircle(cx, cy, rad * 1.18f, fill);
        }
        fill.setColor(running ? sosRed : t.surfaceContainerHigh);
        c.drawCircle(cx, cy, rad, fill);
        if (!running) {
            stroke.setColor(sosRed);
            stroke.setStrokeWidth(2.5f * d);
            c.drawCircle(cx, cy, rad, stroke);
        }
        text.setTypeface(medium);
        text.setTextSize(24 * sp);
        text.setColor(running ? 0xFFFFFFFF : sosRed);
        String sos = "SOS";
        c.drawText(sos, cx - text.measureText(sos) / 2f, cy - (text.ascent() + text.descent()) / 2f, text);

        float barY = cy + rad + 22 * d;
        drawSosPattern(c, cx, barY, running, lit);

        float rowH = Math.max(36 * d, 15 * sp * 2.2f);
        float gap = 8 * d;
        float cardTop = Math.min(barY + 22 * d, bot - (2 * rowH + gap) - 24 * d);

        drawSettingPill(c, w, cardTop, rowH, "Скорость (↑↓)", TorchService.SPEED_NAMES[speed]);
        drawSettingPill(c, w, cardTop + rowH + gap, rowH, "Звук (#)", sound ? "Вкл" : "Выкл");

        text.setTypeface(regular);
        text.setTextSize(13 * sp);
        text.setColor(running ? sosRed : t.onSurfaceVariant);
        String st = running ? "Идёт передача SOS…" : "OK — запуск / стоп SOS";
        c.drawText(st, cx - text.measureText(st) / 2f, bot - 6 * d, text);
    }

    private void drawSosPattern(Canvas c, float cx, float cy, boolean running, boolean lit) {
        float dotW = 9 * d, dashW = 22 * d, h = 9 * d, gap = 5 * d, grpGap = 10 * d;
        float totalW = 6 * dotW + 3 * dashW + 6 * gap + 2 * grpGap;
        float x = cx - totalW / 2f;

        int activeIdx = -1;
        if (running && activeChar >= 0 && activeSym >= 0) {
            activeIdx = activeChar * 3 + activeSym;
        }

        for (int i = 0; i < 9; i++) {
            boolean isDash = (i >= 3 && i <= 5);
            float ew = isDash ? dashW : dotW;
            boolean isCurrent = (i == activeIdx);
            if (isCurrent && lit) {
                fill.setColor(0xFFD93025);
            } else if (isCurrent) {
                fill.setColor(t.primary);
            } else {
                fill.setColor(t.surfaceContainerHighest);
            }
            r.set(x, cy - h / 2f, x + ew, cy + h / 2f);
            c.drawRoundRect(r, h / 2f, h / 2f, fill);
            x += ew + (i == 2 || i == 5 ? grpGap : gap);
        }
    }

    private void drawSettingPill(Canvas c, int w, float top, float h, String left, String right) {
        r.set(pad * 1.5f, top, w - pad * 1.5f, top + h);
        fill.setColor(t.surfaceContainer);
        c.drawRoundRect(r, 12 * d, 12 * d, fill);

        float baseY = r.centerY() - (text.ascent() + text.descent()) / 2f;
        text.setTypeface(regular);
        text.setTextSize(14 * sp);
        text.setColor(t.onSurfaceVariant);
        c.drawText(left, r.left + 12 * d, baseY, text);

        text.setTypeface(medium);
        text.setColor(t.primary);
        float rw = text.measureText(right);
        c.drawText(right, r.right - 12 * d - rw, baseY, text);
    }

    // ---------------- Вкладка 3: Морзе (Список и Плеер) ----------------

    int morseVisibleRows() {
        int h = getHeight();
        if (h == 0) return 5;
        float avail = h - tabH - 4 * d - softH;
        float rowH = Math.max(52 * d, 15 * sp * 3.4f);
        return Math.max(1, (int) (avail / rowH));
    }

    private void drawMorseList(Canvas c, int w, float top, float bot) {
        int n = morseRows.length;
        if (n == 0) return;
        float avail = bot - top;
        float rowH = Math.max(52 * d, 15 * sp * 3.4f);
        int vis = Math.max(1, (int) (avail / rowH));
        if (morseSel < morseTop) morseTop = morseSel;
        if (morseSel >= morseTop + vis) morseTop = morseSel - vis + 1;
        if (morseTop < 0) morseTop = 0;

        float y = top + 2 * d;
        for (int i = morseTop; i < n && i < morseTop + vis; i++) {
            MorseRow row = morseRows[i];
            boolean sel = (i == morseSel);
            r.set(pad, y + 2 * d, w - pad, y + rowH - 3 * d);
            fill.setColor(sel ? t.primaryContainer : t.surfaceContainer);
            c.drawRoundRect(r, 14 * d, 14 * d, fill);

            float innerL = r.left + 12 * d;
            float innerR = r.right - 12 * d;
            float maxW = innerR - innerL;

            float titleY = r.top + 20 * d;
            if (row.desc != null && !row.desc.isEmpty()) {
                text.setTextSize(12 * sp);
                text.setTypeface(regular);
                text.setColor(sel ? t.onPrimaryContainer : t.onSurfaceVariant);
                String dStr = ellipsize(row.desc, text, maxW * 0.48f);
                float dw = text.measureText(dStr);
                c.drawText(dStr, innerR - dw, titleY, text);

                text.setTypeface(medium);
                text.setTextSize(15.5f * sp);
                text.setColor(sel ? t.onPrimaryContainer : t.onSurface);
                String tStr = ellipsize(row.text, text, maxW - dw - 8 * d);
                c.drawText(tStr, innerL, titleY, text);
            } else {
                text.setTypeface(medium);
                text.setTextSize(15.5f * sp);
                text.setColor(sel ? t.onPrimaryContainer : t.onSurface);
                String tStr = ellipsize(row.text, text, maxW);
                c.drawText(tStr, innerL, titleY, text);
            }

            text.setTypeface(regular);
            text.setTextSize(13.5f * sp);
            text.setColor(sel ? t.primary : t.onSurfaceVariant);
            String mStr = ellipsize(row.morse, text, maxW);
            c.drawText(mStr, innerL, r.bottom - 9 * d, text);

            y += rowH;
        }

        if (n > vis) {
            float barX = w - 3 * d;
            float trackH = avail - 8 * d;
            float thumbH = Math.max(18 * d, trackH * vis / n);
            float thumbY = top + 4 * d + (trackH - thumbH) * morseTop / Math.max(1, n - vis);
            fill.setColor(t.outlineVariant);
            r.set(barX - 2 * d, thumbY, barX, thumbY + thumbH);
            c.drawRoundRect(r, 2 * d, 2 * d, fill);
        }
    }

    private void drawMorsePlayer(Canvas c, int w, float top, float bot) {
        if (playerPlan == null) return;
        boolean running = (serviceMode == TorchService.MODE_MORSE);
        boolean lit = running && lampOn;
        float cx = w / 2f;

        float cardTop = top + 6 * d;
        float cardH = 88 * d;
        r.set(pad * 1.2f, cardTop, w - pad * 1.2f, cardTop + cardH);
        fill.setColor(t.surfaceContainer);
        c.drawRoundRect(r, 16 * d, 16 * d, fill);

        float dotX = r.right - 16 * d;
        float dotY = r.top + 16 * d;
        if (lit) {
            fill.setColor(ThemeColors.withAlpha(t.primary, 0x50));
            c.drawCircle(dotX, dotY, 11 * d, fill);
        }
        fill.setColor(lit ? t.primary : t.outlineVariant);
        c.drawCircle(dotX, dotY, 6 * d, fill);

        String full = playerPlan.text;
        text.setTypeface(medium);
        text.setTextSize(20 * sp);
        float maxW = r.width() - 36 * d;
        int start = 0;
        int end = full.length();
        if (text.measureText(full) > maxW) {
            int focus = (running && activeChar >= 0) ? activeChar : 0;
            start = Math.max(0, focus - 4);
            while (end > start + 1 && text.measureText(full.substring(start, end)) > maxW) {
                if (end - 1 > focus + 4) end--;
                else start++;
            }
        }
        String slice = full.substring(start, end);
        float sliceW = text.measureText(slice);
        float tx = r.left + (r.width() - 16 * d - sliceW) / 2f;
        if (tx < r.left + 12 * d) tx = r.left + 12 * d;
        float ty = r.top + 36 * d;

        for (int i = start; i < end; i++) {
            String ch = full.substring(i, i + 1);
            boolean isCur = running && (i == activeChar);
            text.setColor(isCur ? t.primary : t.onSurface);
            c.drawText(ch, tx, ty, text);
            tx += text.measureText(ch);
        }

        String curCode = (running && activeChar >= 0 && activeChar < playerPlan.codes.length)
                ? playerPlan.codes[activeChar] : null;
        if (curCode != null) {
            drawActiveCharMorse(c, cx, r.top + 66 * d, curCode, activeSym, lit);
        } else {
            text.setTypeface(regular);
            text.setTextSize(14 * sp);
            text.setColor(t.onSurfaceVariant);
            String allM = ellipsize(Morse.toDisplay(full), text, r.width() - 24 * d);
            c.drawText(allM, cx - text.measureText(allM) / 2f, r.top + 68 * d, text);
        }

        float trTop = cardTop + cardH + 10 * d;
        text.setTypeface(regular);
        text.setTextSize(13.5f * sp);
        text.setColor(t.onSurfaceVariant);
        String disp = Morse.toDisplay(full);
        String line1 = ellipsize(disp, text, w - 24 * d);
        c.drawText(line1, cx - text.measureText(line1) / 2f, trTop + 14 * d, text);

        float rowH = Math.max(33 * d, 14 * sp * 2.1f);
        float gap = 6 * d;
        float pTop = Math.min(trTop + 26 * d, bot - (3 * rowH + 2 * gap) - 6 * d);
        drawSettingPill(c, w, pTop, rowH, "Скорость (↑↓)", TorchService.SPEED_NAMES[speed]);
        drawSettingPill(c, w, pTop + rowH + gap, rowH, "Повтор (#)", repeat ? "Цикл" : "Один раз");
        drawSettingPill(c, w, pTop + 2 * (rowH + gap), rowH, "Звук (*)", sound ? "Вкл" : "Выкл");
    }

    private void drawActiveCharMorse(Canvas c, float cx, float cy, String code, int curSym, boolean lit) {
        float dotW = 12 * d, dashW = 30 * d, h = 11 * d, gap = 7 * d;
        float total = 0;
        for (int i = 0; i < code.length(); i++) {
            total += (code.charAt(i) == '-' ? dashW : dotW);
            if (i + 1 < code.length()) total += gap;
        }
        float x = cx - total / 2f;
        for (int i = 0; i < code.length(); i++) {
            float ew = code.charAt(i) == '-' ? dashW : dotW;
            boolean active = (i == curSym);
            if (active && lit) fill.setColor(t.primary);
            else if (active) fill.setColor(t.outline);
            else fill.setColor(t.surfaceContainerHighest);
            r.set(x, cy - h / 2f, x + ew, cy + h / 2f);
            c.drawRoundRect(r, h / 2f, h / 2f, fill);
            x += ew + gap;
        }
    }

    // ---------------- Ввод текста (TT9) ----------------

    private void drawInputCard(Canvas c, int w, int h) {
        float top = inputCardTop();
        float cardH = Math.min(h - softH - top - 10 * d, 168 * d);
        r.set(10 * d, top, w - 10 * d, top + cardH);
        fill.setColor(t.surfaceContainer);
        c.drawRoundRect(r, 18 * d, 18 * d, fill);

        text.setTypeface(medium);
        text.setTextSize(16 * sp);
        text.setColor(t.onSurface);
        c.drawText("Текст в азбуку Морзе", r.left + 12 * d, top + 22 * d, text);

        float prevY = top + inputTitleH() + 56 * d;
        text.setTypeface(regular);
        text.setTextSize(13 * sp);
        text.setColor(t.onSurfaceVariant);
        c.drawText("Код Морзе:", r.left + 12 * d, prevY, text);

        text.setTypeface(medium);
        text.setTextSize(15 * sp);
        text.setColor(t.primary);
        String pv = (inputPreview == null || inputPreview.isEmpty()) ? "— введите слово —" : inputPreview;
        String line = ellipsize(pv, text, r.width() - 24 * d);
        c.drawText(line, r.left + 12 * d, prevY + 22 * d, text);
    }

    // ---------------- Выдвижная панель меню ----------------

    private void drawSheet(Canvas c, int w, int h) {
        float bottom = h - softH;
        float rowH = Math.max(38 * d, 15.5f * sp * 2.4f);
        float headH = Math.max(36 * d, 16 * sp * 2.1f);
        int maxVis = Math.max(2, (int) ((bottom - 24 * d - headH) / rowH));
        int vis = Math.min(sheet.size(), maxVis);
        if (sheet.sel < sheet.top) sheet.top = sheet.sel;
        if (sheet.sel >= sheet.top + vis) sheet.top = sheet.sel - vis + 1;
        if (sheet.top < 0) sheet.top = 0;

        float sheetH = headH + vis * rowH + 8 * d;
        float top = bottom - sheetH;

        r.set(0, top, w, bottom + 16 * d);
        fill.setColor(t.surfaceContainer);
        c.drawRoundRect(r, 20 * d, 20 * d, fill);

        text.setTypeface(medium);
        text.setTextSize(16 * sp);
        text.setColor(t.onSurface);
        c.drawText(sheet.title, 16 * d, top + headH * 0.65f, text);

        float y = top + headH;
        for (int i = sheet.top; i < sheet.top + vis && i < sheet.size(); i++) {
            boolean sel = (i == sheet.sel);
            r.set(8 * d, y + 2 * d, w - 8 * d, y + rowH - 2 * d);
            if (sel) {
                fill.setColor(t.primaryContainer);
                c.drawRoundRect(r, 12 * d, 12 * d, fill);
            }

            float baseY = r.centerY() - (text.ascent() + text.descent()) / 2f;
            String val = sheet.value != null && i < sheet.value.length ? sheet.value[i] : null;
            float valW = 0;
            if (val != null) {
                boolean adj = sheet.adjust != null && i < sheet.adjust.length && sheet.adjust[i];
                String dispVal = (sel && adj) ? ("◄ " + val + " ►") : val;
                text.setTypeface(medium);
                text.setTextSize(14 * sp);
                text.setColor(sel ? t.primary : t.onSurfaceVariant);
                valW = text.measureText(dispVal) + 8 * d;
                c.drawText(dispVal, r.right - 12 * d - text.measureText(dispVal), baseY, text);
            }

            text.setTypeface(sel ? medium : regular);
            text.setTextSize(15 * sp);
            text.setColor(sel ? t.onPrimaryContainer : t.onSurface);
            String m = ellipsize(sheet.main[i], text, r.width() - 24 * d - valW);
            c.drawText(m, r.left + 12 * d, baseY, text);

            y += rowH;
        }
    }

    // ---------------- Бар софт-клавиш и снэкбар ----------------

    private void drawSoftBar(Canvas c, int w, int h) {
        float top = h - softH;
        fill.setColor(t.surfaceContainerHigh);
        c.drawRect(0, top, w, h, fill);

        String left, center, right;
        if (inputOpen) {
            left = "Готово";
            center = "OK";
            right = "Стереть";
        } else if (sheet != null) {
            left = "";
            center = "Выбрать";
            right = "Назад";
        } else if (tab == TAB_MORSE && morsePlayerOpen) {
            left = "Меню";
            center = serviceMode == TorchService.MODE_MORSE ? "Стоп" : "Старт";
            right = "Назад";
        } else if (tab == TAB_MORSE) {
            left = "Меню";
            center = (morseSel == 0) ? "Ввести" : "Открыть";
            right = "Выход";
        } else if (tab == TAB_SOS) {
            left = "Меню";
            center = serviceMode == TorchService.MODE_SOS ? "Стоп" : "SOS";
            right = "Выход";
        } else {
            boolean active = (serviceMode == TorchService.MODE_STEADY || serviceMode == TorchService.MODE_STROBE);
            left = "Меню";
            center = active ? "Выкл" : "Вкл";
            right = "Выход";
        }

        float baseY = top + softH / 2f - (text.ascent() + text.descent()) / 2f;
        text.setTextSize(14.5f * sp);

        text.setTypeface(regular);
        text.setColor(t.onSurfaceVariant);
        if (!left.isEmpty()) c.drawText(left, 10 * d, baseY, text);
        if (!right.isEmpty()) c.drawText(right, w - 10 * d - text.measureText(right), baseY, text);

        text.setTypeface(medium);
        text.setColor(t.primary);
        c.drawText(center, (w - text.measureText(center)) / 2f, baseY, text);
    }

    private void drawSnack(Canvas c, int w, int h) {
        text.setTypeface(regular);
        text.setTextSize(14 * sp);
        String s = ellipsize(snack, text, w - 40 * d);
        float tw = text.measureText(s);
        float bw = tw + 24 * d;
        float bh = 32 * d;
        float bx = (w - bw) / 2f;
        float by = h - softH - bh - 10 * d;
        r.set(bx, by, bx + bw, by + bh);
        fill.setColor(t.onSurface);
        c.drawRoundRect(r, 12 * d, 12 * d, fill);
        text.setColor(t.surface);
        c.drawText(s, bx + 12 * d, r.centerY() - (text.ascent() + text.descent()) / 2f, text);
    }

    private static String ellipsize(String s, TextPaint p, float maxW) {
        if (s == null) return "";
        if (p.measureText(s) <= maxW) return s;
        String ell = "…";
        float ew = p.measureText(ell);
        int end = s.length();
        while (end > 0 && p.measureText(s, 0, end) + ew > maxW) end--;
        return s.substring(0, end) + ell;
    }
}
