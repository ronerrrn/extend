#pragma once
#include "contracts.hpp"
#include <cmath>
#include <sstream>

namespace media {
// Frames in a reporting interval, in capture order. No image, RTP identifier or SDP is stored.
struct Stats {
    Time start = Clock::now();
    std::optional<Time> previous;
    unsigned captured{}, encoded{}, skipped{}, keyframes{}, retries{}, repeats{};
    unsigned resumes{};
    double resumeMax{};
    uint64_t bytes{};
    double acquire{}, submit{}, encode{}, send{};
    std::vector<double> intervals;
    void image(Time acquired, double wait, double blit, unsigned coalesced) {
        ++captured;
        acquire += wait;
        submit += blit;
        skipped += coalesced;
        if (previous) intervals.push_back(ms(*previous,acquired));
        previous = acquired;
    }
    // First new image after a quiet period. This measures the sender only.
    void resume(double elapsed) {
        ++resumes;
        resumeMax = std::max(resumeMax,elapsed);
    }
    void packet(size_t size, bool key, double encoding, double sending) {
        ++encoded;
        keyframes += key;
        bytes += size;
        encode += encoding;
        send += sending;
    }
    std::string report(Time now, unsigned width, unsigned height, unsigned limit, bool synthetic, unsigned target = 12) {
        const double seconds = ms(start,now)/1000;
        if (seconds < 1) return {};
        std::ostringstream s;
        s << "{\"width\":" << width << ",\"height\":" << height << ",\"fpsLimit\":" << limit
          << ",\"target\":" << target << ",\"synthetic\":" << synthetic << ",\"capture\":" << captured/seconds
          << ",\"fps\":" << encoded/seconds << ",\"sent\":" << encoded/seconds
          << ",\"mbps\":" << bytes*8e-6/seconds << ",\"keyframes\":" << keyframes
          << ",\"coalesced\":" << skipped << ",\"repeats\":" << repeats << ",\"retries\":" << retries;
        s << ",\"resumes\":" << resumes;
        if (resumes) s << ",\"resumeMaxMs\":" << resumeMax;
        if (captured) {
            if (!synthetic) s << ",\"acquireMs\":" << acquire/captured;
            s << ",\"submitMs\":" << submit/captured;
        }
        if (encoded) s << ",\"encodeMs\":" << encode/encoded << ",\"sendMs\":" << send/encoded;
        if (!intervals.empty()) {
            std::sort(intervals.begin(),intervals.end());
            auto percentile = [&](double q) {
                return intervals[static_cast<size_t>(std::ceil(q*intervals.size()))-1];
            };
            s << ",\"gapP50\":" << percentile(.5) << ",\"gapP95\":" << percentile(.95)
              << ",\"gapP99\":" << percentile(.99) << ",\"gapMax\":" << intervals.back()
              << ",\"over50\":" << std::count_if(intervals.begin(),intervals.end(),[](double x){return x>50;});
        }
        s << '}';
        auto last = previous;
        auto idrs = keyframes;
        auto restarts = retries;
        *this = Stats{};
        start = now; previous = last; keyframes = idrs; retries = restarts;
        return s.str();
    }
};
}
