package dev.pocketllama;

import dev.pocketllama.voice.TranscriptHighlights;

import java.nio.file.Path;

/** Keep this dependency out of the baseline benchmark, which also builds older versions. */
public final class HighlightsBench {
    public static void main(String[] args) throws Exception {
        MeetingBench.run(
                Path.of(args[0]),
                (source, english) -> TranscriptHighlights.select(source, false, english, () -> {}));
    }
}
