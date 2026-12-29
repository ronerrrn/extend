#pragma once
#include "graphics.hpp"

namespace media {
// Generated entirely on the GPU. Explicit test mode only, never a fallback for desktop capture.
class Pattern {
    ComPtr<ID3D11DeviceContext1> context;
    ComPtr<ID3D11RenderTargetView> view;
public:
    Pattern(const Device& d, const Converter& converter) {
        check(d.context.As(&context));
        check(d.gpu->CreateRenderTargetView(converter.bgra.Get(), nullptr, &view));
    }
    void draw(unsigned n) {
        const float blue[]{0,0,1,1}, red[]{1,0,0,1}, white[]{1,1,1,1};
        context->ClearRenderTargetView(view.Get(), blue);
        D3D11_RECT corner{0,0,192,192};
        context->ClearView(view.Get(), red, &corner, 1);
        LONG x = 200 + (n * 7) % 400;
        D3D11_RECT bar{x,250,x+90,640};
        context->ClearView(view.Get(), white, &bar, 1);
    }
};
}
