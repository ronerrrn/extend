#pragma once
#include <windows.h>
#include <string>
#include <stdexcept>

namespace media {
// Private inherited pipes. Never write session material to a console, file or diagnostics log.
class Pipe {
    HANDLE in = GetStdHandle(STD_INPUT_HANDLE), out = GetStdHandle(STD_OUTPUT_HANDLE);
    void transfer(void* data, DWORD count, bool write) const {
        auto p = static_cast<char*>(data);
        while (count) {
            DWORD done{};
            if (!(write ? WriteFile(out,p,count,&done,nullptr) : ReadFile(in,p,count,&done,nullptr)) || !done)
                throw std::runtime_error("pipe");
            p += done;
            count -= done;
        }
    }
public:
    Pipe() {
        if (GetFileType(in) != FILE_TYPE_PIPE || GetFileType(out) != FILE_TYPE_PIPE)
            throw std::runtime_error("ipc-only");
    }
    bool alive() const {
        DWORD available{};
        return PeekNamedPipe(in,nullptr,0,nullptr,&available,nullptr) && available == 0;
    }
    void send(std::string payload) const {
        if (payload.size() > 64000) throw std::runtime_error("size");
        DWORD length = static_cast<DWORD>(payload.size());
        transfer(&length,sizeof(length),true);
        transfer(payload.data(),length,true);
    }
    std::string read() const {
        DWORD length{};
        transfer(&length,sizeof(length),false);
        if (!length || length > 64000) throw std::runtime_error("size");
        std::string payload(length,'\0');
        transfer(payload.data(),length,false);
        if (payload.find('\0') != payload.npos) throw std::runtime_error("nul");
        return payload;
    }
};
}
