#include <windows.h>
#include <tlhelp32.h>
#include <psapi.h>
#include <chrono>
#include <iostream>
#include <map>
#include <set>
#include <string>
#include <vector>

// Standalone sampler for either sender. Never record addresses, PIDs, file names or command lines.
struct Handle {
    HANDLE value;
    ~Handle() { if (value && value != INVALID_HANDLE_VALUE) CloseHandle(value); }
};
uint64_t time100ns(FILETIME t) { return (uint64_t(t.dwHighDateTime) << 32) | t.dwLowDateTime; }

struct Sample {
    std::map<DWORD,uint64_t> times;
    uint64_t workingSet{};
    bool complete = true;
    explicit Sample(DWORD root) {
        Handle snapshot{CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS,0)};
        PROCESSENTRY32W p{}; p.dwSize = sizeof(p);
        if (!Process32FirstW(snapshot.value,&p)) { complete=false; return; }
        std::multimap<DWORD,DWORD> children;
        do {
            if (p.th32ProcessID != GetCurrentProcessId())
                children.emplace(p.th32ParentProcessID,p.th32ProcessID);
        } while (Process32NextW(snapshot.value,&p));
        std::vector<DWORD> pending{root};
        std::set<DWORD> seen;
        while (!pending.empty()) {
            auto id = pending.back();
            pending.pop_back();
            if (!seen.insert(id).second) continue;
            auto [begin,end] = children.equal_range(id);
            for (auto i=begin;i!=end;++i) pending.push_back(i->second);
            Handle h{OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION,FALSE,id)};
            FILETIME start,stop,kernel,user;
            PROCESS_MEMORY_COUNTERS mem{};
            if (!h.value || !GetProcessTimes(h.value,&start,&stop,&kernel,&user) ||
                !GetProcessMemoryInfo(h.value,&mem,sizeof(mem))) { complete=false; continue; }
            times[id] = time100ns(kernel) + time100ns(user);
            workingSet += mem.WorkingSetSize;
        }
    }
};

class Nvml {
    HMODULE dll = LoadLibraryExW(L"nvml.dll",nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32);
    void* device{};
    bool initialized{};
    template<class... Args> int call(const char* name, Args... args) {
        if (!dll) return -1;
        auto f = reinterpret_cast<int(*)(Args...)>(GetProcAddress(dll,name));
        return f ? f(args...) : -1;
    }
public:
    Nvml() {
        initialized = call("nvmlInit_v2")==0;
        if (initialized && call("nvmlDeviceGetHandleByIndex_v2",0u,&device)!=0) device=nullptr;
    }
    ~Nvml() {
        if (initialized) call("nvmlShutdown");
        if (dll) FreeLibrary(dll);
    }
    void print() {
        if (!device) return;
        struct { unsigned gpu,memory; } usage{};
        struct { uint64_t total,free,used; } memory{};
        unsigned busy{},period{};
        if (!call("nvmlDeviceGetUtilizationRates",device,&usage)) std::cout << ",\"gpu\":" << usage.gpu;
        if (!call("nvmlDeviceGetEncoderUtilization",device,&busy,&period)) std::cout << ",\"busy\":" << busy;
        if (!call("nvmlDeviceGetMemoryInfo",device,&memory)) std::cout << ",\"vramMiB\":" << memory.used/1048576.;
    }
};
int main(int argc, char** argv) {
    if (argc != 3) return 2;
    const auto pid = strtoul(argv[1],nullptr,10);
    auto seconds = strtoul(argv[2],nullptr,10);
    if (!pid || !seconds || seconds > 28800) return 2;
    Handle root{OpenProcess(SYNCHRONIZE,FALSE,pid)};
    if (!root.value) return 1;
    Nvml nvml;
    using namespace std::chrono;
    auto before = steady_clock::now();
    Sample previous(pid);
    while (seconds-- && WaitForSingleObject(root.value,1000)==WAIT_TIMEOUT) {
        Sample sample(pid);
        auto now = steady_clock::now();
        auto at = duration_cast<milliseconds>(system_clock::now().time_since_epoch()).count();
        std::cout << "{\"at\":" << at << ",\"kind\":\"system\",\"run\":1";
        if (sample.complete) std::cout << ",\"ramMiB\":" << sample.workingSet/1048576.;
        if (sample.complete && previous.complete && sample.times.size()==previous.times.size()) {
            uint64_t sum{};
            bool valid = true;
            for (auto [id,t] : sample.times) {
                if (!previous.times.contains(id) || previous.times[id] > t) {valid=false;break;}
                sum += t - previous.times[id];
            }
            if (valid) std::cout << ",\"cpu\":" << sum * 1e-5 / duration<double>(now-before).count()
                / GetActiveProcessorCount(ALL_PROCESSOR_GROUPS);
        }
        nvml.print();
        std::cout << '}' << std::endl;
        if (!std::cout) break;
        previous = std::move(sample);
        before = now;
    }
}
