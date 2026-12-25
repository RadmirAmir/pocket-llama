package dev.pocketllama.core;

import java.util.Locale;
import java.util.regex.Pattern;

/** Shared, DNS-free validation for hosts parsed by java.net.URI. */
public final class PublicHost {
    private PublicHost() {}

    private static final Pattern LABEL = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?");
    private static final Pattern NUMBER = Pattern.compile("(?:[0-9]+|0x[0-9a-f]*)");

    public static boolean isDomain(String host) {
        return accepts(host, false);
    }

    public static boolean isDomainOrPublicIpv4(String host) {
        return accepts(host, true);
    }

    private static boolean accepts(String host, boolean allowIpv4) {
        if (host == null || host.length() > 254) return false;
        host = host.toLowerCase(Locale.ROOT);
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        if (host.length() > 253
                || host.endsWith(".localhost")
                || host.endsWith(".local")
                || host.endsWith(".internal")
                || host.equals("home.arpa")
                || host.endsWith(".home.arpa")) return false;
        String[] labels = host.split("\\.", -1);
        if (labels.length < 2) return false;
        for (String label : labels) if (!LABEL.matcher(label).matches()) return false;
        // Numeric last labels can be interpreted as non-standard IP literals.
        return !NUMBER.matcher(labels[labels.length - 1]).matches()
                || allowIpv4 && publicIpv4(labels);
    }

    private static boolean publicIpv4(String[] labels) {
        if (labels.length != 4) return false;
        int[] bytes = new int[4];
        for (int i = 0; i < 4; i++) {
            if (labels[i].length() > 3 || (labels[i].length() > 1 && labels[i].charAt(0) == '0'))
                return false;
            bytes[i] = Integer.parseInt(labels[i]);
            if (bytes[i] > 255) return false;
        }
        int a = bytes[0], b = bytes[1], c = bytes[2];
        if (a == 0 || a == 10 || a == 127 || a >= 224) return false;
        if (a == 100 && b >= 64 && b <= 127) return false;
        if (a == 169 && b == 254 || a == 172 && b >= 16 && b <= 31) return false;
        if (a == 192 && (b == 168 || b == 0 && (c == 0 || c == 2) || b == 88 && c == 99))
            return false;
        if (a == 198 && (b == 18 || b == 19 || b == 51 && c == 100)) return false;
        return !(a == 203 && b == 0 && c == 113);
    }
}
