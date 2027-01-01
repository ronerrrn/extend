#pragma once
#include "graphics.hpp"
#include "cursor_vs.h"
#include "cursor_ps.h"

namespace media {
// One instance per duplication session. Neither the background nor a cursor survives a mode change.
class Cursor {
    const Device& d;
    const int width, height; // upright, before any 720p downscale
    const UINT turns;
    static constexpr UINT maxSide = 512;
    static constexpr UINT maxBytes = maxSide * maxSide * 4;
    struct Layout {
        int left, top, x, y, width, height;
        UINT turns, masked;
    };
    ComPtr<ID3D11VertexShader> vertex;
    ComPtr<ID3D11PixelShader> pixel;
    ComPtr<ID3D11Buffer> layout;
    ComPtr<ID3D11RenderTargetView> target;
    ComPtr<ID3D11Texture2D> patch, sprite;
    ComPtr<ID3D11ShaderResourceView> patchView, spriteView;
    std::vector<BYTE> bytes;
    std::vector<uint32_t> mono;
    DXGI_OUTDUPL_POINTER_POSITION pos{};
    UINT w{}, h{}, masked{};
    bool haveDesktop{}, valid{};

    void allocate(UINT sx, UINT sy) {
        if (w == sx && h == sy) return;
        D3D11_TEXTURE2D_DESC desc{};
        desc.MipLevels = desc.ArraySize = desc.SampleDesc.Count = 1;
        desc.Format = DXGI_FORMAT_B8G8R8A8_UNORM;
        desc.BindFlags = D3D11_BIND_SHADER_RESOURCE;
        desc.Width = sx;
        desc.Height = sy;
        check(d.gpu->CreateTexture2D(&desc, nullptr, &sprite));
        check(d.gpu->CreateShaderResourceView(sprite.Get(), nullptr, &spriteView));
        if (turns % 2) std::swap(desc.Width, desc.Height);
        check(d.gpu->CreateTexture2D(&desc, nullptr, &patch));
        check(d.gpu->CreateShaderResourceView(patch.Get(), nullptr, &patchView));
        w = sx;
        h = sy;
    }

    // Only the small cursor bitmap comes from the CPU, and only on a shape change.
    template<class Duplication>
    void readShape(Duplication& owner, UINT size) {
        valid = false;
        if (size > maxBytes) return;
        bytes.resize(size ? size : 64 * 64 * 4);
        DXGI_OUTDUPL_POINTER_SHAPE_INFO shape{};
        UINT required{};
        auto read = [&] {
            return owner.GetFramePointerShape(static_cast<UINT>(bytes.size()), bytes.data(), &required, &shape);
        };
        HRESULT hr = read();
        if (hr == DXGI_ERROR_MORE_DATA && required > bytes.size() && required <= maxBytes) {
            bytes.resize(required);
            hr = read();
        }
        if (hr == DXGI_ERROR_ACCESS_LOST || hr == DXGI_ERROR_DEVICE_REMOVED || hr == DXGI_ERROR_DEVICE_RESET)
            throw Lost{hr};
        if (FAILED(hr) || required > bytes.size() || !shape.Pitch || !shape.Width || !shape.Height ||
            shape.Width > maxSide || shape.Height > required / shape.Pitch) return;
        bool binary = shape.Type == DXGI_OUTDUPL_POINTER_SHAPE_TYPE_MONOCHROME;
        bool color = shape.Type == DXGI_OUTDUPL_POINTER_SHAPE_TYPE_COLOR;
        if (!binary && !color && shape.Type != DXGI_OUTDUPL_POINTER_SHAPE_TYPE_MASKED_COLOR) return;
        if (binary && shape.Height % 2) return;
        UINT rows = binary ? shape.Height / 2 : shape.Height;
        if (rows > maxSide || shape.Pitch < (binary ? (shape.Width + 7) / 8 : shape.Width * 4)) return;
        allocate(shape.Width, rows);
        const void* src = bytes.data();
        UINT pitch = shape.Pitch;
        masked = !color;
        if (binary) {
            // Expand stacked AND/XOR planes to masked BGRA. Alpha 255 means XOR with the desktop.
            mono.resize(w * h);
            for (UINT y = 0; y < h; ++y) {
                for (UINT x = 0; x < w; ++x) {
                    const UINT i = y * pitch + x / 8, bit = 0x80u >> (x % 8);
                    mono[y*w+x] = (bytes[i] & bit ? 0xff000000u : 0u)
                                | (bytes[i+h*pitch] & bit ? 0x00ffffffu : 0u);
                }
            }
            src = mono.data();
            pitch = w * 4;
        }
        d.context->UpdateSubresource(sprite.Get(), 0, nullptr, src, pitch, 0);
        valid = true;
    }

    // DXGI gives output-local top-left coordinates, already adjusted for the hot spot.
    std::optional<D3D11_BOX> bounds() const {
        if (!valid || !pos.Visible) return {};
        const int x = pos.Position.x, y = pos.Position.y;
        if (x >= width || y >= height || x <= -int(w) || y <= -int(h)) return {};
        const UINT l = std::max(0,x), t = std::max(0,y);
        const UINT r = std::min(width,x+int(w)), b = std::min(height,y+int(h));
        const UINT W = width, H = height;
        switch (turns) {
            case 1: return D3D11_BOX{t,W-r,0,b,W-l,1};
            case 2: return D3D11_BOX{W-r,H-b,0,W-l,H-t,1};
            case 3: return D3D11_BOX{H-b,l,0,H-t,r,1};
            default: return D3D11_BOX{l,t,0,r,b,1};
        }
    }

public:
    Cursor(const Device& device, const Converter& converter, int cx, int cy, UINT rotation)
        : d(device), width(cx), height(cy), turns(rotation) {
        check(d.gpu->CreateVertexShader(cursor_vs, sizeof(cursor_vs), nullptr, &vertex));
        check(d.gpu->CreatePixelShader(cursor_ps, sizeof(cursor_ps), nullptr, &pixel));
        D3D11_BUFFER_DESC desc{};
        desc.ByteWidth = sizeof(Layout);
        desc.BindFlags = D3D11_BIND_CONSTANT_BUFFER;
        check(d.gpu->CreateBuffer(&desc, nullptr, &layout));
        check(d.gpu->CreateRenderTargetView(converter.bgra.Get(), nullptr, &target));
    }

    // Called while the DXGI frame is leased. A pointer-only event can move or erase the cursor.
    template<class Duplication>
    bool update(Duplication& owner, const DXGI_OUTDUPL_FRAME_INFO& info) {
        const bool present = info.LastPresentTime.QuadPart != 0;
        const bool before = bounds().has_value();
        if (info.LastMouseUpdateTime.QuadPart) {
            const auto& next = info.PointerPosition;
            if (!present && valid && !info.PointerShapeBufferSize && pos.Visible == next.Visible &&
                pos.Position.x == next.Position.x && pos.Position.y == next.Position.y) return false;
            pos = next;
            if (info.PointerShapeBufferSize || (pos.Visible && !valid))
                readShape(owner, info.PointerShapeBufferSize);
        }
        haveDesktop |= present;
        return present || (haveDesktop && info.LastMouseUpdateTime.QuadPart && (before || bounds()));
    }

    void convert(Converter& converter) {
        const auto box = bounds();
        if (!box) return converter.convert();
        auto* ctx = d.context.Get();
        const UINT x = box->left, y = box->top, dx = box->right - x, dy = box->bottom - y;
        const Layout params{int(x),int(y),int(pos.Position.x),int(pos.Position.y),width,height,turns,masked};
        const D3D11_VIEWPORT viewport{float(x),float(y),float(dx),float(dy),0,1};
        ctx->CopySubresourceRegion(patch.Get(),0,0,0,0,converter.bgra.Get(),0,&*box);
        ctx->UpdateSubresource(layout.Get(),0,nullptr,&params,0,0);
        ctx->IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
        ctx->VSSetShader(vertex.Get(),nullptr,0);
        ctx->RSSetViewports(1,&viewport);
        ctx->OMSetRenderTargets(1,target.GetAddressOf(),nullptr);
        ctx->PSSetShader(pixel.Get(),nullptr,0);
        ctx->PSSetConstantBuffers(0,1,layout.GetAddressOf());
        ID3D11ShaderResourceView* inputs[]{patchView.Get(),spriteView.Get()};
        ctx->PSSetShaderResources(0,2,inputs);
        ctx->Draw(3,0);
        ID3D11ShaderResourceView* none[]{nullptr,nullptr};
        ctx->PSSetShaderResources(0,2,none);
        ctx->OMSetRenderTargets(0,nullptr,nullptr);
        converter.convert();
        // Keep a clean BGRA base on the GPU. The encoded NV12 frame retains the cursor.
        const D3D11_BOX origin{0,0,0,dx,dy,1};
        ctx->CopySubresourceRegion(converter.bgra.Get(),0,x,y,0,patch.Get(),0,&origin);
    }
};
}
