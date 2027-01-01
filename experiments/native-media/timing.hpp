#pragma once
#include "contracts.hpp"
#include <windows.h>
#include <thread>

namespace media {
class FrameTimer {
    // CREATE_WAITABLE_TIMER_HIGH_RESOLUTION is available from Windows 10 1803.
    HANDLE timer = CreateWaitableTimerExW(nullptr, nullptr, 2, TIMER_MODIFY_STATE | SYNCHRONIZE);
public:
    FrameTimer() = default;
    FrameTimer(const FrameTimer&) = delete;
    ~FrameTimer() { if (timer) CloseHandle(timer); }
    void waitUntil(Time deadline) {
        auto remaining = deadline - Clock::now();
        if (remaining <= Clock::duration::zero()) return;
        LARGE_INTEGER delay{};
        delay.QuadPart = -std::max<int64_t>(1, std::chrono::duration_cast<std::chrono::nanoseconds>(remaining).count()/100);
        if (!timer || !SetWaitableTimer(timer,&delay,0,nullptr,nullptr,FALSE) ||
            WaitForSingleObject(timer,50) != WAIT_OBJECT_0) std::this_thread::sleep_until(deadline);
    }
};
// The topology check is synchronous. Run it in the sleep budget when the next
// deadline is close to expiry, and still check actual time after a late wakeup.
class DesktopTimer {
    FrameTimer timer;
    DisplayChecks checks;
public:
    template<class Verify>
    void waitUntil(Time deadline, Verify verify) {
        checks.beforeWait(Clock::now(),deadline,verify);
        timer.waitUntil(deadline);
        checks.beforeCapture(Clock::now(),verify);
    }
};
}
