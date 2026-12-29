#include "desktop.hpp"
#include <iostream>
int main(int argc, char** argv) try {
    if (argc != 2 || std::string_view(argv[1]) != "--check-display") return 2;
    SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
    media::Identity id;
    auto source = media::findSource(id);
    std::cout << "MttVDD eligible " << source.screen.width << 'x' << source.screen.height << '\n';
    return 0;
} catch (...) {
    std::cerr << "No eligible secondary MttVDD on NVIDIA\n"; return 1;
}
