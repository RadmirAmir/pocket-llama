// One process per foreground operation. Private input and output stay on inherited
// pipes. The process exits with the parent and has no network or file-output API.
#include "zonos3.h"
#include "ggml-cpu.h"
#include "model-paths.h"
#include "spk-encoder.h"
#include "zac.h"
#include "json.hpp"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <memory>
#include <thread>
#ifdef __ANDROID__
#include <signal.h>
#include <sys/prctl.h>
#include <unistd.h>
#elif defined(_WIN32)
#include <fcntl.h>
#include <io.h>
#endif

namespace {
constexpr size_t DIM = 192;
constexpr int RATE = 16000;
constexpr int MAX_ROWS = 720; // 48s safety cap per bounded phrase, including delayed codebooks.
constexpr unsigned char HEADER[] = {'Z','3','V','1', 0,0,0,DIM};

template<class T> void wipe(T &buffer) {
    auto p = reinterpret_cast<volatile unsigned char *>(buffer.data());
    for (size_t n = buffer.size() * sizeof(*buffer.data()); n; --n) *p++ = 0;
}

bool send(const void *data, size_t bytes) {
    return std::fwrite(data, 1, bytes, stdout) == bytes;
}

bool word(uint32_t value) {
    const unsigned char bytes[] = {static_cast<unsigned char>(value >> 24),
        static_cast<unsigned char>(value >> 16), static_cast<unsigned char>(value >> 8),
        static_cast<unsigned char>(value)};
    return send(bytes, sizeof(bytes));
}

struct Voice {
    std::vector<float> values;
    ~Voice() { wipe(values); }

    bool valid() const {
        if (values.size() != DIM) return false;
        bool nonzero = false;
        for (float x : values) {
            if (!std::isfinite(x)) return false;
            nonzero |= x != 0;
        }
        return nonzero;
    }

    bool read() {
        unsigned char header[sizeof(HEADER)];
        values.resize(DIM);
        return std::fread(header, 1, sizeof(header), stdin) == sizeof(header) &&
               !std::memcmp(header, HEADER, sizeof(header)) &&
               std::fread(values.data(), sizeof(float), DIM, stdin) == DIM && valid();
    }
};

int encode(const std::string &dir, int threads) {
    // Encrypted note windows and microphone input share mono PCM16 at 16 kHz.
    std::vector<int16_t> pcm(5 * RATE + 1);
    const size_t bytes = std::fread(pcm.data(), 1, pcm.size() * 2, stdin);
    if (std::ferror(stdin) || bytes % 2 || bytes < RATE * 6 || bytes > RATE * 10) {
        wipe(pcm);
        return 1;
    }
    std::vector<float> samples(bytes / 2);
    double mean = 0;
    size_t clipped = 0;
    for (size_t i = 0; i < samples.size(); ++i) {
        samples[i] = pcm[i] / 32768.f;
        mean += samples[i];
        if (std::abs(samples[i]) >= .995f) ++clipped;
    }
    wipe(pcm);
    mean /= samples.size();
    int audible = 0;
    float power = 0;
    constexpr int window = RATE / 50;
    for (size_t i = 0; i < samples.size(); ++i) {
        samples[i] -= static_cast<float>(mean);
        power += samples[i] * samples[i];
        if ((i + 1) % window == 0) {
            if (power > window * .004f * .004f) ++audible;
            power = 0;
        }
    }
    if (audible < 60 || clipped * 33 > samples.size()) {
        wipe(samples);
        return audible < 60 ? 2 : 3;
    }
    Voice speaker;
    spk_model encoder;
    if (!spk_load(encoder, (dir + "spk-encoder.gguf").c_str(), false)) {
        wipe(samples);
        return 1;
    }
    ggml_backend_cpu_set_n_threads(encoder.backend_cpu, threads);
    const bool ok = spk_embed(encoder, samples.data(), samples.size(), RATE, speaker.values);
    wipe(samples);
    spk_free(encoder);
    return ok && speaker.valid() && send(HEADER, sizeof(HEADER)) &&
           send(speaker.values.data(), DIM * sizeof(float)) && !std::fflush(stdout) ? 0 : 1;
}

// The existing SpeechFrames reader applies AudioTrack backpressure to this pipe.
// 10 delayed codebooks, row t+c supplies codebook c of audio frame t.
class Decoder {
    const zac_model &model;
    int part;
    zac_stream stream;
    size_t skip;
    float gain;
    std::vector<float> audio;
    std::array<int16_t, 8192> pcm{};

public:
    Decoder(const zac_model &codec, int index, int prefill)
        : model(codec), part(index), skip(prefill * zac_samples_per_frame(codec)),
          gain(zac_output_gain(codec, -1)) {}
    ~Decoder() { wipe(audio); wipe(pcm); }

    bool decode(const std::vector<int32_t> &codes, int eos, bool final) {
        const int rows = static_cast<int>(codes.size()) / model.n_codebooks;
        const int complete = rows - (model.n_codebooks - 1);
        const int end = eos < 0 ? complete : std::min(complete, eos);
        // First packet as soon as voiced samples exist. Thereafter amortize
        // the CPU graph over four frames. Never emit the silence prompt or EOS.
        const int batch = stream.n_done ? 4 : static_cast<int>(skip / zac_samples_per_frame(model)) + 1;
        if (!final && end - stream.n_done < batch) return true;
        if (end < stream.n_done || end <= 0) return false;
        if (!zac_stream_decode(model, stream, codes.data(), rows, end, audio)) return false;
        if (final && !zac_stream_flush(model, stream, audio)) return false;
        size_t offset = std::min(skip, audio.size());
        skip -= offset;
        for (float &value : audio) {
            value *= gain;
            if (!std::isfinite(value)) return false;
        }
        if (!audio.empty()) zonos3_soft_limit(audio.data(), audio.size());
        while (offset < audio.size()) {
            const size_t n = std::min(pcm.size(), audio.size() - offset);
            for (size_t i = 0; i < n; ++i)
                pcm[i] = static_cast<int16_t>(std::lround(std::clamp(audio[offset+i], -1.f, 1.f) * 32767.f));
            if (!word(part) || !word(static_cast<uint32_t>(n * 2)) || !send(pcm.data(), n * 2)) return false;
            offset += n;
        }
        wipe(audio);
        audio.clear();
        return !std::fflush(stdout);
    }
};

bool speak(const zonos3_model &model, const zac_model &codec,
           const Voice &voice, int index, const std::string &text) {
    zonos3_prompt_options options;
    options.speaker_embedding = voice.values.data();
    zonos3_prompt prompt;
    if (!zonos3_build_prompt(model, text, options, prompt)) return false;
    auto codes = zonos3_prefill_codes(model, prompt);
    codes.reserve((MAX_ROWS + prompt.prefill_frames) * codec.n_codebooks);
    Decoder decoder(codec, index, prompt.prefill_frames);
    zonos3_sampling sampling;
    sampling.seed = 470 + index;
    int eos = -1;
    bool connected = true, draining = false;
    // zonos3_generate appends to the same vector before invoking the callback.
    // Hold the final delayed rows until it reports the exact EOS index.
    const auto on_row = [&](int, const int32_t *row, int n) {
        if (std::find(row, row + n, static_cast<int32_t>(model.hp.eoa_id)) != row + n) draining = true;
        if (!draining) connected = decoder.decode(codes, -1, false);
        return connected;
    };
    const int count = zonos3_generate(model, prompt, MAX_ROWS, sampling, 1.f,
                                      codes, eos, true, nullptr, on_row);
    const bool ok = connected && count > 0 && eos > prompt.prefill_frames &&
                    decoder.decode(codes, eos, true);
    wipe(codes);
    wipe(prompt.cond.speaker);
    wipe(prompt.ids);
    return ok;
}

int run(const std::string &dir, const std::string &operation) {
    const int threads = std::thread::hardware_concurrency() >= 6 ? 4 : 2;
    if (operation == "encode16") return encode(dir, threads);
    Voice voice;
    const bool personal = operation == "personal";
    if (personal ? !voice.read() : !operation.empty()) return 1;
    std::vector<char> request(512 * 1024 + 1);
    const size_t size = std::fread(request.data(), 1, request.size(), stdin);
    if (std::ferror(stdin) || size == request.size()) return 1;
    auto body = nlohmann::json::parse(request.begin(), request.begin() + size);
    wipe(request);
    const auto &name = body.at("voice");
    auto &chunks = body.at("chunks");
    if (!chunks.is_array() || chunks.empty() || chunks.size() > 4096 ||
        (personal ? name != "mine" : name != "m" && name != "f")) return 1;
    for (const auto &chunk : chunks) {
        if (!chunk.is_string() || chunk.get_ref<const std::string &>().empty() ||
            chunk.get_ref<const std::string &>().size() > 1024) return 1;
    }
    if (!personal) {
        const char *file = name == "m" ? "Wyatt_en-American_M_1.embedding.npy"
                                        : "Savannah_en-American_F_1.embedding.npy";
        std::string error;
        if (!mp_load_speaker_embedding(dir + file, voice.values, error) || !voice.valid()) return 1;
    }
    zonos3_model model;
    zac_model codec;
    if (!zonos3_model_load(model, (dir + "backbone-ptq.gguf").c_str(), false) ||
        !zac_load(codec, (dir + "zac-keep2.gguf").c_str(), false) ||
        model.hp.speaker_dim != DIM || model.hp.n_codebooks != 10 ||
        codec.n_codebooks != 10 || codec.sample_rate != 44100) return 1;
    // The callback runs synchronously between backbone steps. Reuse the
    // same bounded pool for both graphs and sleep during AudioTrack stalls.
    auto params = ggml_threadpool_params_default(threads);
    params.poll = 1;
    std::unique_ptr<ggml_threadpool, decltype(&ggml_threadpool_free)> pool(
        ggml_threadpool_new(&params), ggml_threadpool_free);
    if (!pool) return 1;
    for (auto backend : {model.backend, codec.backend}) {
        ggml_backend_cpu_set_n_threads(backend, threads);
        ggml_backend_cpu_set_threadpool(backend, pool.get());
    }
    int part = 0;
    for (auto &chunk : chunks) {
        auto &text = chunk.get_ref<std::string &>();
        const bool ok = speak(model, codec, voice, part++, text);
        wipe(text);
        if (!ok) return 1;
    }
    zac_free(codec);
    zonos3_model_free(model);
    return word(UINT32_MAX) && word(0) && !std::fflush(stdout) ? 0 : 1;
}
} // namespace

int main(int argc, char **argv) {
#ifdef __ANDROID__
    const pid_t parent = getppid();
    if (parent <= 1 || prctl(PR_SET_PDEATHSIG, SIGKILL, 0, 0, 0) || getppid() != parent) return 70;
    if (prctl(PR_SET_DUMPABLE, 0, 0, 0, 0)) return 70;
#elif defined(_WIN32)
    _setmode(_fileno(stdin), _O_BINARY);
    _setmode(_fileno(stdout), _O_BINARY);
#endif
    if (argc < 2 || argc > 3) return 1;
    try {
        return run(std::string(argv[1]) + "/", argc == 3 ? argv[2] : "");
    } catch (...) {
        return 1; // do not print private text from parser diagnostics
    }
}
