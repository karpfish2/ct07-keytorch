package io.github.keytorch;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Азбука Морзе: кириллица (ГОСТ / ITU), латиница (ITU), цифры и знаки препинания.
 * Строит план импульсов (точка = 1 ед., тире = 3 ед., паузы 1 / 3 / 7 ед.) с привязкой
 * к индексу буквы и символа, чтобы экран подсвечивал текущую передаваемую точку/тире.
 */
final class Morse {

    static final class Preset {
        final String text;
        final String desc;
        final boolean prosign;

        Preset(String text, String desc, boolean prosign) {
            this.text = text;
            this.desc = desc;
            this.prosign = prosign;
        }
    }

    static final Preset[] PRESETS = {
            new Preset("SOS", "Сигнал бедствия", true),
            new Preset("ПОМОГИТЕ", "Просьба о помощи", false),
            new Preset("Я ЗДЕСЬ", "Указать место", false),
            new Preset("ОПАСНО", "Предупреждение", false),
            new Preset("СТОП", "Остановиться", false),
            new Preset("ЖДИ", "Подожди", false),
            new Preset("ИДУ", "Иду к вам", false),
            new Preset("ОК", "Всё в порядке", false),
            new Preset("ДА", "Подтверждение", false),
            new Preset("НЕТ", "Отрицание", false),
            new Preset("ПРИВЕТ", "Приветствие", false),
            new Preset("СПАСИБО", "Благодарность", false),
            new Preset("73", "Наилучшие пожелания", false),
            new Preset("CQ", "Всем-всем (вызов)", false),
            new Preset("HELP", "Помощь (междунар.)", false),
            new Preset("HELLO", "Привет (междунар.)", false),
    };

    static final class Step {
        final boolean on;
        final int units;
        final int charIdx;
        final int symIdx;

        Step(boolean on, int units, int charIdx, int symIdx) {
            this.on = on;
            this.units = units;
            this.charIdx = charIdx;
            this.symIdx = symIdx;
        }
    }

    static final class Plan {
        final String text;
        final String[] codes;
        final Step[] steps;

        Plan(String text, String[] codes, Step[] steps) {
            this.text = text;
            this.codes = codes;
            this.steps = steps;
        }

        boolean isEmpty() {
            return steps.length == 0;
        }
    }

    private static final Map<Character, String> MAP = new HashMap<Character, String>();

    static {
        // Кириллица (русская азбука Морзе)
        put('А', ".-");     put('Б', "-...");   put('В', ".--");    put('Г', "--.");
        put('Д', "-..");    put('Е', ".");      put('Ё', ".");      put('Ж', "...-");
        put('З', "--..");   put('И', "..");     put('Й', ".---");   put('К', "-.-");
        put('Л', ".-..");   put('М', "--");     put('Н', "-.");     put('О', "---");
        put('П', ".--.");   put('Р', ".-.");    put('С', "...");    put('Т', "-");
        put('У', "..-");    put('Ф', "..-.");   put('Х', "....");   put('Ц', "-.-.");
        put('Ч', "---.");   put('Ш', "----");   put('Щ', "--.-");   put('Ъ', "--.--");
        put('Ы', "-.--");   put('Ь', "-..-");   put('Э', "..-..");  put('Ю', "..--");
        put('Я', ".-.-");

        // Латиница (международная ITU)
        put('A', ".-");     put('B', "-...");   put('C', "-.-.");   put('D', "-..");
        put('E', ".");      put('F', "..-.");   put('G', "--.");    put('H', "....");
        put('I', "..");     put('J', ".---");   put('K', "-.-");    put('L', ".-..");
        put('M', "--");     put('N', "-.");     put('O', "---");    put('P', ".--.");
        put('Q', "--.-");   put('R', ".-.");    put('S', "...");    put('T', "-");
        put('U', "..-");    put('V', "...-");   put('W', ".--");    put('X', "-..-");
        put('Y', "-.--");   put('Z', "--..");

        // Цифры
        put('0', "-----");  put('1', ".----");  put('2', "..---");  put('3', "...--");
        put('4', "....-");  put('5', ".....");  put('6', "-....");  put('7', "--...");
        put('8', "---..");  put('9', "----.");

        // Знаки препинания
        put('.', ".-.-.-"); put(',', "--..--"); put('?', "..--.."); put('!', "-.-.--");
        put('/', "-..-.");  put('-', "-....-"); put(':', "---..."); put('+', ".-.-.");
        put('=', "-...-");  put('@', ".--.-.");
    }

    private static void put(char c, String code) {
        MAP.put(Character.valueOf(c), code);
    }

    static String codeOf(char ch) {
        return MAP.get(Character.valueOf(Character.toUpperCase(ch)));
    }

    /** Красивое представление кода (• и —) для отображения на экране. */
    static String pretty(String rawCode) {
        if (rawCode == null) return "";
        StringBuilder sb = new StringBuilder(rawCode.length());
        for (int i = 0; i < rawCode.length(); i++) {
            char c = rawCode.charAt(i);
            if (c == '.') sb.append('•');
            else if (c == '-') sb.append('—');
            else sb.append(c);
        }
        return sb.toString();
    }

    /** Перевод всей строки в читаемый код Морзе (слова через « / »). */
    static String toDisplay(String input) {
        if (input == null) return "";
        String s = input.trim().toUpperCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder();
        boolean prevSpace = false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (Character.isWhitespace(ch)) {
                if (sb.length() > 0 && !prevSpace) {
                    sb.append(" / ");
                    prevSpace = true;
                }
                continue;
            }
            String code = codeOf(ch);
            if (code == null) continue;
            if (sb.length() > 0 && !prevSpace) sb.append(' ');
            sb.append(pretty(code));
            prevSpace = false;
        }
        return sb.toString();
    }

    /**
     * Компилирует текст в последовательность шагов ON/OFF.
     * При prosign=true (для SOS) пауза между буквами равна 1 ед. (слитный просайн).
     */
    static Plan compile(String raw, boolean prosign) {
        String s = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        int len = s.length();
        String[] codes = new String[len];
        List<Step> steps = new ArrayList<Step>();
        boolean needWordGap = false;
        boolean hasAny = false;

        for (int i = 0; i < len; i++) {
            char ch = s.charAt(i);
            if (Character.isWhitespace(ch)) {
                if (hasAny) needWordGap = true;
                continue;
            }
            String code = codeOf(ch);
            if (code == null) continue;
            codes[i] = code;

            if (hasAny) {
                if (needWordGap) {
                    steps.add(new Step(false, 7, i, -1));
                } else {
                    steps.add(new Step(false, prosign ? 1 : 3, i, -1));
                }
            }
            needWordGap = false;
            hasAny = true;

            for (int j = 0; j < code.length(); j++) {
                if (j > 0) steps.add(new Step(false, 1, i, j));
                int units = code.charAt(j) == '-' ? 3 : 1;
                steps.add(new Step(true, units, i, j));
            }
        }
        return new Plan(s, codes, steps.toArray(new Step[steps.size()]));
    }
}
