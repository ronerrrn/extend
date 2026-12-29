#pragma once
#include <winsock2.h>
#include <ws2tcpip.h>
#include <iphlpapi.h>
#include <netioapi.h>
#include <string>
#include <vector>

namespace media {
// Same physical-adapter policy as Get-NetAdapter -Physical, without a PowerShell/WMI dependency.
inline std::vector<std::string> hardwareIps() {
    ULONG bytes = 16384;
    std::vector<unsigned char> data(bytes);
    auto get = [&] {
        return GetAdaptersAddresses(AF_INET, GAA_FLAG_SKIP_ANYCAST | GAA_FLAG_SKIP_MULTICAST |
            GAA_FLAG_SKIP_DNS_SERVER, nullptr, reinterpret_cast<IP_ADAPTER_ADDRESSES*>(data.data()), &bytes);
    };
    auto status = get();
    if (status == ERROR_BUFFER_OVERFLOW) { data.resize(bytes); status = get(); }
    if (status != NO_ERROR) return {};
    std::vector<std::string> result;
    for (auto* a = reinterpret_cast<IP_ADAPTER_ADDRESSES*>(data.data()); a; a = a->Next) {
        MIB_IF_ROW2 row{};
        row.InterfaceLuid = a->Luid;
        if (a->OperStatus != IfOperStatusUp || GetIfEntry2(&row) != NO_ERROR ||
            !row.InterfaceAndOperStatusFlags.HardwareInterface ||
            (row.Type != IF_TYPE_ETHERNET_CSMACD && row.Type != IF_TYPE_IEEE80211)) continue;
        for (auto* u = a->FirstUnicastAddress; u; u = u->Next) {
            if (u->DadState != IpDadStatePreferred || u->Address.lpSockaddr->sa_family != AF_INET) continue;
            auto ip = reinterpret_cast<sockaddr_in*>(u->Address.lpSockaddr)->sin_addr;
            auto octets = ip.S_un.S_un_b;
            if (!(octets.s_b1 == 10 || (octets.s_b1 == 192 && octets.s_b2 == 168) ||
                 (octets.s_b1 == 172 && octets.s_b2 >= 16 && octets.s_b2 <= 31))) continue;
            char text[INET_ADDRSTRLEN]{};
            if (InetNtopA(AF_INET, &ip, text, sizeof(text))) result.emplace_back(text);
        }
    }
    return result;
}
}
