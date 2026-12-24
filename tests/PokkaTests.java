package dev.pocketllama.tts;

import java.io.*;
import java.util.*;

/** Protocol limits, malformed streams and Markdown to speech. No Android classes needed. */
public final class PokkaTests {
    private static int count;
    private static void check(boolean ok) {
        if(!ok) throw new AssertionError("check " + (count + 1));
        count++;
    }
    private static void invalidText(String value, boolean summary) {
        try { SpeechText.prepare(value,summary); throw new AssertionError(); }
        catch(IllegalArgumentException ok) { count++; }
    }
    private static byte[] packet(int... words) throws Exception {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(raw);
        for (int n : words) out.writeInt(n);
        return raw.toByteArray();
    }
    private static void invalidPacket(int... words) throws Exception {
        try {
            SpeechFrames.read(new ByteArrayInputStream(packet(words)),2,(index,pcm,n)->{});
            throw new AssertionError("accepted invalid stream");
        } catch(IOException ok) { count++; }
    }
    public static void main(String[] args) throws Exception {
        String summary = "## Главное\r\n- **Бюджет** утвердили. [#18] [#19]\n1. Read [the notes](https://example.org).";
        check(SpeechText.prepare(summary,true).equals(Arrays.asList("Главное.","Бюджет утвердили.","Read the notes.")));
        check(SpeechText.prepare("Привет!\nHello world.",false).equals(Arrays.asList("Привет!","Hello world.")));
        check(SpeechText.prepare("Сумма 12.50 [#11]",false).get(0).equals("Сумма 12.50 [#11]"));
        String placeholders = "Встреча в пять.\n## Решения\nНе зафиксировано.\n\n## Tasks\nNot recorded.\n";
        check(SpeechText.prepare(placeholders,true).equals(Arrays.asList("Встреча в пять.")));
        check(SpeechText.prepare(placeholders,false).size()==5);
        char[] letters = new char[SpeechText.TEXT_LIMIT];
        Arrays.fill(letters, 'я');
        String large = new String(letters);
        check(String.join("",SpeechText.prepare(large,false)).equals(large));
        invalidText(large+"x",false);
        invalidText(null,true);
        invalidText("## [#12]\n***",true);
        invalidText("     ",false);
        check(SpeechText.prepare(large+"x",true).size()>1);
        String unicode = large.substring(0,249)+"🌍x";
        check(SpeechText.prepare(unicode,false).get(0).length()==249);
        List<Integer> parts = new ArrayList<>();
        SpeechFrames.read(new ByteArrayInputStream(packet(0,4,0x01020304,0,4,0x01020304,1,4,0x01020304,-1,0)),2,
                (index,pcm,size)->{check(size==4 && pcm[0]==1 && pcm[3]==4);parts.add(index);});
        check(parts.equals(Arrays.asList(0,0,1)));
        invalidPacket(-1,0);
        invalidPacket(0,4,1);
        invalidPacket(0,4,1,1,4);
        invalidPacket(1,4,1,0,4,1,-1,0);
        invalidPacket(0,0);
        invalidPacket(0,-1);
        invalidPacket(0,16386);
        invalidPacket(0,3);
        invalidPacket(2,4,1,-1,0);
        invalidPacket(-1,4,1);
        System.out.println("PASS: "+count+" Pokka text and PCM checks");
    }
}
