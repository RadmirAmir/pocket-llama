import dev.pocketllama.models.BundledAssets;
import dev.pocketllama.models.BundledAssets.Validation;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;

public final class BundledAssetsTests {
    private static int passed;

    private static JSONObject entry(String name, byte[] bytes) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder hex = new StringBuilder();
        for (byte b : hash) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return new JSONObject()
                .put("name", name)
                .put("bytes", bytes.length)
                .put("sha256", hex.toString());
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError("Bundle test " + passed);
        passed++;
    }

    private static void rejects(BundledAssets b, JSONObject record) throws Exception {
        try {
            b.install(record, Validation.DIGEST);
            throw new AssertionError("Bad asset accepted");
        } catch (IOException expected) {
            passed++;
        }
    }

    public static void main(String[] args) throws Exception {
        Path folder = Files.createTempDirectory("bundle-test-");
        File root = folder.resolve("private").toFile();
        byte[] a = new byte[310003], b = a.clone();
        Arrays.fill(b, (byte) 8);
        byte[][] contents = {a};
        int[] opens = {0};
        BundledAssets.Source input =
                name -> {
                    opens[0]++;
                    return new ByteArrayInputStream(contents[0]);
                };
        BundledAssets assets = new BundledAssets(root, input, () -> {}, 0, "storage");
        JSONObject old = entry("model.gguf", a), next = entry("model.gguf", b);
        File file = assets.install(old, Validation.INSTALL_RECEIPT);
        Path stamp = file.toPath().resolveSibling("model.gguf.ok"),
                temp = file.toPath().resolveSibling("model.gguf.part");
        check(
                Arrays.equals(a, Files.readAllBytes(file.toPath()))
                        && Files.readString(stamp).equals(old.getString("sha256")));
        check(assets.install(old, Validation.INSTALL_RECEIPT).equals(file) && opens[0] == 1);
        contents[0] = b;
        check(assets.install(next, Validation.INSTALL_RECEIPT).equals(file) && opens[0] == 2);
        check(
                Arrays.equals(b, Files.readAllBytes(file.toPath()))
                        && Files.readString(stamp).equals(next.getString("sha256")));
        Files.writeString(stamp, old.getString("sha256"));
        assets.install(next, Validation.INSTALL_RECEIPT);
        check(opens[0] == 2 && Files.readString(stamp).equals(next.getString("sha256")));
        Files.write(file.toPath(), a);
        Files.setLastModifiedTime(stamp, java.nio.file.attribute.FileTime.fromMillis(100000));
        assets.install(next, Validation.INSTALL_RECEIPT);
        check(opens[0] == 3 && Arrays.equals(b, Files.readAllBytes(file.toPath())));
        Files.write(file.toPath(), a);
        assets.install(next, Validation.DIGEST);
        check(opens[0] == 4 && Arrays.equals(b, Files.readAllBytes(file.toPath())));
        // Oversized, truncated, incorrect and interrupted updates leave the old file untouched.
        for (byte[] bad : new byte[][] {new byte[a.length + 1], new byte[a.length - 1], b}) {
            contents[0] = bad;
            rejects(assets, old);
            check(!Files.exists(temp) && Arrays.equals(b, Files.readAllBytes(file.toPath())));
        }
        contents[0] = a;
        int[] checks = {0};
        BundledAssets cancelled =
                new BundledAssets(
                        root,
                        input,
                        () -> {
                            if (++checks[0] == 6) throw new InterruptedException();
                        },
                        0,
                        "storage");
        try {
            cancelled.install(old, Validation.DIGEST);
            throw new AssertionError("Cancel ignored");
        } catch (InterruptedException expected) {
            passed++;
        }
        check(!Files.exists(temp) && Arrays.equals(b, Files.readAllBytes(file.toPath())));
        rejects(new BundledAssets(root, input, () -> {}, Long.MAX_VALUE, "full"), old);
        for (String invalid :
                new String[] {"../unsafe", "..", ".", "/root", "a//b", "a/../b", "a\\b", ""})
            rejects(assets, entry(invalid, a));
        check(!Files.exists(folder.resolve("unsafe")));
        File nested = assets.install(entry("assets/nested/model.gz", a), Validation.DIGEST);
        check(Arrays.equals(a, Files.readAllBytes(nested.toPath())));
        Files.write(temp, b);
        assets.install(old, Validation.INSTALL_RECEIPT);
        check(!Files.exists(temp) && Arrays.equals(a, Files.readAllBytes(file.toPath())));
        Files.delete(nested.toPath());
        Files.delete(nested.getParentFile().toPath());
        Files.delete(nested.getParentFile().getParentFile().toPath());
        Files.delete(stamp);
        Files.delete(file.toPath());
        Files.delete(root.toPath());
        Files.delete(folder);
        System.out.println(
                "PASS "
                        + passed
                        + " bundled model checks, same-size update, receipts, cancellation and"
                        + " atomic installation");
    }
}
