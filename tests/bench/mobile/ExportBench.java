import dev.pocketllama.photo.*;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public final class ExportBench {
    static final class Stream extends OutputStream {
        CRC32 check = new CRC32();

        public void write(int one) {
            check.update(one);
        }

        public void write(byte[] b, int off, int n) {
            check.update(b, off, n);
        }
    }

    public static void main(String[] args) throws Exception {
        byte[] jpg = Files.readAllBytes(Path.of(args[0])),
                font = Files.readAllBytes(Path.of(args[1]));
        ScanPdf.Page page = new ScanPdf.Page();
        page.jpeg = jpg;
        page.width = 900;
        page.height = 1200;
        page.coordinateWidth = 900;
        page.coordinateHeight = 1200;
        page.lines = new JSONArray();
        for (int n = 0; n < 90; n++) {
            String line =
                    "Бюджет Счёт и номер № 2026. Проверить таблицу. Invoice / Test ".repeat(2) + n;
            page.lines.put(
                    new JSONObject()
                            .put("text", line)
                            .put(
                                    "box",
                                    new JSONArray(
                                            new int[] {
                                                30, 20 + n * 12, 800, 20 + n * 12, 800, 29 + n * 12,
                                                30, 29 + n * 12
                                            })));
        }
        ScanPdf.Source source =
                new ScanPdf.Source() {
                    public int count() {
                        return 4;
                    }

                    public ScanPdf.Page page(int i) {
                        return page;
                    }
                };
        Bench.measure(
                "pdf-4x90",
                6,
                13,
                1,
                () -> {
                    Stream out = new Stream();
                    new ScanPdf(out, font).write(source);
                    return out.check.getValue();
                });
        JSONArray cells = new JSONArray();
        for (int i = 0; i < 1000; i++)
            cells.put(
                    new JSONObject()
                            .put("row", i / 10)
                            .put("col", i % 10)
                            .put("text", "Известие & <Paper> 12.40: " + i));
        List<JSONObject> tables = Collections.nCopies(5, new JSONObject().put("cells", cells));
        Bench.measure(
                "xlsx-5000",
                12,
                25,
                1,
                () -> {
                    Stream out = new Stream();
                    ScanXlsx.write(out, tables);
                    return out.check.getValue() == 0 ? 0 : 1;
                });
        try (OutputStream file = Files.newOutputStream(Path.of(args[2]))) {
            ScanXlsx.write(file, tables);
        }
    }
}
