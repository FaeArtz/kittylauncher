#include "speech.h"
#include "whisper.h"
#include <algorithm>

Speech *Speech::load(const char *path) {
    whisper_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
    auto cp = whisper_context_default_params();
    cp.use_gpu = false;
    auto *ctx = whisper_init_from_file_with_params(path, cp);
    return ctx ? new Speech(ctx) : nullptr;
}

Speech::~Speech() { whisper_free(ctx); }

bool Speech::transcribe(const std::vector<float> &pcm, const std::string &lang, int threads, std::string &out) {
    stop = false;
    // whisper lehnt weniger als eine Sekunde ab: mit Stille auffüllen
    std::vector<float> audio = pcm;
    if (audio.size() < WHISPER_SAMPLE_RATE * 5 / 4) audio.resize(WHISPER_SAMPLE_RATE * 5 / 4, 0.f);

    auto p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.n_threads = threads;
    p.language = lang.c_str();
    p.translate = false;
    p.no_timestamps = true;
    p.no_context = true;
    p.suppress_nst = true;
    p.print_progress = p.print_realtime = p.print_timestamps = p.print_special = false;
    // Whisper rechnet sonst immer 30 Sekunden, auch für "öffne die Kamera". 50 Schritte sind eine Sekunde.
    const int needed = int(audio.size() / (WHISPER_SAMPLE_RATE / 50)) + 256;
    p.audio_ctx = std::min(std::max(needed, 512), whisper_n_audio_ctx(ctx));
    p.abort_callback = [](void *s) { return static_cast<Speech *>(s)->stop.load(); };
    p.abort_callback_user_data = this;

    if (whisper_full(ctx, p, audio.data(), int(audio.size())) != 0 || stop) return false;
    out.clear();
    for (int i = 0; i < whisper_full_n_segments(ctx); i++) out += whisper_full_get_segment_text(ctx, i);
    return true;
}
