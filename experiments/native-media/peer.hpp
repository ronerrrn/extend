#pragma once
#include "encoder.hpp"
#include <rtc/rtc.h>
#include <atomic>
#include <random>
#include <thread>

namespace media {
inline void rtcCheck(int status) {
    if (status < 0) throw std::runtime_error("rtc");
}
struct Format {
    uint8_t pt;
    const char* id;
    Profile profile;
};
inline constexpr Format formats[]{
    {103,"420033",Profile::baseline}, {104,"4d0033",Profile::main},
    {105,"640033",Profile::high}, {106,"42e033",Profile::baseline},
    {96,"42002a",Profile::baseline}, {97,"4d002a",Profile::main},
    {98,"640032",Profile::high}, {99,"42e02a",Profile::baseline},
    {100,"42001f",Profile::baseline}, {101,"4d001f",Profile::main},
    {102,"42e01f",Profile::baseline}
};
inline std::string videoDescription(uint32_t ssrc, bool fast) {
    std::string line = "m=video 9 UDP/TLS/RTP/SAVPF";
    for (auto f : formats) if (fast || f.pt < 103) line += " " + std::to_string(f.pt);
    line += "\r\nc=IN IP4 0.0.0.0\r\na=mid:0\r\na=sendonly\r\na=rtcp-mux\r\n"
            "a=extmap:6 http://www.webrtc.org/experiments/rtp-hdrext/playout-delay\r\n"
            "a=msid:extend screen\r\n";
    for (auto f : formats) {
        if (!fast && f.pt >= 103) continue;
        auto pt = std::to_string(f.pt);
        line += "a=rtpmap:" + pt + " H264/90000\r\na=fmtp:" + pt +
            " level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=" + f.id +
            "\r\na=rtcp-fb:" + pt + " nack\r\na=rtcp-fb:" + pt + " nack pli\r\n";
    }
    auto prefix = "a=ssrc:" + std::to_string(ssrc);
    return line + prefix + " cname:extend\r\n" + prefix + " msid:extend screen\r\n";
}

class Peer {
    int pc = -1, track = -1;
    std::random_device random;
    const uint32_t ssrc = random() | 1u, base = random();
    std::atomic<bool> gathered{}, key{true};
    std::atomic<rtcState> state{RTC_NEW};
public:
    Peer() {
        rtcInitLogger(RTC_LOG_NONE, nullptr);
        rtcCheck(rtcSetThreadPoolSize(2));
    }
    Peer(const Peer&) = delete;
    ~Peer() {
        if (pc >= 0) {
            rtcSetGatheringStateChangeCallback(pc, nullptr);
            rtcSetStateChangeCallback(pc, nullptr);
            rtcClosePeerConnection(pc);
        }
        if (track >= 0) rtcDeleteTrack(track);
        if (pc >= 0) rtcDeletePeerConnection(pc);
        // Global cleanup runs after the peer and all media resources have been released.
    }
    std::string offer(const std::string& ip, bool fast) {
        rtcConfiguration config{};
        config.bindAddress = ip.c_str();
        config.disableAutoNegotiation = true;
        config.forceMediaTransport = true;
        config.mtu = 1200;
        rtcCheck(pc = rtcCreatePeerConnection(&config));
        rtcSetUserPointer(pc, this);
        rtcCheck(rtcSetGatheringStateChangeCallback(pc, [](int, rtcGatheringState s, void* p) {
            if (p && s == RTC_GATHERING_COMPLETE) static_cast<Peer*>(p)->gathered = true;
        }));
        rtcCheck(rtcSetStateChangeCallback(pc, [](int, rtcState s, void* p) {
            if (p) static_cast<Peer*>(p)->state = s;
        }));
        rtcCheck(track = rtcAddTrack(pc, videoDescription(ssrc, fast).c_str()));
        rtcSetUserPointer(track, this);
        rtcCheck(rtcSetLocalDescription(pc, "offer"));
        for (int i = 0; i < 300 && !gathered; ++i) Sleep(10);
        if (!gathered) throw std::runtime_error("gather");
        char sdp[64000]{};
        rtcCheck(rtcGetLocalDescription(pc, sdp, sizeof(sdp)));
        return sdp;
    }
    Profile answer(uint8_t payload, bool delay, const std::string& sdp) {
        auto f = std::find_if(std::begin(formats), std::end(formats), [=](Format v){return v.pt == payload;});
        if (f == std::end(formats)) throw std::runtime_error("codec");
        rtcPacketizerInit packet{};
        packet.ssrc = ssrc;
        packet.cname = "extend";
        packet.payloadType = payload;
        packet.clockRate = 90000;
        packet.sequenceNumber = static_cast<uint16_t>(random());
        packet.timestamp = base;
        packet.maxFragmentSize = 1100;
        packet.nalSeparator = RTC_NAL_SEPARATOR_START_SEQUENCE;
        if (delay) packet.playoutDelayId = 6;
        rtcCheck(rtcSetH264Packetizer(track, &packet));
        rtcCheck(rtcChainRtcpSrReporter(track));
        rtcCheck(rtcChainRtcpNackResponder(track, 512));
        rtcCheck(rtcChainPliHandler(track, [](int, void* p) {
            if (p) static_cast<Peer*>(p)->key = true;
        }));
        rtcCheck(rtcSetRemoteDescription(pc, sdp.c_str(), "answer"));
        return f->profile;
    }
    bool connected() const { return state == RTC_CONNECTED && rtcIsOpen(track); }
    bool failed() const { return state >= RTC_FAILED; }
    bool wantsKey() const { return key.load(); }
    bool takeKey() { return key.exchange(false); }
    void send(uint32_t timestamp, std::span<const uint8_t> bytes) {
        if (!connected() || bytes.empty() || bytes.size() > 4000000) throw std::runtime_error("track");
        rtcCheck(rtcSetTrackRtpTimestamp(track, base + timestamp));
        rtcCheck(rtcSendMessage(track, reinterpret_cast<const char*>(bytes.data()), static_cast<int>(bytes.size())));
    }
};
}
