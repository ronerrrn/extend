#pragma once
#include "graphics.hpp"
#include <nvEncodeAPI.h>
#include <span>

namespace media {
enum class Profile { baseline, main, high };
struct NvError { NVENCSTATUS status; };
inline void nv(NVENCSTATUS status) {
    if (status != NV_ENC_SUCCESS) throw NvError{status};
}

// One in-flight picture. No lookahead, no B frames and no queue of stale desktop images.
// Members also own partially constructed sessions (e.g. failure during registration).
class Encoder {
    struct Session {
        HMODULE module = LoadLibraryExW(L"nvEncodeAPI64.dll", nullptr, LOAD_LIBRARY_SEARCH_SYSTEM32);
        NV_ENCODE_API_FUNCTION_LIST api{};
        void* handle{};
        NV_ENC_REGISTERED_PTR registered{};
        NV_ENC_OUTPUT_PTR output{};
        bool initialized{};
        Session() = default;
        Session(const Session&) = delete;
        ~Session() {
            if (initialized) {
                NV_ENC_PIC_PARAMS eos{};
                eos.version = NV_ENC_PIC_PARAMS_VER;
                eos.encodePicFlags = NV_ENC_PIC_FLAG_EOS;
                api.nvEncEncodePicture(handle, &eos);
            }
            if (output) api.nvEncDestroyBitstreamBuffer(handle, output);
            if (registered) api.nvEncUnregisterResource(handle, registered);
            if (handle) api.nvEncDestroyEncoder(handle);
            if (module) FreeLibrary(module);
        }
    } s;
    UINT width, height;
    uint32_t index{};
public:
    Encoder(const Device& device, const Converter& c, Profile profile, UINT fps, UINT bitrate) :
        width(c.width), height(c.height) {
        if (!s.module) throw std::runtime_error("nvenc-driver");
        auto create = reinterpret_cast<decltype(&NvEncodeAPICreateInstance)>(
            GetProcAddress(s.module, "NvEncodeAPICreateInstance"));
        auto version = reinterpret_cast<decltype(&NvEncodeAPIGetMaxSupportedVersion)>(
            GetProcAddress(s.module, "NvEncodeAPIGetMaxSupportedVersion"));
        if (!create || !version) throw std::runtime_error("nvenc-api");
        uint32_t supported{};
        nv(version(&supported));
        if (supported < ((NVENCAPI_MAJOR_VERSION << 4) | NVENCAPI_MINOR_VERSION))
            throw std::runtime_error("nvenc-version");
        s.api.version = NV_ENCODE_API_FUNCTION_LIST_VER;
        nv(create(&s.api));
        NV_ENC_OPEN_ENCODE_SESSION_EX_PARAMS open{};
        open.version = NV_ENC_OPEN_ENCODE_SESSION_EX_PARAMS_VER;
        open.apiVersion = NVENCAPI_VERSION;
        open.deviceType = NV_ENC_DEVICE_TYPE_DIRECTX;
        open.device = device.gpu.Get();
        nv(s.api.nvEncOpenEncodeSessionEx(&open, &s.handle));

        NV_ENC_INITIALIZE_PARAMS init{};
        init.version = NV_ENC_INITIALIZE_PARAMS_VER;
        init.encodeGUID = NV_ENC_CODEC_H264_GUID;
        init.presetGUID = NV_ENC_PRESET_P3_GUID;
        init.tuningInfo = NV_ENC_TUNING_INFO_ULTRA_LOW_LATENCY;
        init.encodeWidth = init.darWidth = width;
        init.encodeHeight = init.darHeight = height;
        init.frameRateNum = fps;
        init.frameRateDen = 1;
        init.enablePTD = 1;
        NV_ENC_PRESET_CONFIG preset{};
        preset.version = NV_ENC_PRESET_CONFIG_VER;
        auto& cfg = preset.presetCfg;
        cfg.version = NV_ENC_CONFIG_VER;
        nv(s.api.nvEncGetEncodePresetConfigEx(s.handle, init.encodeGUID, init.presetGUID,
                                              init.tuningInfo, &preset));
        cfg.profileGUID = profile == Profile::high ? NV_ENC_H264_PROFILE_HIGH_GUID :
            profile == Profile::main ? NV_ENC_H264_PROFILE_MAIN_GUID : NV_ENC_H264_PROFILE_BASELINE_GUID;
        cfg.gopLength = 2 * fps;
        cfg.frameIntervalP = 1;
        auto& rc = cfg.rcParams;
        rc.rateControlMode = NV_ENC_PARAMS_RC_CBR;
        rc.averageBitRate = rc.maxBitRate = bitrate;
        rc.vbvBufferSize = rc.vbvInitialDelay = bitrate / fps;
        rc.zeroReorderDelay = 1;
        rc.enableLookahead = 0;
        rc.lookaheadDepth = 0;
        auto& h = cfg.encodeCodecConfig.h264Config;
        h.idrPeriod = cfg.gopLength;
        h.repeatSPSPPS = 1;
        h.chromaFormatIDC = 1;
        h.maxNumRefFrames = 1;
        h.level = NV_ENC_LEVEL_AUTOSELECT;
        if (profile == Profile::baseline)
            h.entropyCodingMode = NV_ENC_H264_ENTROPY_CODING_MODE_CAVLC;
        auto& vui = h.h264VUIParameters;
        vui.videoSignalTypePresentFlag = vui.colourDescriptionPresentFlag = 1;
        vui.videoFullRangeFlag = 0;
        vui.videoFormat = NV_ENC_VUI_VIDEO_FORMAT_UNSPECIFIED;
        vui.colourPrimaries = NV_ENC_VUI_COLOR_PRIMARIES_BT709;
        vui.transferCharacteristics = NV_ENC_VUI_TRANSFER_CHARACTERISTIC_BT709;
        vui.colourMatrix = NV_ENC_VUI_MATRIX_COEFFS_BT709;
        init.encodeConfig = &cfg;
        nv(s.api.nvEncInitializeEncoder(s.handle, &init));
        s.initialized = true;

        NV_ENC_REGISTER_RESOURCE resource{};
        resource.version = NV_ENC_REGISTER_RESOURCE_VER;
        resource.resourceType = NV_ENC_INPUT_RESOURCE_TYPE_DIRECTX;
        resource.resourceToRegister = c.nv12.Get();
        resource.width = width;
        resource.height = height;
        resource.bufferFormat = NV_ENC_BUFFER_FORMAT_NV12;
        resource.bufferUsage = NV_ENC_INPUT_IMAGE;
        nv(s.api.nvEncRegisterResource(s.handle, &resource));
        s.registered = resource.registeredResource;
        NV_ENC_CREATE_BITSTREAM_BUFFER buffer{};
        buffer.version = NV_ENC_CREATE_BITSTREAM_BUFFER_VER;
        nv(s.api.nvEncCreateBitstreamBuffer(s.handle, &buffer));
        s.output = buffer.bitstreamBuffer;
    }

    template<class Sink> void encode(uint64_t timestamp, bool requestIdr, Sink&& consume) {
        NV_ENC_MAP_INPUT_RESOURCE map{};
        map.version = NV_ENC_MAP_INPUT_RESOURCE_VER;
        map.registeredResource = s.registered;
        nv(s.api.nvEncMapInputResource(s.handle, &map));
        struct Mapping {
            Session& owner;
            NV_ENC_INPUT_PTR ptr;
            ~Mapping() { owner.api.nvEncUnmapInputResource(owner.handle, ptr); }
        } mapped{s, map.mappedResource};
        NV_ENC_PIC_PARAMS pic{};
        pic.version = NV_ENC_PIC_PARAMS_VER;
        pic.inputWidth = width;
        pic.inputHeight = height;
        pic.frameIdx = index++;
        pic.inputTimeStamp = timestamp;
        pic.inputBuffer = map.mappedResource;
        pic.bufferFmt = map.mappedBufferFmt;
        pic.pictureStruct = NV_ENC_PIC_STRUCT_FRAME;
        pic.outputBitstream = s.output;
        if (!pic.frameIdx || requestIdr)
            pic.encodePicFlags = NV_ENC_PIC_FLAG_FORCEIDR | NV_ENC_PIC_FLAG_OUTPUT_SPSPPS;
        nv(s.api.nvEncEncodePicture(s.handle, &pic));
        NV_ENC_LOCK_BITSTREAM lock{};
        lock.version = NV_ENC_LOCK_BITSTREAM_VER;
        lock.outputBitstream = s.output;
        nv(s.api.nvEncLockBitstream(s.handle, &lock));
        struct Bitstream {
            Session& owner;
            ~Bitstream() { owner.api.nvEncUnlockBitstream(owner.handle, owner.output); }
        } locked{s};
        consume(std::span(static_cast<const uint8_t*>(lock.bitstreamBufferPtr), lock.bitstreamSizeInBytes),
                lock.pictureType == NV_ENC_PIC_TYPE_IDR);
    }
};
}
