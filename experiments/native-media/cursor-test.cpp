#include "cursor.hpp"
#include <iostream>

using namespace media;
namespace {
void require(bool ok, const char* message) {
    if (!ok) throw std::runtime_error(message);
}

// Synthetic DXGI notifications, real D3D11 compositor, rotation, scaling and NV12 conversion.
struct Fixture {
    DXGI_OUTDUPL_POINTER_SHAPE_INFO meta{};
    std::vector<BYTE> bitmap;
    unsigned reads{};
    HRESULT GetFramePointerShape(UINT capacity, void* dest, UINT* required, DXGI_OUTDUPL_POINTER_SHAPE_INFO* info) {
        ++reads;
        *required = static_cast<UINT>(bitmap.size());
        if (capacity < *required) return DXGI_ERROR_MORE_DATA;
        *info = meta;
        memcpy(dest,bitmap.data(),bitmap.size());
        return S_OK;
    }
    void color(bool masked) {
        meta = {UINT(masked ? DXGI_OUTDUPL_POINTER_SHAPE_TYPE_MASKED_COLOR : DXGI_OUTDUPL_POINTER_SHAPE_TYPE_COLOR),
                48,32,208,{10,9}};
        bitmap.assign(meta.Height * meta.Pitch,0);
        for (UINT y=0; y<32; ++y) for (UINT x=0; x<48; ++x) {
            BYTE* p = bitmap.data()+y*meta.Pitch+x*4;
            if (masked) {
                if (x<24) memset(p,255,4); // XOR white
                else p[2]=255; // replace with red
            } else if (x<24 || y>=16) {
                memset(p,255,4);
                if (x>=24) p[3]=128;
            }
        }
    }
    void monochrome() {
        meta = {DXGI_OUTDUPL_POINTER_SHAPE_TYPE_MONOCHROME,48,64,8,{0,0}};
        bitmap.assign(512,0);
        for (UINT y=0; y<32; ++y) {
            memset(bitmap.data()+y*8,255,3);           // left half AND
            if (y<16) memset(bitmap.data()+256+y*8,255,6); // upper half XOR
        }
    }
};

DXGI_OUTDUPL_FRAME_INFO event(int x, int y, bool visible, UINT bytes=0) {
    DXGI_OUTDUPL_FRAME_INFO f{};
    f.LastMouseUpdateTime.QuadPart = 1;
    f.PointerPosition = {{x,y},visible};
    f.PointerShapeBufferSize = bytes;
    return f;
}

void scenario(Device& d, UINT turn, bool scale) {
    int width = turn%2 ? 1080 : 1920, height = turn%2 ? 1920 : 1080;
    Converter c(d,width,height,turn,scale);
    Cursor cursor(d,c,width,height,turn);
    Fixture f;
    ComPtr<ID3D11RenderTargetView> view;
    check(d.gpu->CreateRenderTargetView(c.bgra.Get(),nullptr,&view));
    const float blue[]{0,0,1,1};
    d.context->ClearRenderTargetView(view.Get(),blue);
    D3D11_TEXTURE2D_DESC desc{};
    c.nv12->GetDesc(&desc);
    desc.BindFlags = 0;
    desc.Usage = D3D11_USAGE_STAGING;
    desc.CPUAccessFlags = D3D11_CPU_ACCESS_READ;
    ComPtr<ID3D11Texture2D> staging;
    check(d.gpu->CreateTexture2D(&desc,nullptr,&staging));
    struct Point { int x,y,value; };
    auto expect = [&](DXGI_OUTDUPL_FRAME_INFO info, std::initializer_list<Point> samples) {
        require(cursor.update(f,info),"dropped update");
        cursor.convert(c);
        d.context->CopyResource(staging.Get(),c.nv12.Get());
        D3D11_MAPPED_SUBRESOURCE map{};
        check(d.context->Map(staging.Get(),0,D3D11_MAP_READ,0,&map));
        bool ok=true;
        for (auto [x,y,value] : samples) {
            const int actual=static_cast<BYTE*>(map.pData)[(y*c.height/height)*map.RowPitch+x*c.width/width];
            if (abs(actual-value)>4) {
                std::cerr << "turn " << turn << " scale " << scale << " at " << x << "," << y
                          << " expected " << value << " actual " << actual << '\n';
                ok=false;
            }
        }
        d.context->Unmap(staging.Get(),0);
        require(ok,"cursor pixels");
    };

    f.color(false);
    require(!cursor.update(f,event(200,100,true,1)),"no clean desktop yet");
    require(f.reads==2,"retry small buffer");
    DXGI_OUTDUPL_FRAME_INFO image{};
    image.LastPresentTime.QuadPart=1;
    expect(image,{{208,108,235},{236,108,32},{236,124,134},{198,100,32}});
    require(!cursor.update(f,event(200,100,true)),"unchanged visible cursor");
    auto still = event(200,100,true);
    still.LastPresentTime.QuadPart = 2;
    expect(still,{{208,108,235},{236,108,32}});
    expect(event(212,100,true),{{208,108,32},{218,108,235},{248,108,32}});
    expect(event(-12,-16,true),{{4,4,235},{22,6,134},{218,108,32}});
    expect(event(width-12,height-10,true),{{width-5,height-5,235},{4,4,32}});
    expect(event(0,0,false),{{width-5,height-5,32}});
    require(!cursor.update(f,event(0,0,false)),"unchanged hidden cursor");
    require(!cursor.update(f,event(-100,-100,true)),"outside output");
    require(f.reads==2,"position updates must reuse shape");
    f.monochrome();
    expect(event(300,300,true,512),{{308,308,219},{336,308,235},{308,324,32},{336,324,16}});
    f.color(true);
    expect(event(300,300,true,6656),{{308,308,219},{336,308,63},{308,324,219},{336,324,63}});
    f.meta.Pitch=1;
    expect(event(300,300,true,6656),{{308,308,32},{336,308,32}});
    f.color(false);
    expect(event(100,100,true),{{108,108,235}});
    expect(event(width,0,true),{{108,108,32}});
}
}

int main() try {
    auto cards = adapters();
    if (cards.empty()) return 77;
    Device d(cards.front().Get());
    for (UINT turn=0; turn<4; ++turn) for (bool scale : {false,true}) scenario(d,turn,scale);
    return 0;
} catch (Lost e) {
    std::cerr << "D3D error " << std::hex << e.code << '\n';
    return 1;
} catch (const std::exception& e) {
    std::cerr << e.what() << '\n';
    return 1;
}
