#pragma once
#include "cursor.hpp"

namespace media {
inline std::vector<Screen> enumerateScreens(bool includePhysicalIds = false) {
    std::vector<Screen> screens;
    for (DWORD i = 0;; ++i) {
        DISPLAY_DEVICEW dev{}; dev.cb = sizeof(dev);
        if (!EnumDisplayDevicesW(nullptr, i, &dev, 0)) break;
        const bool vdd = !wcscmp(dev.DeviceString, L"Virtual Display Driver") &&
            !_wcsicmp(dev.DeviceID, L"Root\\MttVDD");
        DISPLAY_DEVICEW monitor{}; monitor.cb = sizeof(monitor);
        // Selection needs the interface ID only for MttVDD. Keep every output's
        // geometry and primary flag for overlap and main-screen checks.
        if (vdd || includePhysicalIds)
            EnumDisplayDevicesW(dev.DeviceName, 0, &monitor, EDD_GET_DEVICE_INTERFACE_NAME);
        DISPLAY_DEVICEW extra{}; extra.cb = sizeof(extra);
        if (vdd && EnumDisplayDevicesW(dev.DeviceName, 1, &extra, EDD_GET_DEVICE_INTERFACE_NAME))
            throw Lost{};
        DEVMODEW mode{}; mode.dmSize = sizeof(mode);
        bool active = (dev.StateFlags & DISPLAY_DEVICE_ATTACHED_TO_DESKTOP) != 0;
        if (active && !EnumDisplaySettingsW(dev.DeviceName, ENUM_CURRENT_SETTINGS, &mode)) throw Lost{};
        screens.push_back({dev.DeviceName, monitor.DeviceID, vdd,
            (dev.StateFlags & DISPLAY_DEVICE_PRIMARY_DEVICE) != 0, active,
            int(mode.dmPosition.x), int(mode.dmPosition.y), int(mode.dmPelsWidth),
            int(mode.dmPelsHeight), int(mode.dmDisplayOrientation), int(mode.dmDisplayFrequency)});
    }
    return screens;
}

inline Screen current() {
    auto target = select(enumerateScreens());
    if (!target) throw Lost{};
    return *target;
}

struct Source {
    Screen screen;
    ComPtr<IDXGIAdapter1> adapter;
    ComPtr<IDXGIOutput1> output;
};
inline Source findSource(Identity& identity) {
    auto t = current();
    if (!identity.accept(t)) throw std::runtime_error("identity");
    Source found{t,{},{}};
    for (const auto& a : adapters()) {
        for (UINT i = 0;; ++i) {
            ComPtr<IDXGIOutput> out;
            auto hr = a->EnumOutputs(i, &out);
            if (hr == DXGI_ERROR_NOT_FOUND) break;
            check(hr);
            DXGI_OUTPUT_DESC d{};
            check(out->GetDesc(&d));
            if (!d.AttachedToDesktop || t.name != d.DeviceName) continue;
            MONITORINFO m{}; m.cbSize = sizeof(m);
            const auto& r = d.DesktopCoordinates;
            if (found.output || !GetMonitorInfoW(d.Monitor, &m) || (m.dwFlags & MONITORINFOF_PRIMARY)
                || r.left != t.x || r.top != t.y || r.right != t.x + t.width || r.bottom != t.y + t.height)
                throw Lost{};
            found.adapter = a;
            check(out.As(&found.output));
        }
    }
    if (!found.output) throw Lost{DXGI_ERROR_NOT_FOUND};
    return found;
}

struct Frame {
    Time acquired;
    double acquireMs, submitMs;
    UINT skipped;
};
class Desktop {
    Screen expected;
    ComPtr<IDXGIOutputDuplication> duplication;
    UINT rotation() {
        DXGI_OUTDUPL_DESC desc{};
        duplication->GetDesc(&desc);
        if (desc.Rotation < DXGI_MODE_ROTATION_IDENTITY || desc.Rotation > DXGI_MODE_ROTATION_ROTATE270)
            throw Lost{};
        return desc.Rotation - DXGI_MODE_ROTATION_IDENTITY;
    }
    UINT start(IDXGIOutput1* output) {
        check(output->DuplicateOutput(device.gpu.Get(), &duplication));
        if (expected != current()) throw Lost{};
        return rotation();
    }
public:
    Device device;
    Converter converter;
private:
    Cursor cursor;
public:
    explicit Desktop(const Source& src, bool limit720) : expected(src.screen), device(src.adapter.Get()),
        converter(device, expected.width, expected.height, start(src.output.Get()), limit720),
        cursor(device, converter, expected.width, expected.height, rotation()) {}

    void verify() const {
        if (current() != expected) throw Lost{};
    }

    std::optional<Frame> next(UINT timeoutMs) {
        DXGI_OUTDUPL_FRAME_INFO info{};
        ComPtr<IDXGIResource> acquired;
        const auto begin = Clock::now();
        HRESULT hr = duplication->AcquireNextFrame(timeoutMs, &info, &acquired);
        auto now = Clock::now();
        if (hr == DXGI_ERROR_WAIT_TIMEOUT) return {};
        check(hr);
        struct Lease {
            IDXGIOutputDuplication* owner;
            ~Lease() { if (owner) owner->ReleaseFrame(); }
        } lease{duplication.Get()};
        if (!cursor.update(*duplication.Get(), info)) return {};
        if (info.LastPresentTime.QuadPart) {
            ComPtr<ID3D11Texture2D> image;
            check(acquired.As(&image));
            D3D11_TEXTURE2D_DESC source{}, dest{};
            image->GetDesc(&source);
            converter.bgra->GetDesc(&dest);
            if (source.Width != dest.Width || source.Height != dest.Height || source.Format != dest.Format)
                throw Lost{};
            device.context->CopyResource(converter.bgra.Get(), image.Get());
        }
        lease.owner = nullptr;
        check(duplication->ReleaseFrame());
        cursor.convert(converter);
        return Frame{now,ms(begin, now),ms(now, Clock::now()),
            info.AccumulatedFrames ? info.AccumulatedFrames - 1 : 0};
    }
};
}
