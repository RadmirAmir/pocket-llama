package dev.pocketllama.models;

import dev.pocketllama.core.Digests;
import org.json.JSONObject;

import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** A separate, immutable speech inventory. An LLM catalogue can never supply a pack or command. */
final class TinyAsrPack {
    static final String ORIGIN = "https://huggingface.co/TelegramMessenger/TinyASR";
    static final String REVISION = "7a22af6ecb5b28aab96afb92be6b528b079a4d7d";
    static final List<TinyAsrPack> ALL = Collections.unmodifiableList(Arrays.asList(
        new TinyAsrPack("en-ru-uk", "en,ru,uk", 33400935L, 38257705L,
                "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53",
                "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69"),
        new TinyAsrPack("tr-az", "tr,az", 31313496L, 37020527L,
                "8c24de3262e4615cb0734a32be7ebf9e48eaddf60d9a9bfd4f95d16bb0691a78",
                "7026d94521e77c9a85daa14a24a5b255cb27fce9455de2bb4d1c92a3ff2cd3e6"),
        new TinyAsrPack("zh", "zh,zh-Hant", 37248428L, 49852403L,
                "533cd1ccf30fc6f4e0308dfa81f80f0323bacc51a927c1850a24e7a8e176bb59",
                "77e634e6b16298862169df056b9f279dc9d4fd13f982eccc4f690c86a35e1bdd"),
        new TinyAsrPack("hi-mr-ur", "hi,mr,ur", 31845582L, 42916681L,
                "e3e961db0dfb0fc7508b70015280a1e7aae97d5a458840ca08b7d475e59a94ed",
                "8b936c34c4aa1857425c016e5e304db87419129d3509835fd539ade5ddd4a133"),
        new TinyAsrPack("en-es-it-pt", "es,it,pt", 32201841L, 36923569L,
                "7f2dcfcf16abd076769291aff538afa48ae08697c1ec69b90c7b9896f28b2e20",
                "93d31b5893148bc52012611ad0075fd84d1b51eee5b32bac8fca39fa1c8afdf3"),
        new TinyAsrPack("ar", "ar", 31288180L, 47732701L,
                "ab77dcb6a17fd2b4b0d0ecf1534f6b1147ab28dbabcd6e5a4c4340bdd5eeb4e3",
                "9d7104277ee5cb5e6e2b66ad135ea1eea841ea43b1eb4108227e1ad47bcfaf41"),
        new TinyAsrPack("fr-de", "fr,de", 32274593L, 37013290L,
                "bad824503ae2250abab9004e36e863746e540209e01200a2294314e185a6b226",
                "18d414e8063fc51930fde88790432d1072043f8a23962c494371471d3cdbb4dc"),
        new TinyAsrPack("bn", "bn", 35834382L, 40115488L,
                "acf676cdf33b97072f83224a5af7af105f1a4d86d7e448b6a4afc5d387cba791",
                "4ffebaba81f6b29ea4a17e36c7027469b582ef53bd813c640176db3418bb8d04"),
        new TinyAsrPack("id-ms", "id,ms", 31307736L, 37020915L,
                "5f4dc3a9a59b4ffbac3dfcef3cbd487c1859cb3967f38c1400e7a85230ae7eac",
                "6cf71c6dff66da4e56b82cba4aa1b2042674cd3da3ba599e84e9fdf9b3533b3b"),
        new TinyAsrPack("ja", "ja", 38764152L, 43302166L,
                "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7",
                "a26b9d0a81371d26fd8bb53feff6488051496d9843da86a74f5838dc560b6da8"),
        new TinyAsrPack("ko", "ko", 37771646L, 42241406L,
                "90628502ceb88b0d06f7d47a0d01f2a2c5be7ff5df940050c8a58837396a24f0",
                "e35c44fd5da9f41daed7a7a2f18ef5cf3c00946a828de698258a28dce367dc4b"),
        new TinyAsrPack("gu-bn-pa-si-or-as", "gu,pa,si,or,as", 38290793L, 42788832L,
                "5199fb8981ed019731d7baa1b078043607814b9c10ee76f0ef741a4583d9c83d",
                "51e11a0bd0b8f4d5ca1f5fd30211fb9f5f06e9de6a19a7a14af079e7c96bbab1"),
        new TinyAsrPack("ta-te-kn-ml", "ta,te,kn,ml", 38749394L, 43324246L,
                "650a602c38c3472f0edc7aed79419fa059dc1b8887dc2e49e2333503add04853",
                "f00f25e36f8c93b2fa5dc013551082da6084efc23154eab9f60aaf35500659e4"),
        new TinyAsrPack("vi", "vi", 36794068L, 41179177L,
                "57435cb0ccc03aabd571b15fe550dcb5474f7abc75d4e7f541aaa7d5cf6d25fe",
                "6c4f2ad58ad6444bae8c636c98d0ed6ef8305f266bac5769d948dcb366ade31f"),
        new TinyAsrPack("fa", "fa", 35815690L, 40114515L,
                "88dce8f9af55e337f325834222808017fe5764a35e5a8ac52375b4779808e71f",
                "a80a02ad9ebf8d07b44ab748f7117a76406dab060b4db24d919095e4aab18d8e"),
        new TinyAsrPack("yue", "yue", 39728127L, 44359429L,
                "8e7cce5aed5c546930259bb7f0eb5073b72194c2a403775b5b30e00c32fec29e",
                "a1976fee77ded43003a17bfd6c77645b264c79b3d09543e2bb07d26fa648132c"),
        new TinyAsrPack("th-lo", "th,lo", 36804870L, 41183271L,
                "0293cfe94a3a344c308365e348570427d6436f7bcc737da961d69eedc4c2b7d8",
                "2d80ed75a6ac3e7e7bf7a584f8ec3c879e82f100e5d0a5559147623e1764a42e"),
        new TinyAsrPack("pl-cs-sk", "pl,cs,sk", 31813763L, 39697123L,
                "66ecf9a7b787e9dc77e8b1eb56357e38f309101ea8c531825b34961f8da891fd",
                "85fe86f3c4dd21c290d8e564def1b3c0b45c92590a39f17baf3205d16189ca84")));

    final String id, filename, sha256, digest, url, source;
    final long bytes, plainBytes;
    final List<String> languages;

    private TinyAsrPack(String name, String codes, long bytes, long plainBytes, String sha, String digest) {
        id = "tinyasr-" + name;
        filename = name + ".tzf";
        languages = Collections.unmodifiableList(Arrays.asList(codes.split(",")));
        this.bytes = bytes;
        this.plainBytes = plainBytes;
        this.sha256 = sha;
        this.digest = digest;
        String path = REVISION + "/models/" + filename + ".gz";
        url = ORIGIN + "/resolve/" + path;
        source = ORIGIN + "/blob/" + path;
    }

    static TinyAsrPack byId(String id) {
        for (TinyAsrPack p : ALL) if (p.id.equals(id)) return p;
        return null;
    }

    static TinyAsrPack forLanguage(String code) {
        for (TinyAsrPack p : ALL) if (p.languages.contains(code)) return p;
        return null;
    }

    File target(File root) { return new File(root, digest + ".tzf"); }
    File partial(File root) { return new File(root, sha256 + ".part"); }
    File archive(File root) { return new File(root, sha256 + ".gz"); }

    boolean installed(File root) {
        File file = target(root);
        return file.isFile() && file.length() == plainBytes;
    }

    long offset(File root) {
        if (archive(root).length() == bytes) return bytes;
        long count = partial(root).length();
        return count <= bytes ? count : 0;
    }

    void remove(File root) throws IOException {
        Files.deleteIfExists(target(root).toPath());
        Files.deleteIfExists(archive(root).toPath());
        Files.deleteIfExists(partial(root).toPath());
    }

    File checked(File root, BundledAssets.Check check) throws Exception {
        check.run();
        File file = target(root);
        if (!installed(root) || !digest.equals(Digests.file(file, check::run))) {
            Files.deleteIfExists(file.toPath());
            throw new IOException("Не удалось проверить модель TinyASR. Загрузите пакет заново");
        }
        return file;
    }

    // The downloader authenticates the compressed bytes. BundledAssets additionally checks
    // decompressed length and SHA-256 before atomic publication. A cancelled install keeps
    // the complete archive so resuming need not make a second network request.
    void install(File root, VerifiedDownload download, VerifiedDownload.Progress progress,
            BundledAssets.Check check) throws Exception {
        File cached = archive(root);
        download.transfer(url, bytes, sha256, partial(root), cached,
                (n, t, stage) -> progress.update(n, t, n == t ? "Проверяем файл" : stage),
                check::run);
        check.run();
        BundledAssets assets = new BundledAssets(root, ignored -> gzip(cached), check,
                VerifiedDownload.RESERVE, "Недостаточно места для установки TinyASR");
        assets.install(new JSONObject().put("name", target(root).getName())
                .put("sha256", digest).put("bytes", plainBytes), BundledAssets.Validation.DIGEST);
        cached.delete();
    }

    private static InputStream gzip(File file) throws IOException {
        InputStream stream = new BufferedInputStream(new FileInputStream(file), 65536);
        try {
            return new GZIPInputStream(stream, 65536);
        } catch (IOException e) {
            stream.close();
            throw e;
        }
    }
}
