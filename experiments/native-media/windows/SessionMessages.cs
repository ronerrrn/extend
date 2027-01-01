using System;

// Both window hooks receive every message, including pointer-sized data on x64.
static class SessionMessages {
    const int WM_WTSSESSION_CHANGE=0x02B1;
    public static bool RequiresStop(int message, IntPtr wParam) {
        if (message!=WM_WTSSESSION_CHANGE) return false;
        switch (wParam.ToInt64()) {
            case 2: // WTS_CONSOLE_DISCONNECT
            case 4: // WTS_REMOTE_DISCONNECT
            case 6: // WTS_SESSION_LOGOFF
            case 7: // WTS_SESSION_LOCK
                return true;
            default:
                return false;
        }
    }
}
