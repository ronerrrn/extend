#include "network.hpp"
#include "desktop.hpp"
#include "pattern.hpp"
#include "peer.hpp"
#include "pipe.hpp"
#include "stats.hpp"
#include <iostream>

namespace media {
using namespace std::chrono_literals;
struct Mode {
    Profile profile;
    UINT fps;
    bool limit720;
};
Mode negotiate(Peer& peer, const Pipe& pipe) {
    // Validated by the trusted signaling parent. No command-line SDP or pairing material.
    auto answer = pipe.read();
    if (answer.size() < 5) throw std::runtime_error("answer");
    auto pt = static_cast<uint8_t>(answer[0]);
    auto level = static_cast<uint8_t>(answer[1]);
    if (level < 31) throw std::runtime_error("level");
    auto profile = peer.answer(pt, answer[2] == 1, answer.substr(3));
    auto deadline = Clock::now() + 12s;
    while (!peer.connected()) {
        if (peer.failed() || !pipe.alive() || Clock::now() > deadline) throw std::runtime_error("connect");
        Sleep(10);
    }
    return {profile, level >= 42 || level == 32 ? 60u : 30u, level < 40};
}

struct Stream {
    const Pipe& pipe;
    Peer& peer;
    Mode mode;
    Time origin = Clock::now();
    Time last{};
    Stats stats{};
    void report(const Converter& c, bool synthetic) {
        auto json = stats.report(Clock::now(), c.width, c.height, mode.fps, synthetic);
        if (!json.empty()) pipe.send("T" + json);
    }
    void submit(Encoder& encoder, Time frame) {
        const auto start = Clock::now();
        const auto timestamp = ticks(origin, frame);
        encoder.encode(timestamp, peer.takeKey(), [&](std::span<const uint8_t> bytes, bool idr) {
            const auto encoded = Clock::now();
            if (pipe.alive()) {
                peer.send(timestamp,bytes);
                stats.packet(bytes.size(),idr,ms(start,encoded),ms(encoded,Clock::now()));
            }
        });
        last = frame;
    }
    void pattern() {
        auto cards = adapters();
        if (cards.empty()) throw std::runtime_error("gpu");
        Device d(cards.front().Get());
        Converter c(d,1920,1080,0,mode.limit720);
        Pattern test(d,c);
        Encoder encoder(d,c,mode.profile,mode.fps,12000000);
        for (unsigned i = 0; pipe.alive() && peer.connected(); ++i) {
            auto now = Clock::now();
            test.draw(i);
            c.convert();
            stats.image(now,0,ms(now,Clock::now()),0);
            submit(encoder,now);
            report(c,true);
            std::this_thread::sleep_until(now + std::chrono::microseconds(1000000 / mode.fps));
        }
    }
    void desktop() {
        Recovery budget;
        Identity identity;
        while (pipe.alive() && peer.connected()) {
            try {
                Desktop src(findSource(identity),mode.limit720);
                Encoder encoder(src.device,src.converter,mode.profile,mode.fps,12000000);
                bool fresh = false;
                const auto opened = Clock::now();
                while (pipe.alive() && peer.connected()) {
                    if (mode.fps == 30 && fresh) std::this_thread::sleep_until(last + 32ms);
                    auto frame = src.next();
                    if (frame) {
                        stats.image(frame->acquired,frame->acquireMs,frame->submitMs,frame->skipped);
                        submit(encoder,frame->acquired);
                        fresh = true;
                        budget.frame();
                    } else if (fresh && (peer.wantsKey() || Clock::now() - last >= 1s)) {
                        // Repeat only this epoch's last NV12 surface for PLI or a static desktop.
                        ++stats.repeats;
                        submit(encoder,Clock::now());
                    } else if (!fresh && Clock::now() - opened > 2s) throw Lost{};
                    report(src.converter,false);
                }
                return;
            } catch (Lost e) {
                if (!budget.retry(Clock::now())) throw;
                pipe.send("R" + std::to_string(static_cast<uint32_t>(e.code)));
            } catch (NvError e) {
                if ((e.status != NV_ENC_ERR_DEVICE_NOT_EXIST && e.status != NV_ENC_ERR_INVALID_DEVICE)
                    || !budget.retry(Clock::now())) throw;
                pipe.send("R" + std::to_string(e.status));
            }
            ++stats.retries;
            Sleep(250);
        }
    }
};

int serve(bool synthetic) {
    Pipe pipe;
    auto ip = pipe.read();
    auto ips = hardwareIps();
    if (std::find(ips.begin(),ips.end(),ip) == ips.end()) return 3;
    struct Cleanup {
        Pipe& channel;
        ~Cleanup() {
            try { channel.send("D"); } catch (...) {}
            rtcCleanup();
        }
    } cleanup{pipe};
    Peer peer;
    pipe.send("O" + peer.offer(ip));
    auto mode = negotiate(peer,pipe);
    pipe.send("C");
    Stream stream{pipe,peer,mode};
    if (synthetic) stream.pattern();
    else stream.desktop();
    return 0;
}
}

int main(int argc, char** argv) try {
    if (argc != 2) return 2;
    SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
    std::string_view command(argv[1]);
    if (command == "--check-display") {
        media::Identity id;
        auto src = media::findSource(id);
        std::cout << "MttVDD eligible " << src.screen.width << 'x' << src.screen.height << '\n';
        return 0;
    }
    if (command == "--interfaces") {
        for (const auto& ip : media::hardwareIps()) std::cout << ip << '\n';
        return 0;
    }
    if (command == "--desktop" || command == "--pattern") return media::serve(command == "--pattern");
    return 2;
} catch (media::Lost e) {
    std::cerr << "Display unavailable " << std::hex << e.code << '\n'; return 4;
} catch (media::NvError e) {
    std::cerr << "NVENC " << e.status << '\n'; return 5;
} catch (...) {
    std::cerr << "Session failed\n"; return 6;
}
