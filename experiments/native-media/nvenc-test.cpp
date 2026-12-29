#include "encoder.hpp"
#include "pattern.hpp"
#include <iostream>

using namespace media;
int main() try {
    auto cards = adapters();
    if (cards.empty()) return 77;
    Device d(cards.front().Get());
    for (auto profile : {Profile::baseline, Profile::main, Profile::high}) {
        for (unsigned scenario = 0; scenario < 6; ++scenario) {
            const unsigned turn = scenario % 4;
            const bool scaled = scenario >= 4;
            bool hd720 = turn == 2;
            const UINT fps = hd720 ? 30 : scaled || turn == 3 ? 120 : 60;
            Converter c(d, hd720 ? 1280 : turn ? 1080 : 1920, hd720 ? 720 : turn ? 1920 : 1080, turn, scaled);
            if (scaled && (c.width != (turn ? 720u : 1280u) || c.height != (turn ? 1280u : 720u)))
                throw std::runtime_error("720p scale");
            Pattern pattern(d,c);
            Encoder encoder(d,c,profile,fps,hd720 ? 5000000 : 24000000);
            for (int i = 0; i < 10; ++i) {
                pattern.draw(i);
                c.convert();
                bool key = i == 0 || i == 7;
                encoder.encode(i * (90000 / fps), key, [&](std::span<const uint8_t> bytes, bool idr) {
                    bool sps = false, pps = false, slice = false;
                    for (size_t j = 3; j < bytes.size(); ++j) {
                        if (bytes[j-3] || bytes[j-2] || bytes[j-1] != 1) continue;
                        const int type = bytes[j] & 31;
                        if (type == 7 && j+3 < bytes.size()) {
                            sps = bytes[j+1] == (profile == Profile::baseline ? 66 : profile == Profile::main ? 77 : 100)
                                && bytes[j+3] <= (hd720 ? 31 : scaled ? 42 : fps == 120 ? 51 : 42);
                            if (!i) std::cout << c.width << " profile " << +bytes[j+1] << " flags "
                                              << +bytes[j+2] << " level " << +bytes[j+3] << '\n';
                        }
                        pps |= type == 8;
                        slice |= type == (idr ? 5 : 1);
                    }
                    if (!slice || (key && (!idr || !sps || !pps))) throw std::runtime_error("Annex B");
                });
            }
        }
    }
    return 0;
} catch (NvError e) {
    std::cerr << "NVENC error " << e.status << '\n'; return 1;
} catch (Lost e) {
    std::cerr << "D3D error " << std::hex << e.code << '\n'; return 1;
} catch (const std::exception& e) {
    std::cerr << e.what() << '\n'; return 1;
}
