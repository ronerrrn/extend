#include "stats.hpp"
#include <iostream>
using namespace media;
#define CHECK(test) do { if (!(test)) { std::cerr << "check failed at " << __LINE__ << '\n'; return 1; } } while (false)

int main() {
    Screen p{L"physical", L"HP", false,true,true, 0,0,1920,1080,0,144};
    Screen v{L"virtual", L"#MTT1337#A", true,false,true, 1920,0,1920,1080,0,60};
    CHECK(select({p,v}) == v);
    p.monitor.clear(); // physical monitor ID is unnecessary, geometry is still mandatory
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
    for (unsigned level : {31u,32u,40u,41u,42u,50u,51u}) {
        CHECK((limits(level,30)==VideoLimits{30,level<40}));
        CHECK(bitrateMbps(level,5)==5 && bitrateMbps(level,12)==12);
    }
    CHECK(bitrateMbps(31,24)==14 && bitrateMbps(40,24)==20 && bitrateMbps(42,24)==24);
    CHECK((limits(31,60) == VideoLimits{30, true}));
    CHECK((limits(31,120) == VideoLimits{30, true}));
    CHECK((limits(32,60) == VideoLimits{60, true}));
    CHECK((limits(32,120) == VideoLimits{60, true}));
    CHECK((limits(40,60) == VideoLimits{30, false}));
    CHECK((limits(40,120) == VideoLimits{30, false}));
    CHECK((limits(41,60) == VideoLimits{30, false}));
    CHECK((limits(41,120) == VideoLimits{30, false}));
    CHECK((limits(42,60) == VideoLimits{60, false}));
    CHECK((limits(42,120) == VideoLimits{120, true}));
    CHECK((limits(50,60) == VideoLimits{60, false}));
    CHECK((limits(50,120) == VideoLimits{120, true}));
    CHECK((limits(51,60) == VideoLimits{60, false}));
    CHECK((limits(51,120) == VideoLimits{120, false}));
    CHECK((limits(52,60) == VideoLimits{60, false}));
    CHECK((limits(52,120) == VideoLimits{120, false}));
    for (unsigned limit : {30u,60u,120u}) {
        Cadence schedule(limit);
        Time now = t + 2s;
        unsigned n = 0;
        while (now < t+12s) {
            schedule.consumed(now);
            now = schedule.due + 150us;
            ++n;
        }
        CHECK(n==limit*10);
        now += 1s;
        schedule.consumed(now);
        CHECK(schedule.due==now+schedule.period);
    }
    // Topology checks may use spare time before the deadline. They cannot be deferred
    // by a late wakeup or a run of empty acquisitions on a static screen.
    DisplayChecks checks;
    unsigned inspections=0;
    auto verify=[&]{ ++inspections; };
    checks.beforeCapture(t,verify);
    checks.beforeWait(t+225ms,t+242ms,verify);
    CHECK(inspections==1);
    checks.beforeWait(t+232ms,t+249ms,verify);
    checks.beforeCapture(t+250ms,verify);
    CHECK(inspections==2);
    checks.beforeWait(t+475ms,t+478ms,verify);
    CHECK(inspections==2);
    checks.beforeCapture(t+485ms,verify);
    CHECK(inspections==3);
    checks.beforeCapture(t+735ms,verify);
    CHECK(inspections==4);
    try {
        checks.beforeWait(t+980ms,t+990ms,[]{throw 1;});
        CHECK(false);
    } catch (int) {}
    checks.beforeCapture(t+985ms,verify);
    CHECK(inspections==5);

    Refresh refresh;
    CHECK(!refresh.ready(t,true) && refresh.waitMs(t,true)==40);
    CHECK(!refresh.received(t));
    CHECK(!refresh.received(t+16ms));
    CHECK(!refresh.ready(t+100ms,false));
    CHECK(refresh.waitMs(t+115ms+600us,false)==1);
    CHECK(refresh.ready(t+116ms,false));
    refresh.repeated(t+116ms,false);
    CHECK(!refresh.ready(t+315ms,false) && refresh.ready(t+316ms,false));
    refresh.repeated(t+316ms,false);
    CHECK(!refresh.ready(t+1315ms,false) && refresh.ready(t+1316ms,false));
    CHECK(refresh.waitMs(t+800ms,false)==40);
    CHECK(refresh.received(t+1320ms));
    CHECK(refresh.waitMs(t+1320ms,true)==0 && refresh.waitMs(t+1320ms,false)==20);
    refresh.repeated(t+1340ms,true);
    CHECK(!refresh.ready(t+1540ms,false));
    CHECK(refresh.received(t+1800ms));
    CHECK(!refresh.received(t+1890ms) && !refresh.ready(t+1900ms,false));
    refresh = Refresh{};
    CHECK(!refresh.ready(t+10s,true)); // new display epoch
    Stats stats;
    stats.start = t;
    stats.image(t,2,1,1);
    stats.image(t+51ms,4,0,0);
    stats.packet(1000,true,3,1);
    CHECK(stats.report(t+900ms,1920,1080,60,false).empty());
    stats.resume(3.2);
    stats.resume(7.5);
    auto first = stats.report(t+1s,1920,1080,60,false);
    CHECK(first.find(R"("over50":1)") != first.npos && first.find(R"("acquireMs":3)") != first.npos);
    CHECK(first.find(R"("resumes":2)")!=first.npos && first.find(R"("resumeMaxMs":7.5)")!=first.npos);
    auto empty = stats.report(t+2s,1920,1080,60,false);
    CHECK(empty.find("acquireMs") == empty.npos && empty.find("encodeMs") == empty.npos);
    CHECK(empty.find(R"("resumes":0)")!=empty.npos && empty.find("resumeMaxMs")==empty.npos);
    stats.image(t+2s,1,1,0);
    CHECK(stats.intervals.size()==1 && stats.intervals[0]==1949);
    CHECK(ticks(t, t + 1s) == 90000 && ticks(t, t + 50ms) == 4500);
    CHECK(ticks(t, t + 50000s) == static_cast<uint32_t>(4500000000ULL));
}
