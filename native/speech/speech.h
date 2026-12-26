#pragma once
#include <atomic>
#include <string>
#include <vector>

struct whisper_context;

/// Ein geladenes Modell. transcribe() läuft in einem Thread, cancel() darf aus jedem anderen kommen.
class Speech {
public:
    static Speech *load(const char *path);
    ~Speech();
    /// 16 kHz mono; lang "auto" erkennt die Sprache. false = abgebrochen oder Fehler.
    bool transcribe(const std::vector<float> &pcm, const std::string &lang, int threads, std::string &out);
    void cancel() { stop = true; }

private:
    explicit Speech(whisper_context *c) : ctx(c) {}
    whisper_context *ctx;
    std::atomic<bool> stop{false};
};
