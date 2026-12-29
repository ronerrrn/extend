#include <rtc/rtc.hpp>
#include "encoder.hpp"
#include "pattern.hpp"
#include <iostream>

using namespace media;

// The test terminates at the reconstructed H.264 access unit. No sockets or signaling here.
using Nals = std::vector<std::vector<uint8_t>>;
Nals split(std::span<const uint8_t> bytes) {
    Nals nals;
    for (size_t i=0; i<bytes.size();) {
        auto z=i;
        while (i<bytes.size() && !bytes[i]) ++i;
        if (i>=bytes.size()) break;
        if (i-z>=2 && bytes[i]==1) {
            nals.emplace_back();
            ++i;
        } else {
            if (nals.empty()) throw std::runtime_error("malformed Annex B");
            nals.back().insert(nals.back().end(),bytes.begin()+z,bytes.begin()+i+1);
            ++i;
        }
    }
    return nals;
}

int main() try {
    auto cards = adapters();
    if (cards.empty()) return 77;
    Device d(cards.front().Get());
    for (bool limited : {false,true}) {
        auto pt=static_cast<uint8_t>(limited ? 102 : 96);
        auto config=std::make_shared<rtc::RtpPacketizationConfig>(1234,"extend",pt,90000);
        if (!limited) config->playoutDelayId=6;
        rtc::H264RtpPacketizer tx(rtc::NalUnit::Separator::StartSequence,config,1100);
        rtc::H264RtpDepacketizer rx;
        Converter converter(d,1920,1080,0,limited);
        Pattern pattern(d,converter);
        Encoder encoder(d,converter,Profile::baseline,limited?30:60,12000000);
        unsigned fragments=0;
        for (unsigned i=0;i<20;++i) {
            pattern.draw(i);
            converter.convert();
            uint32_t timestamp=i*(limited?3000:1500);
            config->timestamp=timestamp;
            encoder.encode(timestamp,i==12,[&](std::span<const uint8_t> bytes,bool) {
                auto p=reinterpret_cast<const std::byte*>(bytes.data());
                rtc::message_vector packets{rtc::make_message(p,p+bytes.size())};
                tx.outgoing(packets,[](auto){});
                if (packets.empty()) throw std::runtime_error("empty RTP");
                for (auto& packet : packets) {
                    auto data=reinterpret_cast<const uint8_t*>(packet->data());
                    const size_t offset=limited?12:20;
                    if (packet->size()<=offset || packet->size()>1200 || (data[1]&127)!=pt ||
                        ((data[1]&128)!=0) != (packet==packets.back()) ||
                        ((data[0]&16)!=0) == limited) throw std::runtime_error("RTP header");
                    if (!limited && (data[16]!=0x62 || data[17] || data[18] || data[19]))
                        throw std::runtime_error("playout delay");
                    if ((data[offset]&31)==28) ++fragments;
                }
                rx.incomingChain(packets,[](auto){});
                if (packets.size()!=1 || !packets[0]->frameInfo ||
                    packets[0]->frameInfo->timestamp!=timestamp) throw std::runtime_error("RTP clock");
                auto data=reinterpret_cast<const uint8_t*>(packets[0]->data());
                if (split(bytes)!=split({data,packets[0]->size()})) throw std::runtime_error("NAL mismatch");
            });
        }
        if (!fragments) throw std::runtime_error("missing FU-A");
        std::cout << converter.width << " x " << converter.height << " RTP round trip OK\n";
    }
    return 0;
} catch (const std::exception& e) {
    std::cerr << e.what() << '\n'; return 1;
} catch (...) { return 1; }
