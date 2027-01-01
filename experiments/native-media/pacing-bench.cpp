#include "desktop.hpp"
#include "encoder.hpp"
#include "pattern.hpp"
#include "timing.hpp"
#include <iostream>
#include <cmath>
#include <string_view>

using namespace media;
using namespace std::chrono_literals;

namespace {
double quantile(std::vector<double> data, double p) {
    std::sort(data.begin(), data.end());
    return data.at(static_cast<size_t>(std::ceil(data.size()*p))-1);
}

// Read the display configuration only. No desktop duplication, networking or physical output.
template<class Work>
void run(unsigned fps, bool ahead, Work work) {
    const auto expected = enumerateScreens(!ahead);
    Cadence schedule(fps);
    FrameTimer oldTimer;
    DesktopTimer timer;
    std::vector<double> gaps, checks, late, processing;
    for (auto v : {&gaps,&checks,&late,&processing}) v->reserve(fps*6+1);
    Time inspected{}, previous{}, first{};
    double blocking = 0;
    const auto verify = [&] {
        auto begin = Clock::now();
        if (enumerateScreens(!ahead) != expected) throw Lost{};
        const auto end = Clock::now();
        checks.push_back(ms(begin,end));
        // Only the part of the probe that actually extends the frame wait.
        if (previous != Time{} && end > schedule.due)
            blocking += ms(std::max(begin,schedule.due),end);
    };
    for (unsigned i=0; i<=fps*6; ++i) {
        if (ahead) {
            timer.waitUntil(schedule.due,verify);
        } else {
            // Control: the order in 0206a76. Validate only after waiting for the frame.
            oldTimer.waitUntil(schedule.due);
            auto now=Clock::now();
            if (i==0 || now-inspected>250ms) {
                verify();
                inspected=now;
            }
        }
        auto now = Clock::now();
        if (!i) first = now;
        else {
            gaps.push_back(ms(previous,now));
            late.push_back(ms(schedule.due,now));
        }
        work(i);
        processing.push_back(ms(now,Clock::now()));
        previous=now;
        schedule.consumed(now);
    }
    std::cout << (ahead ? "ahead" : "control") << " target=" << fps << " fps=" << 1000*gaps.size()/ms(first,previous)
              << " frames=" << gaps.size() << " checks=" << checks.size()
              << " checkP50=" << quantile(checks,.5)
              << " checkOverrunPerFrame=" << blocking / gaps.size()
              << " workP95=" << quantile(processing,.95)
              << " gapP50=" << quantile(gaps,.5)
              << " gapP95=" << quantile(gaps,.95)
              << " gapP99=" << quantile(gaps,.99)
              << " gapMax=" << quantile(gaps,1)
              << " lateP95=" << quantile(late,.95) << std::endl;
}
}

int main(int argc, char** argv) try {
    SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
    const auto screens = enumerateScreens();
    constexpr unsigned fps=60;
    constexpr bool order[]{false,true,true,false,false,true};
    if (argc==2 && std::string_view(argv[1])=="--timer-only") {
        std::cout << "timer only, no GPU work, activeVdd=" << bool(select(screens)) << std::endl;
        for (bool ahead : order) run(fps,ahead,[](unsigned){});
        return 0;
    }
    if (argc!=1) return 2;
    auto cards = adapters();
    if (cards.empty()) return 77;
    Device d(cards.front().Get());
    Converter c(d,1920,1080,0);
    Pattern pattern(d,c);
    Encoder encoder(d,c,Profile::main,fps,12000000);
    std::cout << "synthetic " << c.width << "x" << c.height << " NVENC activeVdd=" << bool(select(screens)) << std::endl;
    uint64_t index{};
    const auto draw = [&](unsigned i) {
        pattern.draw(i);
        c.convert();
        encoder.encode(index++ * (90000/fps),i==0,[](auto,bool){});
    };
    for (unsigned i=0; i<fps; ++i) draw(i);
    for (bool ahead : order) run(fps,ahead,draw);
    return 0;
} catch (Lost) {
    std::cerr << "Display topology changed or graphics resources unavailable.\n";
    return 1;
} catch (...) {
    std::cerr << "Benchmark unavailable.\n";
    return 1;
}
