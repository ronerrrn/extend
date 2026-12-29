#pragma once
#include "contracts.hpp"
#include <windows.h>
#include <d3d11_1.h>
#include <dxgi1_2.h>
#include <wrl/client.h>
#include <stdexcept>

namespace media {
using Microsoft::WRL::ComPtr;
struct Lost { HRESULT code = DXGI_ERROR_ACCESS_LOST; };
inline void check(HRESULT hr) {
    if (FAILED(hr)) throw Lost{hr};
}
struct Device {
    ComPtr<ID3D11Device> gpu;
    ComPtr<ID3D11DeviceContext> context;
    explicit Device(IDXGIAdapter1* adapter) {
        const D3D_FEATURE_LEVEL level = D3D_FEATURE_LEVEL_11_0;
        check(D3D11CreateDevice(adapter, D3D_DRIVER_TYPE_UNKNOWN, nullptr,
            D3D11_CREATE_DEVICE_VIDEO_SUPPORT | D3D11_CREATE_DEVICE_BGRA_SUPPORT,
            &level, 1, D3D11_SDK_VERSION, &gpu, nullptr, &context));
    }
    ComPtr<ID3D11Texture2D> texture(UINT w, UINT h, DXGI_FORMAT format) const {
        D3D11_TEXTURE2D_DESC desc{};
        desc.Width = w; desc.Height = h;
        desc.MipLevels = desc.ArraySize = desc.SampleDesc.Count = 1;
        desc.Format = format;
        desc.BindFlags = D3D11_BIND_RENDER_TARGET;
        ComPtr<ID3D11Texture2D> result;
        check(gpu->CreateTexture2D(&desc, nullptr, &result));
        return result;
    }
};

inline std::vector<ComPtr<IDXGIAdapter1>> adapters() {
    ComPtr<IDXGIFactory1> factory;
    check(CreateDXGIFactory1(IID_PPV_ARGS(&factory)));
    std::vector<ComPtr<IDXGIAdapter1>> found;
    for (UINT n = 0;; ++n) {
        ComPtr<IDXGIAdapter1> adapter;
        auto hr = factory->EnumAdapters1(n, &adapter);
        if (hr == DXGI_ERROR_NOT_FOUND) break;
        check(hr);
        DXGI_ADAPTER_DESC1 desc{};
        check(adapter->GetDesc1(&desc));
        if (desc.VendorId == 0x10de && !(desc.Flags & DXGI_ADAPTER_FLAG_SOFTWARE))
            found.push_back(adapter);
    }
    return found;
}

class Converter {
    ComPtr<ID3D11VideoContext> context;
    ComPtr<ID3D11VideoProcessor> processor;
    ComPtr<ID3D11VideoProcessorInputView> input;
    ComPtr<ID3D11VideoProcessorOutputView> output;
public:
    const UINT width, height;
    ComPtr<ID3D11Texture2D> bgra, nv12;
    // turns is clockwise in quarter turns, from the unrotated DXGI surface to the desktop.
    Converter(const Device& d, UINT w, UINT h, UINT turns, bool limit720 = false) :
        width(limit720 ? (w > h ? 1280 : 720) : w), height(limit720 ? (w > h ? 720 : 1280) : h),
        bgra(d.texture(turns % 2 ? h : w, turns % 2 ? w : h, DXGI_FORMAT_B8G8R8A8_UNORM)),
        nv12(d.texture(width, height, DXGI_FORMAT_NV12)) {
        ComPtr<ID3D11VideoDevice> video;
        check(d.gpu.As(&video));
        check(d.context.As(&context));
        D3D11_VIDEO_PROCESSOR_CONTENT_DESC desc{};
        desc.InputFrameFormat = D3D11_VIDEO_FRAME_FORMAT_PROGRESSIVE;
        desc.InputFrameRate = desc.OutputFrameRate = {60,1};
        desc.InputWidth = turns % 2 ? h : w;
        desc.InputHeight = turns % 2 ? w : h;
        desc.OutputWidth = width; desc.OutputHeight = height;
        desc.Usage = D3D11_VIDEO_USAGE_PLAYBACK_NORMAL;
        ComPtr<ID3D11VideoProcessorEnumerator> formats;
        check(video->CreateVideoProcessorEnumerator(&desc, &formats));
        D3D11_VIDEO_PROCESSOR_CAPS caps{};
        check(formats->GetVideoProcessorCaps(&caps));
        if (turns && !(caps.FeatureCaps & D3D11_VIDEO_PROCESSOR_FEATURE_CAPS_ROTATION))
            throw std::runtime_error("rotation");
        UINT inFlags{}, outFlags{};
        check(formats->CheckVideoProcessorFormat(DXGI_FORMAT_B8G8R8A8_UNORM, &inFlags));
        check(formats->CheckVideoProcessorFormat(DXGI_FORMAT_NV12, &outFlags));
        if (!(inFlags & D3D11_VIDEO_PROCESSOR_FORMAT_SUPPORT_INPUT) ||
            !(outFlags & D3D11_VIDEO_PROCESSOR_FORMAT_SUPPORT_OUTPUT)) throw std::runtime_error("format");
        check(video->CreateVideoProcessor(formats.Get(), 0, &processor));
        D3D11_VIDEO_PROCESSOR_INPUT_VIEW_DESC in{};
        in.ViewDimension = D3D11_VPIV_DIMENSION_TEXTURE2D;
        check(video->CreateVideoProcessorInputView(bgra.Get(), formats.Get(), &in, &input));
        D3D11_VIDEO_PROCESSOR_OUTPUT_VIEW_DESC out{};
        out.ViewDimension = D3D11_VPOV_DIMENSION_TEXTURE2D;
        check(video->CreateVideoProcessorOutputView(nv12.Get(), formats.Get(), &out, &output));
        auto* p = processor.Get();
        context->VideoProcessorSetStreamAutoProcessingMode(p, 0, FALSE);
        context->VideoProcessorSetStreamFrameFormat(p, 0, desc.InputFrameFormat);
        context->VideoProcessorSetStreamRotation(p, 0, turns != 0,
            static_cast<D3D11_VIDEO_PROCESSOR_ROTATION>(turns));
        D3D11_VIDEO_PROCESSOR_COLOR_SPACE rgb{}, yuv{};
        rgb.Nominal_Range = D3D11_VIDEO_PROCESSOR_NOMINAL_RANGE_0_255;
        yuv.YCbCr_Matrix = 1; // BT.709
        yuv.Nominal_Range = D3D11_VIDEO_PROCESSOR_NOMINAL_RANGE_16_235;
        context->VideoProcessorSetStreamColorSpace(p, 0, &rgb);
        context->VideoProcessorSetOutputColorSpace(p, &yuv);
    }
    void convert() {
        D3D11_VIDEO_PROCESSOR_STREAM stream{};
        stream.Enable = TRUE;
        stream.pInputSurface = input.Get();
        check(context->VideoProcessorBlt(processor.Get(), output.Get(), 0, 1, &stream));
    }
};
}
