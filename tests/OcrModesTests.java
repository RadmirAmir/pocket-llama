package dev.pocketllama.photo;

import android.content.Context;

import org.json.*;

import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class OcrModesTests {
    private static int checks;

    private static void require(boolean valid) {
        if (!valid) throw new AssertionError("OCR mode check " + checks);
        checks++;
    }

    private static void reject(String raw) throws Exception {
        try {
            OvisPage.parse(raw, 1200, 800);
            throw new AssertionError("Accepted malformed JSON");
        } catch (IOException expected) {
            checks++;
        }
    }

    private static void pack(Path folder, String engine, String[] paths, Path input)
            throws Exception {
        OcrModelPack pack = new OcrModelPack(folder.toFile(), engine);
        require(!pack.ready());
        try {
            pack.prepare(false, () -> {}, (n, total, stage) -> {});
            throw new AssertionError("Missing model accepted");
        } catch (IOException expected) {
            checks++;
        }
        if (input == null) return;
        // Real weights are optional. No downloads in this test, even for missing files.
        Path target = folder.resolve(engine);
        for (String path : paths) {
            Path source =
                    input.resolve(
                            engine.equals(PhotoStore.OVIS)
                                    ? Path.of(path).getFileName().toString()
                                    : path);
            Files.createDirectories(target.resolve(path).getParent());
            Files.copy(source, target.resolve(path));
        }
        long[] last = {0};
        pack.prepare(
                true,
                () -> {},
                (n, total, stage) -> {
                    require(n >= last[0] && n <= total);
                    last[0] = n;
                });
        require(last[0] == pack.total && pack.ready());
        pack.prepare(
                false,
                () -> {},
                (n, total, stage) -> {
                    throw new AssertionError("Offline transfer");
                });
        // Corrupt only a private fixture copy, with size and timestamp kept unchanged.
        Path small = target.resolve(paths[paths.length - 1]);
        long bytes = Files.size(small);
        java.nio.file.attribute.FileTime modified = Files.getLastModifiedTime(small);
        Files.write(small, new byte[(int) bytes]);
        Files.setLastModifiedTime(small, modified);
        try {
            pack.prepare(false, () -> {}, (n, total, stage) -> {});
            throw new AssertionError("Accepted wrong SHA-256");
        } catch (IOException expected) {
            require(!pack.ready());
        }
        for (String path : paths) Files.delete(target.resolve(path));
    }

    public static void main(String[] args) throws Exception {
        Path input = args.length == 0 ? null : Path.of(args[0]);
        Path root =
                input == null
                        ? Files.createTempDirectory("ocr-test")
                        : Files.createTempDirectory(input, "ocr-test");
        pack(
                root,
                PhotoStore.OPEN,
                new String[] {
                    "detector/int8.onnx",
                    "ctc/int8/recognizer.onnx",
                    "ctc/preprocess.json",
                    "ctc/aux.safetensors"
                },
                input);
        pack(
                root,
                PhotoStore.OVIS,
                new String[] {
                    "models/" + OcrModelPack.MODEL,
                    "projectors/" + OcrModelPack.PROJECTOR,
                    OcrModelPack.PROMPT
                },
                input);
        if (input != null)
            require(
                    OvisPage.parse(Files.readString(input.resolve("ovis-output.json")), 1400, 920)
                                    .length()
                            == 4);
        Context context = new Context(root.toFile());
        DocumentStore docs = new DocumentStore(context);
        PhotoStore photos = new PhotoStore(context);
        String id = docs.create();
        String page = photos.create(new byte[] {5}, new byte[] {4}, 1200, 800);
        docs.add(id, page);
        docs.engine(id, PhotoStore.OPEN);
        require(new DocumentStore(context).get(id).getString("engine").equals(PhotoStore.OPEN));
        photos.progress(
                page,
                "done",
                "",
                1,
                Collections.singletonList(
                        new OcrEngine.Line(
                                "Проверка", .9f, new double[] {0, 0, 100, 0, 100, 30, 0, 30})),
                true,
                PhotoStore.OPEN);
        require(photos.get(page).getString("engine").equals(PhotoStore.OPEN));
        photos.edit(page, "Ручная правка");
        docs.engine(id, PhotoStore.OVIS);
        require(new DocumentStore(context).get(id).getString("engine").equals(PhotoStore.OVIS));
        photos.beginInService(page, false);
        photos.progress(page, "interrupted", "", 0, Collections.emptyList(), false);
        require(photos.get(page).getString("text").equals("Ручная правка"));
        String row = "{\"bbox\":[100,100,900,300],\"category\":\"text\",\"content\":\"Счёт 7\"}";
        String table =
                "{\"bbox\":[100,300,900,800],\"category\":\"table\",\"content\":\""
                    + "<table><tr><td>Товар</td><td>50</td></tr></table><script>alert(1)</script>\"}";
        JSONArray blocks = OvisPage.parse("[" + row + "," + table + "]", 1200, 800);
        require(blocks.getJSONObject(0).getJSONArray("box").getInt(0) == 120);
        require(blocks.getJSONObject(0).getJSONArray("box").getInt(1) == 80);
        require(blocks.getJSONObject(1).getJSONArray("tables").length() == 1);
        require(!blocks.toString().contains("alert"));
        photos.analysis(
                page, "done", "", 1, new JSONObject().put("blocks", blocks), PhotoStore.OVIS);
        JSONObject saved = new PhotoStore(context).get(page);
        require(saved.getString("engine").equals(PhotoStore.OVIS));
        require(saved.getString("text").contains("Счёт 7"));
        require(saved.getString("text").contains("Товар"));
        reject("[" + row);
        reject("[" + row + "] extra");
        reject("[" + row + "," + row + "]");
        reject("[" + row.replace("900", "1001") + "]");
        reject("[" + row.replace("900", "1") + "]");
        reject("[" + row.replace("text", "unexpected") + "]");
        reject("[[[[[[[[]]]]]]]]");
        System.out.println(
                "OCR modes, model consent, document persistence and layout checks passed: "
                        + checks);
    }
}
