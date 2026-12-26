// Zum Prüfen ohne App: speech-cli <modell> <sprache|auto> <threads> < 16-kHz-mono-s16le
#include "speech.h"
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>

int main(int argc, char **argv) {
    if (argc < 4) return 2;
    std::vector<float> pcm;
    int16_t s;
    while (fread(&s, 2, 1, stdin) == 1) pcm.push_back(s / 32768.f);
    Speech *sp = Speech::load(argv[1]);
    if (!sp) return fprintf(stderr, "model does not load\n"), 1;
    auto t = std::chrono::steady_clock::now();
    std::string out;
    bool ok = sp->transcribe(pcm, argv[2], atoi(argv[3]), out);
    double sec = std::chrono::duration<double>(std::chrono::steady_clock::now() - t).count();
    printf("%s\n", out.c_str());
    fprintf(stderr, "%.1f s audio in %.2f s\n", pcm.size() / 16000.0, sec);
    delete sp;
    return ok ? 0 : 1;
}
