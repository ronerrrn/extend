#include "contracts.hpp"
#include <iostream>
using namespace media;
#define CHECK(test) do { if (!(test)) { std::cerr << "check failed at " << __LINE__ << '\n'; return 1; } } while (false)

int main() {
    Screen p{L"physical", L"HP", false,true,true, 0,0,1920,1080,0,144};
    Screen v{L"virtual", L"#MTT1337#A", true,false,true, 1920,0,1920,1080,0,60};
    CHECK(select({p,v}) == v);
    CHECK(!select({p}) && !select({v}) && !select({p,v,v}));
    auto bad = v; bad.active = false;
    CHECK(!select({p,bad}));
    bad = v; bad.primary = true;
    CHECK(!select({p,bad}));
    bad = v; bad.x = 0;
    CHECK(!select({p,bad}));
    bad = v; bad.monitor = L"unrelated";
    CHECK(!select({p,bad}));
    bad = v; bad.width = 1919;
    CHECK(!select({p,bad}));
    Identity id;
    CHECK(id.accept(v));
    std::swap(v.width, v.height); v.orientation = 1;
    CHECK(select({p,v}) == v && id.accept(v));
    v.monitor += L"B";
    CHECK(!id.accept(v));
    using namespace std::chrono_literals;
    Recovery budget;
    Time t{};
    CHECK(budget.retry(t) && budget.retry(t + 7900ms) && !budget.retry(t + 8s));
    budget.frame();
    CHECK(budget.retry(t + 9s));
    CHECK(ticks(t, t + 1s) == 90000 && ticks(t, t + 50ms) == 4500);
    CHECK(ticks(t, t + 50000s) == static_cast<uint32_t>(4500000000ULL));
}
