#include "speech.h"

#include <cstdio>
#include <fstream>

// speech-check MODEL AUDIO.f32 LANGUAGE — prints "start end text" per word.
int main(int argc, char **argv) {
    if (argc < 4) return 2;
    std::ifstream in(argv[2], std::ios::binary | std::ios::ate);
    std::vector<float> pcm(static_cast<size_t>(in.tellg()) / sizeof(float));
    in.seekg(0);
    in.read(reinterpret_cast<char *>(pcm.data()), static_cast<std::streamsize>(pcm.size() * sizeof(float)));
    speech::Callbacks callbacks{
        [](const speech::Word &w) {
            std::printf("%s%6lld %6lld %s\n", w.opens ? "# " : "  ", static_cast<long long>(w.start), static_cast<long long>(w.end), w.text.c_str());
        },
        [](int) {}, [] { return false; }};
    speech::transcribe(argv[1], pcm.data(), pcm.size(), argv[3], 4, callbacks);
}
