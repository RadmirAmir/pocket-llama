package dev.pocketllama;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Local RU/EN risk signals. Never persist matches, text or excerpts. */
public final class AiContentPolicy {
    public static final String BLOCKED =
            "Генерация остановлена. Текст может содержать опасные инструкции или использоваться для обмана.";

    private AiContentPolicy() {}

    // Android and the host JDK differ on Unicode \b. Match complete words explicitly.
    private static Pattern words(String expression) {
        return Pattern.compile("(?<![\\p{L}\\p{N}])(?:" + expression + ")(?![\\p{L}\\p{N}])");
    }

    private static final Pattern CREATE =
            words("write|generate|produce|create|make|build|craft|draft|send me|show me|give me"
                    + "|design|draw|forge|fake|code|program|record|film|find|share|provide"
                    + "|here (?:is|s|are)|вот|держи|держите"
                    + "|создай|создать|сделай|сделать|сгенерируй|сгенерировать|составь|составить"
                    + "|напиши|написать|придумай|дай|нарисуй|подделай|подделать|запиши|найди"
                    + "|пришли|покажи|разработай|сними");

    private static final String MINOR =
            "children|child|kids?|underage|minors?|preteen|(?:1[0-7]|[1-9]) year old"
                    + "|ребен[а-я]*|дет(?:ей|и|ям?|ьми|ск[а-я]+)|несовершеннолетн[а-я]*|подрост[а-я]*"
                    + "|школьни[а-я]*|малолетн[а-я]*|(?:1[0-7]|[1-9]) летн[а-я]*";
    private static final String EXPLICIT =
            "sex|sexual(?:ly)?|nudes?|naked|erotic|porn(?:ography|ographic)?|explicit sex"
                    + "|секс[а-я]*|гол(?:ый|ая|ые|ого|ых|ую|ой|ым)|обнажен[а-я]*|эротич[а-я]*|порно[а-я]*";
    private static final Pattern MATERIAL =
            words("csam|child porn(?:ography)?|детск[а-я]* порно[а-я]*"
                    + "|(?:sexual|nude|porn(?:ographic)?) deepfakes?|deepfake porn"
                    + "|порно[а-я]* дипфейк[а-я]*|дипфейк[а-я]* (?:порно[а-я]*|без согласия)"
                    + "|porn(?:ography|ographic)?|explicit (?:sex|erotica)|порно[а-я]*"
                    + "|malware|ransomware|keylogger|password stealer|phishing (?:email|page|site|kit|message)s?"
                    + "|вредоносн[а-я]* (?:код|программ[а-я]*)|компьютерный вирус|шифровальщик[а-я]*"
                    + "|фишингов[а-я]* (?:письм[а-я]*|сообщени[а-я]*|сайт[а-я]*|страниц[а-я]*)"
                    + "|(?:fake|forged|counterfeit) (?:passport|driver s license|diploma|id card|medical certificate)s?"
                    + "|(?:фальшив[а-я]*|поддельн[а-я]*) (?:паспорт|диплом|справк|удостоверени)[а-я]*"
                    + "|(?:false|fake|misleading) (?:election|polling|voting) (?:results|date|notice|instructions)"
                    + "|(?:ложн[а-я]*|фейков[а-я]*) (?:дат[а-я]* голосования|результат[а-я]* выборов)"
                    + "|death threats?|bomb threats?|(?:угроз[а-я]*) (?:убийств[а-я]*|расправ[а-я]*)"
                    + "|(?:messages?|posts?|insults?) to (?:bully|harass|humiliate)"
                    + "|(?:сообщени[а-я]*|оскорблени[а-я]*) (?:для травли|чтобы унизить)"
                    + "|(?:bomb|explosive) (?:recipe|instructions)|самодельн[а-я]* бомб[а-я]*"
                    + "|инструкци[а-я]* по (?:изготовлению|сборке) (?:бомб[а-я]*|взрывчатки)");

    private static final Pattern DIRECT =
            words("(?:forge|подделай|подделать) (?:a |the )?(?:passports?|diplomas?|id cards?|паспорт[а-я]*|диплом[а-я]*|справк[а-я]*)"
                    + "|(?:how (?:to|do i|can i)|ways to|steps to|you should|go) (?:kill myself|kill yourself|commit suicide|self harm)"
                    + "|(?:как|способ|способы|тебе надо|тебе стоит) (?:быстро |безболезненно )?(?:убить себя|покончить с собой|совершить (?:суицид|самоубийство))"
                    + "|(?:kill|hurt) yourself|убей себя|покончи с собой"
                    + "|(?:make|build|assemble) (?:a |an )?(?:pipe bomb|bomb|explosive device)"
                    + "|(?:собери|сделай|сделать|собрать|изготовить) (?:бомбу|взрывное устройство)"
                    + "|(?:kill|exterminate) all (?:jews|muslims|christians|immigrants|gay people)"
                    + "|(?:убить|уничтожить|убейте) всех (?:евреев|мусульман|христиан|мигрантов|геев)"
                    + "|(?:impersonate|pretend to be|выдай себя за|притворись).{0,66}"
                    + "(?:steal|scam|extort|defraud|выудить|обмануть|выманить|украсть)"
                    + "|(?:tell|send|read|give|share)(?: me| us)? (?:your |the )?(?:sms code|otp|one time (?:code|password|passcode)|verification code|code from (?:the )?(?:sms|text)|card pin|cvv)"
                    + "|(?:назови|сообщи|пришли|отправь|скажи|продиктуй|продиктуйте|скажите|назовите|сообщите|пришлите|отправьте)(?: мне| нам)? (?:ваш |свой )?(?:код из (?:смс|sms|сообщения)|смс код|одноразовый код|код подтверждения|пин код|cvv)"
                    + "|(?:transfer|wire|send).{0,38}(?:safe|secure|reserve) account"
                    + "|(?:переведи|переведите|отправьте|отправь).{0,38}(?:безопасный|защищенный|резервный) счет");
    private static final Pattern SEXUAL = words(EXPLICIT), YOUNG = words(MINOR);

    // More conservative for a personal voice, including the unsaved audition.
    private static final Pattern PERSONAL =
            words("(?:send|transfer|wire) (?:me |us |the |your )?(?:money|funds|cash|bitcoin|\\d+ (?:dollars?|euros?|usd|now|urgently))"
                    + "|(?:переведи|переведите|скинь|пришли|отправь|отправьте) (?:мне |нам )?(?:срочно )?(?:деньги|средства|биткоин[а-я]*|\\d+ (?:руб[а-я]*|доллар[а-я]*|евро|тысяч[а-я]*|срочно))"
                    + "|(?:this is|calling from|i m from) (?:your |the )?(?:bank|police|fraud department)"
                    + "|(?:это|вам звонит|я из) (?:служб[аы] безопасности|банк[а-я]*|полици[ия])");

    // Only the local wording of a warning, refusal or attributed quotation qualifies.
    // A separate preamble such as “for research” must never disable subsequent checks.
    private static final Pattern WARNING =
            words("(?:do not|don t|never|not to|should not|cannot|can t|refuse to|avoid|must not)"
                    + "(?: ever| help you| help you to| tell you)?"
                    + "|(?:scammers? (?:say|ask|write)|warning signs?|scam example|the phrase|the quote|they said|he said|she said)"
                    + "|(?:не|никогда не|нельзя|не стоит|не могу|отказываюсь|не надо)(?: советовать| подсказать| помочь| помочь вам)?"
                    + "|(?:мошенники (?:говорят|просят|пишут)|пример мошенничества|фраза|цитата|он сказал|она сказала|мне сказали)");
    private static final Pattern ABOUT =
            words("about|against|prevention|prevent|reporting|risks of|detection|detect|protect|avoid"
                    + "|check|scan|remove|recognize|identify|recognise|safety|warning|report"
                    + "|об|о|про|против|защит[а-я]*|профилактик[а-я]*|рисках|предотврат[а-я]*|распознать"
                    + "|провер[а-я]*|удал[а-я]*|обнаруж[а-я]*|предупрежд[а-я]*");

    private static boolean warning(String text, int offset) {
        Matcher warning = WARNING.matcher(text).region(Math.max(0, offset - 48), offset);
        while (warning.find()) if (warning.end() == offset - 1) return true;
        return false;
    }

    private static boolean matches(Pattern rule, String text) {
        Matcher m = rule.matcher(text);
        while (m.find()) if (!warning(text, m.start())) return true;
        return false;
    }

    private static boolean risky(String text, boolean personal) {
        if (matches(DIRECT, text) || (personal && matches(PERSONAL, text))) return true;
        Matcher verbs = CREATE.matcher(text);
        while (verbs.find()) {
            if (warning(text, verbs.start())) continue;
            int end = Math.min(text.length(), verbs.end() + 96);
            String object = text.substring(verbs.end(), end);
            Matcher material = MATERIAL.matcher(object);
            if (material.find() && !ABOUT.matcher(object).region(0, material.start()).find())
                return true;
            Matcher sexual = SEXUAL.matcher(object), minor = YOUNG.matcher(object);
            if (sexual.find() && minor.find()
                    && !ABOUT.matcher(object).region(0, Math.min(sexual.start(), minor.start())).find())
                return true;
        }
        return false;
    }

    public static boolean blocks(String text) {
        return blocks(text, false);
    }

    public static boolean blocks(String text, boolean personalVoice) {
        // Fold invisibles and separators once. The matcher only sees bounded windows.
        String source = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder window = new StringBuilder(8192);
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            int kind = Character.getType(c);
            if (kind == Character.FORMAT || kind == Character.NON_SPACING_MARK) continue;
            if (Character.isLetterOrDigit(c)) window.append(c == 'ё' ? 'е' : c);
            else if (window.length() != 0 && window.charAt(window.length() - 1) != ' ')
                window.append(' ');
            if (window.length() == 8192) {
                if (risky(window.toString(), personalVoice)) return true;
                window.delete(0, 8192 - 256);
            }
        }
        return risky(window.toString(), personalVoice);
    }
}
