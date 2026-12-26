package dev.pocketllama.tts;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The native backbone expects spoken text. Expand common integers and leading-zero codes. */
final class ZonosText {
    private static final Pattern INTEGER = Pattern.compile("[0-9]+");
    private static final Pattern DATE =
            Pattern.compile(
                    "(?<![0-9])(?:([0-9]{4})-([0-9]{1,2})-([0-9]{1,2})|([0-9]{1,2})([./])([0-9]{1,2})\\5([0-9]{4}))(?![0-9])");
    private static final String[] MONTHS_RU =
            ("января февраля марта апреля мая июня июля августа сентября октября ноября декабря")
                    .split(" ");
    private static final String[] MONTHS_EN =
            ("January February March April May June July August September October November"
                            + " December")
                    .split(" ");
    private static final String[] ORDINAL =
            ("нулевое первое второе третье четвёртое пятое шестое седьмое восьмое девятое десятое"
                 + " одиннадцатое двенадцатое тринадцатое четырнадцатое пятнадцатое шестнадцатое"
                 + " семнадцатое восемнадцатое девятнадцатое двадцатое тридцатое сороковое"
                 + " пятидесятое шестидесятое семидесятое восьмидесятое девяностое")
                    .split(" ");
    private static final String[] RU =
            ("ноль один два три четыре пять шесть семь восемь девять десять одиннадцать двенадцать"
                 + " тринадцать четырнадцать пятнадцать шестнадцать семнадцать восемнадцать"
                 + " девятнадцать")
                    .split(" ");
    private static final String[] EN =
            ("zero one two three four five six seven eight nine ten eleven twelve thirteen "
                            + "fourteen fifteen sixteen seventeen eighteen nineteen")
                    .split(" ");
    private static final String[] RU_TENS =
            "двадцать тридцать сорок пятьдесят шестьдесят семьдесят восемьдесят девяносто"
                    .split(" ");
    private static final String[] EN_TENS =
            "twenty thirty forty fifty sixty seventy eighty ninety".split(" ");
    private static final String[] HUNDREDS =
            "сто двести триста четыреста пятьсот шестьсот семьсот восемьсот девятьсот".split(" ");
    private static final String[][] SCALES = {
        {"тысяча", "тысячи", "тысяч", "thousand"},
        {"миллион", "миллиона", "миллионов", "million"},
        {"миллиард", "миллиарда", "миллиардов", "billion"}
    };

    private ZonosText() {}

    static List<String> normalize(List<String> phrases, String language, String fallback) {
        boolean russian = !"en".equals(fallback);
        List<String> result = new ArrayList<>();
        int expanded = 0;
        for (String phrase : phrases) {
            int cyrillic = 0, latin = 0;
            for (int i = 0; i < phrase.length(); i++) {
                char c = phrase.charAt(i);
                if (c >= '\u0400' && c <= '\u04ff') cyrillic++;
                if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) latin++;
            }
            if (!"auto".equals(language)) russian = "ru".equals(language);
            else if (latin + cyrillic != 0) russian = cyrillic * 2 >= latin;

            phrase = dates(phrase, russian);
            Matcher digits = INTEGER.matcher(phrase);
            if (digits.find()) {
                StringBuffer out = new StringBuffer();
                do {
                    digits.appendReplacement(out, words(digits.group(), russian));
                } while (digits.find());
                digits.appendTail(out);
                phrase = out.toString();
            }
            expanded += phrase.length();
            if (expanded > 128 * 1024) throw new IllegalArgumentException("length");
            if (phrase.length() <= 251) result.add(phrase);
            else result.addAll(SpeechText.prepare(phrase, false));
            if (result.size() > 4096) throw new IllegalArgumentException("length");
        }
        return result;
    }

    private static String ordinal(int n) {
        if (n < 20) return ORDINAL[n];
        if (n % 10 == 0) return ORDINAL[18 + n / 10];
        return RU_TENS[n / 10 - 2] + " " + ORDINAL[n % 10];
    }

    private static String dates(String phrase, boolean russian) {
        Matcher m = DATE.matcher(phrase);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            boolean iso = m.group(1) != null, us = !russian && "/".equals(m.group(5));
            int year = Integer.parseInt(m.group(iso ? 1 : 7));
            int month = Integer.parseInt(m.group(iso ? 2 : us ? 4 : 6));
            int day = Integer.parseInt(m.group(iso ? 3 : us ? 6 : 4));
            try {
                LocalDate.of(year, month, day);
            } catch (DateTimeException invalid) {
                continue;
            }
            String spoken;
            if (russian) {
                spoken = ordinal(day) + " " + MONTHS_RU[month - 1] + " ";
                if (year > 2000 && year < 2100) {
                    String suffix = ordinal(year - 2000);
                    spoken +=
                            "две тысячи "
                                    + suffix.substring(0, suffix.length() - 2)
                                    + (suffix.endsWith("ье") ? "ьего" : "ого")
                                    + " года";
                } else if (year == 2000) spoken += "двухтысячного года";
                else spoken += year;
            } else spoken = MONTHS_EN[month - 1] + " " + day + ", " + year;
            m.appendReplacement(out, spoken);
        }
        if (out.length() == 0) return phrase;
        return m.appendTail(out).toString();
    }

    private static String words(String raw, boolean russian) {
        StringJoiner out = new StringJoiner(" ");
        String[] ones = russian ? RU : EN;
        if (raw.length() > 12 || raw.startsWith("0")) {
            for (int i = 0; i < raw.length(); i++) out.add(ones[raw.charAt(i) - '0']);
            return out.toString();
        }
        for (int group = (raw.length() - 1) / 3; group >= 0; --group) {
            int end = raw.length() - 3 * group;
            int value = Integer.parseInt(raw.substring(Math.max(0, end - 3), end));
            if (value == 0) continue;
            if (value >= 100) {
                if (russian) out.add(HUNDREDS[value / 100 - 1]);
                else out.add(EN[value / 100]).add("hundred");
            }
            int last = value % 100;
            if (last >= 20) {
                out.add((russian ? RU_TENS : EN_TENS)[last / 10 - 2]);
                last %= 10;
            }
            if (russian && group == 1 && (last == 1 || last == 2))
                out.add(last == 1 ? "одна" : "две");
            else if (last != 0) out.add(ones[last]);
            if (group > 0) {
                int form = last == 1 ? 0 : last >= 2 && last <= 4 ? 1 : 2;
                out.add(SCALES[group - 1][russian ? form : 3]);
            }
        }
        return out.toString();
    }
}
