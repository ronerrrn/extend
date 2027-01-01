#pragma once
#include <algorithm>
#include <chrono>
#include <cstdint>
#include <optional>
#include <string>
#include <vector>

namespace media {
using Clock = std::chrono::steady_clock;
using Time = Clock::time_point;
inline double ms(Time a, Time b) {
    return std::chrono::duration<double, std::milli>(b - a).count();
}
inline uint32_t ticks(Time start, Time frame) {
    return static_cast<uint32_t>(std::chrono::duration_cast<
        std::chrono::duration<int64_t, std::ratio<1, 90000>>>(frame - start).count());
}

struct Screen {
    std::wstring name, monitor;
    bool vdd, primary, active;
    int x, y, width, height, orientation, hz;
    bool operator==(const Screen&) const = default;
};
inline std::optional<Screen> select(const std::vector<Screen>& screens) {
    const Screen* target = nullptr;
    bool primary = false;
    for (const auto& s : screens) {
        if (s.vdd) {
            if (target || s.primary || !s.active || s.monitor.find(L"#MTT1337#") == s.monitor.npos)
                return {};
            target = &s;
        } else if (s.active && s.primary) primary = true;
    }
    if (!target || !primary) return {};
    auto& t = *target;
    const auto w = std::max(t.width, t.height), h = std::min(t.width, t.height);
    if (!((w == 1920 && h == 1080) || (w == 1600 && h == 900) || (w == 1280 && h == 720))
        || t.hz < 1 || t.hz > 60 || t.orientation < 0 || t.orientation > 3) return {};
    for (const auto& s : screens) {
        if (!s.vdd && s.active && (s.name == t.name ||
            (s.x < t.x + t.width && t.x < s.x + s.width &&
             s.y < t.y + t.height && t.y < s.y + s.height))) return {};
    }
    return t;
}

// Keep the monitor identity across mode changes. Never follow a recycled DISPLAY number.
struct Identity {
    std::wstring monitor;
    bool accept(const Screen& screen) {
        if (monitor.empty()) monitor = screen.monitor;
        return monitor == screen.monitor;
    }
};
struct VideoLimits {
    unsigned fps;
    bool limit720;
    bool operator==(const VideoLimits&) const = default;
};
inline VideoLimits limits(unsigned level, unsigned requested) {
    if (requested == 30) return {30,level < 40};
    // H.264 Annex A: 120 fps requires 432000 MB/s at 720p or 979200 at 1080p.
    if (requested == 120 && level >= 42) return {120, level < 51};
    return {level >= 42 || level == 32 ? 60u : 30u, level < 40};
}

// Baseline/Main limits also work for High. A larger VBV must not raise the
// output SPS above the receiver's negotiated level.
inline unsigned bitrateMbps(unsigned level, unsigned requested) {
    return std::min(requested, level == 31 ? 14u : level <= 40 ? 20u : 24u);
}

// Set the next acquisition deadline. Wake-up jitter can cost part of a slot, never a burst.
struct Cadence {
    Clock::duration period;
    Time due{};
    explicit Cadence(unsigned fps) : period(std::chrono::nanoseconds(1000000000LL/fps)) {}
    void consumed(Time now) {
        if (now >= due + period) due = now;
        due = std::max(due + period, now + period * 9 / 10);
    }
};
struct DisplayChecks {
    static constexpr auto interval = std::chrono::milliseconds(250);
    std::optional<Time> expires;
    template<class Verify>
    void beforeCapture(Time now, Verify verify) {
        if (expires && now < *expires) return;
        verify();
        expires = now + interval;
    }
    template<class Verify>
    void beforeWait(Time now, Time due, Verify verify) {
        if (due <= now) return;
        // Allow a little wake-up jitter. Never postpone a check past its original expiry.
        if (expires && due + std::chrono::milliseconds(2) < *expires) return;
        verify();
        expires = now + interval;
    }
};

// One schedule per successfully opened desktop. No repeated frame until that
// exact desktop has delivered an image. Refresh after motion, then back off.
struct Refresh {
    std::optional<Time> image;
    Time due{};
    bool settling = false;
    bool received(Time now) {
        using namespace std::chrono_literals;
        const bool resumed = image && now - *image >= 250ms;
        settling = !image || resumed || now - *image <= 50ms;
        image = now;
        due = now + (settling ? 100ms : 1s);
        return resumed;
    }
    bool ready(Time now, bool pli) const { return image && (pli || now >= due); }
    unsigned waitMs(Time now, bool pli) const {
        using namespace std::chrono_literals;
        if (!image) return 40;
        if (ready(now,pli)) return 0;
        // AcquireNextFrame wakes on input. Avoid extra polling on a quiet desktop.
        const auto cap = now - *image < 300ms ? 20ms : 40ms;
        return static_cast<unsigned>(std::min(cap, std::chrono::ceil<std::chrono::milliseconds>(due-now)).count());
    }
    void repeated(Time now, bool key) {
        using namespace std::chrono_literals;
        due = now + (settling && !key ? 200ms : 1s);
        settling = false;
    }
};
struct Recovery {
    std::optional<Time> since;
    bool retry(Time now) {
        if (!since) since = now;
        return now - *since < std::chrono::seconds(8);
    }
    void frame() { since.reset(); }
};
}
