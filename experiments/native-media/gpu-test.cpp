#include "pattern.hpp"
#include <iostream>

using namespace media;
// Test-only readback. This target never opens a desktop or a network socket.
int main() try {
    auto cards = adapters();
    if (cards.empty()) return 77;
    Device device(cards.front().Get());
    for (UINT scenario = 0; scenario < 7; ++scenario) {
        const UINT turn = scenario < 4 ? scenario : scenario == 6 ? 1 : 0;
        const bool portrait = turn % 2 || scenario >= 4;
        const bool scale = scenario >= 5;
        Converter c(device, portrait ? 1080 : 1920, portrait ? 1920 : 1080, turn, scale);
        if (portrait && (c.width != (scale ? 720u : 1080u) || c.height != (scale ? 1280u : 1920u)))
            throw std::runtime_error("portrait dimensions");
        Pattern(device,c).draw(1);
        c.convert();
        D3D11_TEXTURE2D_DESC desc{};
        c.nv12->GetDesc(&desc);
        desc.BindFlags = 0;
        desc.Usage = D3D11_USAGE_STAGING;
        desc.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
        ComPtr<ID3D11Texture2D> test;
        check(device.gpu->CreateTexture2D(&desc, nullptr, &test));
        device.context->CopyResource(test.Get(), c.nv12.Get());
        D3D11_MAPPED_SUBRESOURCE map{};
        check(device.context->Map(test.Get(),0,D3D11_MAP_READ,0,&map));
        auto data = static_cast<unsigned char*>(map.pData);
        bool correct = true;
        for (UINT i = 0; i < 4; ++i) {
            UINT x = i == 1 || i == 2 ? c.width - 64 : 64;
            UINT y = i >= 2 ? c.height - 64 : 64;
            int Y = data[y * map.RowPitch + x];
            auto uv = data + (c.height + y / 2) * map.RowPitch + x;
            bool red = i == turn;
            correct &= abs(Y - (red ? 63 : 32)) <= 4 && abs(uv[0] - (red ? 102 : 240)) <= 5 &&
                       abs(uv[1] - (red ? 240 : 118)) <= 5;
            std::cout << turn << " corner " << i << " YUV " << Y << ' ' << +uv[0] << ' ' << +uv[1] << '\n';
        }
        device.context->Unmap(test.Get(),0);
        if (!correct) return 1;
    }
    return 0;
} catch (Lost e) {
    std::cerr << "D3D error " << std::hex << e.code << '\n'; return 1;
} catch (const std::exception& e) {
    std::cerr << e.what() << '\n'; return 1;
}
