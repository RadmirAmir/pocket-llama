package dev.pocketllama;

import java.io.IOException;
import java.net.URL;

/** Runs the actual in-app wire client against a local, temporary TLS server. */
public final class PlayReportClient {
    public static void main(String[] args) throws Exception {
        URL endpoint = ReportContent.endpoint(args[0] + "/v1/flags");
        for (ReportContent surface : ReportContent.values()) {
            PlayFlag flag = new PlayFlag();
            byte[] data = flag.encode(surface, 0, "4.1.1");
            flag.send(endpoint, data);
            flag.send(endpoint, data);
            try {
                flag.send(endpoint, flag.encode(surface, 1, "4.1.1"));
                throw new AssertionError("conflicting retry accepted");
            } catch (IOException correct) { }
            for (String route : new String[] {"/redirect", "/fake", "/noservice", "/disconnect"}) {
                try {
                    flag.send(ReportContent.endpoint(args[0] + route), data);
                    throw new AssertionError("false receipt at " + route);
                } catch (IOException correct) { }
            }
        }
    }
}
