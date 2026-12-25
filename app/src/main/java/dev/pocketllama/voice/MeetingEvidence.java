package dev.pocketllama.voice;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Short verbatim excerpts from one token-bounded group of turns. The model ranks turn numbers. It
 * cannot write a quote, a name, a date or a link. Strong cues survive a missed selection; weaker
 * ones need a vote in the matching section.
 */
final class MeetingEvidence {
    enum Section {
        BRIEF("Кратко", "Overview"),
        DECISIONS("Решения", "Decisions"),
        TASKS("Задачи", "Tasks"),
        QUESTIONS("Открытые вопросы", "Open questions");
        private final String ru, en;

        Section(String ru, String en) {
            this.ru = ru;
            this.en = en;
        }

        String title(boolean english) {
            return english ? en : ru;
        }
    }

    // All these cues end in a word character. Java 21 defaults to an ASCII boundary,
    // unlike earlier JDKs and Android. Keep Cyrillic letters and combining marks together.
    private static final String WORD_END = "(?![\\p{L}\\p{M}\\p{N}_])";
    private static final Pattern TIMECODE =
            Pattern.compile("(?m)^(\\[#\\d{1,9}]) +\\d{2,}:\\d\\d:\\d\\d +");
    // A dash denotes a verbatim selection forwarded by a previous pass.
    private static final Pattern TURN =
            Pattern.compile("^(?:- )?\\[#(\\d{1,9})] +(?:([^:\\n]{0,80}): +)?(.+)$");
    private static final Pattern BOUNDARY = Pattern.compile("(?<=[.!?…])\\s+(?=[\\p{Lu}«“\"\\d])");
    private static final Pattern SPACE = Pattern.compile("[\\p{Cntrl}\\s]+");
    private static final Pattern FILLER =
            words(
                    "^(?:хорошо|да|окей|отлично|понятно|ладно|супер|тогда|спасибо|доброе"
                            + " утро|добрый"
                            + " день|okay|ok|great|fine|yes|sure|good|so|well|right|thanks|thank"
                            + " you|good morning)(?:, +|[.!…]*$)");
    // Match conversational lead-ins without deleting them from the displayed quote.
    private static final Pattern LEAD =
            words(
                    "^(?:(?:тогда|далее|также|дальше|первое|второе|итак|и|да|затем|хорошо|and|then|yes|okay|ok|right|so|well|also|next|um|uh|great|sure|thanks)[.,:]?"
                        + " +){1,3}");
    private static final Pattern UNCERTAIN =
            words(
                    "[?;«»“”\"]|(?<![\\p{L}\\p{N}])(?:если|вроде|может|возможно|наверное|передумали|отменили|но|или|кроме|при"
                        + " условии|пришла"
                        + " идея|if|unless|might|maybe|but|or|except|provided|pending|cancelled|canceled|nothing|hypothetically|would|could|perhaps|assuming|probably|never|попробую|постараюсь|вряд"
                        + " ли|вдруг|пожалуй|по возможности|подумаю|не"
                        + " уверен|hopefully|possibly|apparently|hope to|try"
                        + " to|instead)(?![\\p{L}\\p{N}])");
    private static final Pattern QUALIFIER =
            words(
                    "^(?:если|но|только при|поправка|отмена|точнее|кроме|нет(?=,)|correction|only"
                            + " when|no(?=,)|при"
                            + " условии|хотя|вообще-то|if|unless|but|except|provided|actually|only"
                            + " if)"
                            + WORD_END);
    private static final Pattern DECISION =
            words(
                    "^(?:(?:(?:мы|все|мы все)"
                            + " )?(?:решили|договорились|утвердили|согласовали|выбрали)|принято"
                            + " решение|решено|мы (?:приняли решение|остановились на)|итоговое"
                            + " решение|we(?: have|['’]ve)?(?: all)?"
                            + " (?:decided|agreed|approved|chose|chosen|settled on|signed off"
                            + " on|reached (?:a decision|an agreement))|the (?:final )?decision"
                            + " (?:is|was)|it was decided)"
                            + WORD_END);
    private static final Pattern DECISION_HINT =
            words(
                    "^(?:(?:итак, |итого, |тогда"
                        + " )?(?:фиксируем|оставляем|бер[её]м|принимаем|переносим|(?:мы"
                        + " )?выбираем|решено|утверждаем|закрепляем|запускаем|останавливаемся"
                        + " на)|agreed|final decision|we (?:keep|go"
                        + " with|choose|move|settle|adopt|use|pick|switch|change|drop|accept|reject|raise|roll"
                        + " out|set|launch|start|stick with)|we['’]re going with|we['’]ll go"
                        + " with|it['’]s settled)"
                            + WORD_END);

    private static final Pattern UNRESOLVED =
            words(
                    "(?<![\\p{L}\\p{N}])(?:не"
                        + " (?:согласован[оаы]?|принят[оаы]?|утвержд[её]н[оаы]?|реш[её]н[оаы]?|согласовали|утвердили|решили|приняли|определ[её]н[оаы]?|одобрен[оаы]?|договорились)|оста[её]тся"
                        + " открытым|открытый вопрос|решения"
                        + " нет|(?:not|hasn['’]t|haven['’]t|isn['’]t|wasn['’]t|weren['’]t) (?:yet"
                        + " )?(?:been )?(?:approved|agreed|decided|resolved|adopted)|no decision"
                        + " (?:was|has been) (?:made|taken)|still"
                        + " (?:undecided|open|unresolved)|remains open|open question)"
                            + WORD_END);
    private static final String RU_ACTION =
            "(?:подготовлю|напишу|сделаю|проверю|соберу|пришлю|отправлю|вышлю|позвоню|обновлю|уточню|возьму"
                + " на себя|займусь|сдам|назначу|организую|передам|напечатаю|добавлю|составлю|"
                + "зафиксирую|принесу|согласую|свяжусь|обсужу|выложу|запланирую|оформлю|проведу|посмотрю|разошлю|закажу|запишу|исправлю|создам|внесу|разберусь|переделаю|доработаю|перешлю|подпишу|встречусь|напомню|размещу|перенесу|загружу|выгружу|сверю|покажу|договорюсь|подтвержу|сформирую|посчитаю|включу|отвечу|отдам|спрошу|подберу|завершу|закрою|проконтролирую|забронирую|привезу|прослежу|запущу|беру"
                + " на себя|заполню|проработаю|предоставлю|отработаю|представлю|запрошу|заберу|распечатаю|установлю|перепроверю|выясню|поправлю|оплачу|укажу|выделю|созвонюсь|скину|распишу|сверстаю|попрошу|беру"
                + " в работу)";
    private static final String EN_ACTION =
            "(?:prepare|write|do|check|collect|send|call|update|verify|take care"
                + " of|submit|schedule|organize|deliver|review|print|create|set"
                + " up|post|contact|share|bring|make|draft|publish|take|run|finish|confirm|message|book|order|ask|follow"
                + " up|revise|sign|add|provide|arrange|test|fix|record|present|email|finalize|attach|handle|upload|coordinate|complete|notify|look"
                + " into|work"
                + " on|ping|meet|summarize|copy|forward|circulate|compile|gather|file|report|reach"
                + " out|assign|draw|explore|design|refresh|investigate|outline|follow"
                + " through|remind|talk to|plan|start|track|ship|push|set a date|put together|put"
                + " up|pass on|distribute|reserve|close|lead|build|resolve|request|pick up|pay"
                + " for|remove|put in|produce|buy|look at|finalise|organise|summarise)";
    private static final Pattern COMMITMENT =
            words(
                    "^(?:(?:я (?:тогда |сейчас |сразу |лично )?)?"
                            + RU_ACTION
                            + "|(?:and )?i(?: will|['’]ll| am going to|['’]m going to) "
                            + EN_ACTION
                            + ")"
                            + WORD_END);
    // Imperatives are requests, not necessarily promises by the person speaking.
    private static final String REQUEST_RU =
            "(?:проверь|сделай|подготовь|пришли|отправь|согласуй|собери|уточни|обнови|напиши|передай|добавь|зафиксируй|организуй|составь|позвони|запроси|запиши|отдай|создай|разошли|внеси|покажи|посмотри|выложи|исправь|назначь|возьми|свяжись|свяжитесь|подпиши|заполни|предоставь|загрузи|проработай)(?:те)?";
    private static final Pattern ASSIGNED_RU =
            Pattern.compile(
                    "^(?!(?:Нет|Он|Она|Они|Это|Мы|Все|Завтра|Сегодня|Каждый|Кто)"
                        + " )([А-ЯЁ][а-яё-]{1,39})"
                        + " (?:подготовит|пришл[её]т|отправит|собер[её]т|составит|согласует|заполнит|позвонит|уточнит|проверит|закажет|подпишет|вышлет|обновит|добавит|сделает|передаст|организует|купит|напишет|предоставит|возьм[её]т"
                        + " на себя|отвечает за|бер[её]т на"
                        + " себя|зафиксирует|оформит|свяжется|назначит|укажет|запросит|разошл[её]т)"
                            + WORD_END);
    private static final Pattern REQUEST =
            words(
                    "^(?:(?:пожалуйста,? |коллеги, )?"
                            + REQUEST_RU
                            + "|прошу (?:вас )?[а-яё-]+ть|(?:нам |вам |мне |тебе"
                            + " )?(?:нужно|необходимо|надо) (?:будет )?[а-яё-]+ть|(?:мне |нам"
                            + " )?поручено|задача на (?:сегодня|завтра)|поручаю|(?:please |i"
                            + " (?:must|need to|have to) |(?:you|we)(?: will|['’]ll| must| need to|"
                            + " have to|['’]re going to) )"
                            + EN_ACTION
                            + "|action item)"
                            + WORD_END);
    // "We'll present..." can describe a plan still under discussion. Require
    // a task vote for a collective future without a concrete deadline.
    private static final Pattern COLLECTIVE = words("^we(?: will|['’]ll|['’]re going to) ");
    // Weaker formulations still need a task vote from the model.
    private static final Pattern TASK_HINT =
            words(
                    "^(?:i(?: will|['’]ll| can) (?!not\\b|be\\b|have\\b|try\\b)|please (?!do not"
                            + " |don['’]t |not )|"
                            + EN_ACTION
                            + WORD_END
                            + "|(?:[\\p{L}-]+, )?(?:пожалуйста,?|прошу) (?!не )|я"
                            + " (?:беру|планирую|могу) (?!не ))");
    private static final Pattern NEGATED_REQUEST =
            words(
                    "(?<![\\p{L}])(?:do not|don['’]t|cannot|can['’]t|not to|won['’]t|no longer|не"
                            + " надо|не нужно|не смогу|отбой|не получится)(?![\\p{L}])");
    private static final Pattern NAMED =
            Pattern.compile(
                    "^(?:(?:[Pp]lease )?[Aa]sk ([\\p{Lu}][\\p{Ll}-]{1,39}) to"
                            + " |([\\p{Lu}][\\p{Ll}-]{1,39}), (?:[Pp]lease (?!do not |don['’]t"
                            + " )|[Пп]ожалуйста, (?!не )|"
                            + REQUEST_RU
                            + WORD_END
                            + ")|(?!He |She |We |It |They |You |I |There |This"
                            + " )([A-Z][a-z-]{1,39}) will "
                            + EN_ACTION
                            + WORD_END
                            + ")");

    private static final Pattern UNKNOWN =
            words(
                    "^(?:спикер не определ[её]н|unknown speaker|speaker unknown|unidentified"
                            + " speaker)$");

    private static final String WEEKDAY =
            "(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday)";
    private static final String DAY_EN =
            "(?:(?:next |this )?"
                    + WEEKDAY
                    + "|today|tomorrow)(?: morning| evening| afternoon| night)?";
    private static final String CLOCK = "(?:[01]?[0-9]|2[0-3]):[0-5][0-9]";
    private static final String TIME_EN = "(?:" + CLOCK + "(?: [ap]m)?|(?:0?[1-9]|1[0-2]) [ap]m)";
    private static final String DAY_RU =
            "(?:(?:следующ(?:ей|его|ему)"
                + " )?(?:понедельник[ау]|вторник[ау]|сред[ые]|четверг[ау]|пятниц[ые]|суббот[ые]|воскресень[яю])|[0-9]{1,2}"
                + " (?:января|февраля|марта|апреля|мая|июня|июля|августа|сентября|октября|ноября|декабря))";
    // Move a leading scheduling phrase out of the cue matcher only. Keep
    // the exact text, including its position, for the quote and narration.
    private static final Pattern WHEN_FIRST =
            words(
                    "^(я |i(?: will|['’]ll) )?((?:завтра|сегодня|послезавтра|в"
                        + " (?:понедельник|вторник|среду|четверг|пятницу|субботу|воскресенье))(?:"
                        + " утром| вечером| дн[её]м)?(?: в "
                            + CLOCK
                            + ")?|(?:до|к) (?:"
                            + DAY_RU
                            + "|обеда|утра|вечера|"
                            + CLOCK
                            + ")|(?:by |on )?"
                            + DAY_EN
                            + "(?: at "
                            + TIME_EN
                            + ")?)"
                            + ",? +(.+)$");

    private static final Pattern DUE =
            words(
                    "(?:^| )((?:(?:до|к) (?:завтра|утра|вечера|полудня|конца (?:дня|недели|месяца)|"
                            + DAY_RU
                            + "|"
                            + CLOCK
                            + ")|(?:в"
                            + " (?:понедельник|вторник|среду|четверг|пятницу|субботу|воскресенье)|завтра|сегодня)(?:"
                            + " утром| вечером| дн[её]м)?)(?: (?:в |к |до )?"
                            + CLOCK
                            + ")?|(?:by (?:noon|midnight|tonight|(?:the )?end of (?:the"
                            + " )?(?:day|week|month)|"
                            + TIME_EN
                            + "|"
                            + DAY_EN
                            + "|(?:january|february|march|april|may|june|july|august|september|october|november|december)"
                            + " [0-9]{1,2})|(?:on )?"
                            + DAY_EN
                            + "|tonight)(?: (?:at |by )?"
                            + TIME_EN
                            + ")?|"
                            + CLOCK
                            + ")"
                            + "(?=\\s*[.!]?$|,? (?:и "
                            + RU_ACTION
                            + "|and "
                            + EN_ACTION
                            + ")"
                            + WORD_END
                            + ")");

    private static Pattern words(String expression) {
        return Pattern.compile(expression, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    static String prompt(String text) {
        return TIMECODE.matcher(text).replaceAll("$1 ");
    }

    static final class Excerpt {
        final int id;
        final String speaker, text, owner, due;
        final Section section;
        final boolean explicit;

        Excerpt(
                int id,
                String speaker,
                String text,
                Section section,
                boolean explicit,
                String owner,
                String due) {
            this.id = id;
            this.speaker = speaker;
            this.text = text;
            this.section = section;
            this.explicit = explicit;
            this.owner = owner;
            this.due = due;
        }

        String source() {
            return "- [#" + id + "] " + (speaker == null ? "" : speaker) + ": " + text;
        }
    }

    final List<Excerpt> excerpts = new ArrayList<>();

    /** Streaming readers supply one complete, already escaped row at a time. */
    static Matcher turn(String row) {
        return TURN.matcher(prompt(row).trim());
    }

    MeetingEvidence(Matcher turn, int limit) {
        add(turn, limit);
    }

    MeetingEvidence(String source, Set<Integer> known, int limit) {
        for (String line : prompt(source).split("\n")) {
            Matcher turn = TURN.matcher(line);
            if (turn.matches() && known.contains(Integer.parseInt(turn.group(1)))) add(turn, limit);
        }
    }

    private void add(Matcher turn, int limit) {
        int id = Integer.parseInt(turn.group(1));
        String text = SPACE.matcher(turn.group(3)).replaceAll(" ").trim();
        if (text.isEmpty() || MeetingNotes.REFERENCE.matcher(text).find()) return;
        String speaker = turn.group(2);
        if (speaker != null) {
            speaker = speaker.trim();
            if (speaker.isEmpty() || speaker.contains("[#") || UNKNOWN.matcher(speaker).matches())
                speaker = null;
        }
        parse(id, speaker, text, limit);
    }

    private void parse(int id, String speaker, String text, int limit) {
        String[] sentences = BOUNDARY.split(text);
        int start = excerpts.size();
        for (int i = 0; i < sentences.length; i++) {
            String line = FILLER.matcher(sentences[i]).replaceFirst("").trim();
            if (line.isEmpty()) continue;
            // Carry a following qualification along on every pass. Dropping a trailing
            // "unless..." must never promote a conditional to a firm promise.
            boolean qualified =
                    i + 1 < sentences.length && QUALIFIER.matcher(sentences[i + 1]).find();
            if (qualified) line += " " + sentences[++i];
            boolean truncated = line.codePointCount(0, line.length()) > limit;
            if (truncated) {
                int cut = line.offsetByCodePoints(0, limit - 1);
                int space = line.lastIndexOf(' ', cut);
                line = line.substring(0, space > cut / 2 ? space : cut) + "…";
            }
            boolean incomplete = line.endsWith("…") || line.endsWith("...");
            Section section = Section.BRIEF;
            boolean explicit = false;
            String owner = null, due = null;
            if (!qualified
                    && !incomplete
                    && !QUALIFIER.matcher(line).find()
                    && !UNCERTAIN.matcher(line).find()) {
                String content = LEAD.matcher(line).replaceFirst("");
                Matcher whenFirst = WHEN_FIRST.matcher(content);
                String planned = null;
                if (whenFirst.matches()) {
                    String cue =
                            (whenFirst.group(1) == null ? "" : whenFirst.group(1))
                                    + whenFirst.group(3);
                    if (COMMITMENT.matcher(cue).find()) {
                        content = cue;
                        planned = whenFirst.group(2);
                    }
                }
                Matcher named = NAMED.matcher(content);
                boolean namedTask = named.find();
                if (!namedTask) {
                    named = ASSIGNED_RU.matcher(content);
                    namedTask = named.find();
                }
                boolean task = COMMITMENT.matcher(content).find(),
                        request = REQUEST.matcher(content).find(),
                        decision = DECISION.matcher(content).find();
                if (UNRESOLVED.matcher(line).find()) {
                    if (!task && !decision) {
                        section = Section.QUESTIONS;
                        explicit = true;
                    }
                } else if (decision || DECISION_HINT.matcher(content).find()) {
                    section = Section.DECISIONS;
                    explicit = decision;
                } else if ((task || namedTask || request || TASK_HINT.matcher(content).find())
                        && !NEGATED_REQUEST.matcher(content).find()) {
                    section = Section.TASKS;
                    if (task) owner = speaker;
                    else if (namedTask) {
                        for (int g = 1; g <= named.groupCount(); g++)
                            if (named.group(g) != null) owner = named.group(g);
                    }
                    Matcher date = DUE.matcher(line);
                    due = planned;
                    if (date.find()) {
                        due = date.group(1);
                        if (planned != null || date.find()) due = null;
                    }
                    explicit =
                            task
                                    || namedTask
                                    || (request
                                            && (due != null
                                                    || !COLLECTIVE.matcher(content).find()));
                }
            }
            excerpts.add(new Excerpt(id, speaker, line, section, explicit, owner, due));
        }
        // A short paired statement often supplies a referent ("we need 25. I'll print them.")
        // or a qualification. Keep both in one quote if they agree on its role.
        if (excerpts.size() == start + 2) {
            Excerpt first = excerpts.get(start), last = excerpts.get(start + 1);
            String both = first.text + " " + last.text;
            if (text.contains(both)
                    && both.codePointCount(0, both.length()) <= limit
                    && !both.contains("?")
                    && (first.section == Section.BRIEF
                            || last.section == Section.BRIEF
                            || first.section == last.section && last.section != Section.TASKS)) {
                Excerpt core = first.section == Section.BRIEF ? last : first;
                if (core.section != Section.BRIEF
                        && (UNCERTAIN.matcher(both).find() || QUALIFIER.matcher(last.text).find()))
                    return;
                excerpts.remove(start + 1);
                excerpts.set(
                        start,
                        new Excerpt(
                                id,
                                speaker,
                                both,
                                core.section,
                                core.explicit,
                                core.owner,
                                core.due));
            }
        }
        if (start == excerpts.size() && text.codePointCount(0, text.length()) <= limit)
            excerpts.add(new Excerpt(id, speaker, text, Section.BRIEF, false, null, null));
    }
}
