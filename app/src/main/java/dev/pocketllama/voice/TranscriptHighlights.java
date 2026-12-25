package dev.pocketllama.voice;

import dev.pocketllama.voice.MeetingEvidence.Excerpt;
import dev.pocketllama.voice.MeetingEvidence.Section;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * An optional, model-free selection from a finished transcript. Two cursor passes: estimate word
 * frequencies, then retain shortlists spread over the timeline. Only the ranking uses lossy hashes.
 * Quotes, owners and citations come from whole escaped rows via the same evidence parser as the
 * model-backed summarizer.
 */
public final class TranscriptHighlights {
    static final String PREFIX = "highlights-1|";

    public static String signature(boolean video, boolean english) {
        return PREFIX + (video ? "video|" : "meeting|") + (english ? "en" : "ru");
    }

    public interface Guard {
        void check() throws Exception;
    }

    private static final int SLOTS = 1 << 14;
    private static final int SHORTLIST = 8;
    private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{Nd}]{3,}|\\p{Nd}+");
    private static final Pattern NUMBER = Pattern.compile("\\p{Nd}");
    private static final Pattern FILLER =
            Pattern.compile(
                    "(?iu)^(?:спасибо за просмотр|подписывайтесь|ставьте лайк|всем привет|thanks?"
                            + " for watching|please subscribe|welcome back)(?![\\p{L}\\p{M}\\p{N}_])");
    // Short replies may indicate a useful exchange. They cannot establish a decision.
    private static final Pattern RESPONSE =
            Pattern.compile(
                    "(?iu)(?:sure|fine|exactly|agreed|great|deal|absolutely"
                            + "|perfect|that works|definitely|i agree|sounds good|that makes sense"
                            + "|fair enough|makes sense|точно|верно|хорошо|давай(?:те)?|принято"
                            + "|договорились|соглас(?:ен|на|ны)|подходит|отлично|я согласен|я"
                            + " согласна)[.!]*");
    private static final Set<String> COMMON =
            new HashSet<>(
                    Arrays.asList(
                            ("это как или для что вот уже так про было тут там где все нас еще ещё"
                                 + " всё его мне когда если есть она они нам себя только очень"
                                 + " сейчас просто чтобы может вообще будем тоже который давайте"
                                 + " хорошо тогда спасибо действительно the and with from was were"
                                 + " will this there would could have our one not which you them"
                                 + " here their into for that what when just can how going should"
                                 + " very some think about also your all they yeah okay right"
                                 + " really well then like thanks thank know")
                                    .split(" ")));

    private TranscriptHighlights() {}

    private static final class Candidate {
        final Excerpt quote;
        final int[] words;
        final double weight;

        Candidate(Excerpt quote, int[] frequencies) {
            this.quote = quote;
            int[] terms = new int[48];
            int size = 0;
            double total = 0;
            Matcher token = TOKEN.matcher(quote.text);
            while (size < terms.length && token.find()) {
                int key = slot(token.group());
                if (key < 0 || has(terms, size, key)) continue;
                terms[size++] = key;
                total += 1 + Math.min(2.2, Math.log(Math.max(1, frequencies[key])));
            }
            words = Arrays.copyOf(terms, size);
            boolean weak = quote.text.endsWith("?") || FILLER.matcher(quote.text).find();
            double score = (total + 0.1) / (4 + size);
            if (quote.text.endsWith("…")) score *= 0.56;
            if (NUMBER.matcher(quote.text).find()) score *= 1.12;
            if (quote.explicit) score *= 1.2;
            if (quote.due != null) score *= 1.25;
            weight = weak ? score * 0.2 : score;
        }

        private static boolean has(int[] terms, int size, int key) {
            for (int i = 0; i < size; i++) if (terms[i] == key) return true;
            return false;
        }

        boolean duplicate(Candidate other) {
            return quote.text.equalsIgnoreCase(other.quote.text)
                    && Objects.equals(quote.owner, other.quote.owner);
        }

        double overlap(Candidate other) {
            if (duplicate(other)) return 1;
            if (quote.explicit || other.quote.explicit) return 0;
            if (words.length == 0 || other.words.length == 0) return 0;
            int same = 0;
            for (int key : words) if (has(other.words, other.words.length, key)) same++;
            return same / (double) (words.length + other.words.length - same);
        }
    }

    private static final class Pool {
        final List<Candidate> best = new ArrayList<>();

        void offer(Candidate candidate) {
            int ix = 0;
            for (Candidate c : best) {
                if (c.duplicate(candidate)) return;
                if (c.weight >= candidate.weight) ix++;
            }
            if (ix == SHORTLIST) return;
            best.add(ix, candidate);
            if (best.size() > SHORTLIST) best.remove(SHORTLIST);
        }

        Candidate pick(List<Candidate> covered) {
            Candidate winner = null;
            double max = 0;
            for (Candidate c : best) {
                double overlap = 0;
                for (Candidate earlier : covered) {
                    overlap = Math.max(overlap, c.overlap(earlier));
                }
                if (overlap >= 0.8) continue;
                double score = c.weight * (1 - overlap);
                if (score > max) {
                    winner = c;
                    max = score;
                }
            }
            if (winner != null) covered.add(winner);
            return winner;
        }
    }

    private static int slot(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        if (COMMON.contains(lower)) return -1;
        // Limit the effect of inflection on the frequency estimate.
        int hash = 0;
        for (int i = 0; i < Math.min(6, lower.length()); i++) hash = 31 * hash + lower.charAt(i);
        return (hash ^ (hash >>> 16)) & (SLOTS - 1);
    }

    private static void take(
            Pool pool, int limit, List<Candidate> covered, List<Excerpt> selected) {
        for (int i = 0; i < limit; i++) {
            Candidate next = pool.pick(covered);
            if (next == null) break;
            selected.add(next.quote);
        }
    }

    private static Matcher readTurn(SummarySource.Reader reader) throws Exception {
        String row = reader.next();
        if (row == null) return null;
        Matcher turn = MeetingEvidence.turn(row);
        if (!turn.matches()) throw new IOException("Неверная реплика в расшифровке");
        return turn;
    }

    /** A cue in the next turn may add context to the overview. Keep every role unchanged. */
    private static boolean acknowledged(Excerpt e, Matcher next) {
        if (next == null
                || e.speaker == null
                || next.end(3) - next.start(3) > 24
                || !RESPONSE.matcher(next.group(3)).matches()) return false;
        String other = next.group(2);
        return other != null
                && !other.trim().isEmpty()
                && !e.speaker.equalsIgnoreCase(other.trim())
                && e.text.length() >= 16
                && !e.text.endsWith("…")
                && !e.text.endsWith("...")
                && !e.text.contains("?")
                && !FILLER.matcher(e.text).find();
    }

    public static String select(SummarySource source, boolean video, boolean english, Guard guard)
            throws Exception {
        int[] frequencies = new int[SLOTS];
        int count = 0;
        guard.check();
        try (SummarySource.Reader reader = source.turns()) {
            for (Matcher turn; (turn = readTurn(reader)) != null; ) {
                if ((count & 31) == 0) guard.check();
                count++;
                Matcher token = TOKEN.matcher(turn.group(3));
                while (token.find()) {
                    int key = slot(token.group());
                    if (key >= 0) frequencies[key]++;
                }
            }
        }
        int bins = Math.min(video ? 6 : 3, Math.max(1, count));
        Pool[] timeline = new Pool[bins];
        for (int i = 0; i < bins; i++) timeline[i] = new Pool();
        EnumMap<Section, Pool> facts = new EnumMap<>(Section.class);
        Pool exchanges = new Pool();
        int index = 0;
        try (SummarySource.Reader reader = source.turns()) {
            Matcher turn = readTurn(reader);
            while (turn != null) {
                if ((index & 31) == 0) guard.check();
                if (index >= count) throw new IOException("Расшифровка изменилась");
                Matcher next = readTurn(reader);
                Pool topic = timeline[(int) ((long) index++ * bins / count)];
                List<Excerpt> parts = new MeetingEvidence(turn, video ? 320 : 220).excerpts;
                for (Excerpt e : parts) {
                    Candidate candidate = new Candidate(e, frequencies);
                    if (!video && e.explicit) {
                        facts.computeIfAbsent(e.section, k -> new Pool()).offer(candidate);
                    } else {
                        topic.offer(candidate);
                        if (!video && e == parts.get(parts.size() - 1) && acknowledged(e, next))
                            exchanges.offer(candidate);
                    }
                }
                turn = next;
            }
        }
        if (index != count) throw new IOException("Расшифровка изменилась");
        guard.check();
        EnumMap<Section, List<Excerpt>> notes = new EnumMap<>(Section.class);
        List<Candidate> covered = new ArrayList<>();
        for (Section role : facts.keySet()) {
            List<Excerpt> selected = new ArrayList<>();
            take(facts.get(role), role == Section.TASKS ? 5 : 3, covered, selected);
            if (!selected.isEmpty()) notes.put(role, selected);
        }
        List<Excerpt> overview = new ArrayList<>();
        for (Pool pool : timeline) take(pool, 1, covered, overview);
        // Keep the usual timeline intact and add at most one new source from an exchange.
        if (!exchanges.best.isEmpty()) {
            for (Candidate seen : covered)
                exchanges.best.removeIf(c -> c.quote.id == seen.quote.id);
            take(exchanges, 1, covered, overview);
        }
        if (!overview.isEmpty()) notes.put(Section.BRIEF, overview);
        for (List<Excerpt> list : notes.values()) list.sort(Comparator.comparingInt(e -> e.id));
        if (notes.isEmpty()) throw new IOException("Речь не найдена.");
        return MeetingNotes.renderSections(notes, english);
    }
}
