// Optional, read-only NVIDIA driver counters. No service. EOF on stdin exits.
using System;
using System.Runtime.InteropServices;
using System.Web.Script.Serialization;
[assembly:DefaultDllImportSearchPaths(DllImportSearchPath.System32)]
class Gpu {
    [StructLayout(LayoutKind.Sequential)]
    struct Session {
        public uint id, pid, vgpu, codec, width, height, fps, latencyUs;
    }
    [StructLayout(LayoutKind.Sequential)]
    struct Util { public uint gpu, memory; }
    [DllImport("nvml.dll")] static extern int nvmlInit_v2();
    [DllImport("nvml.dll")] static extern int nvmlShutdown();
    [DllImport("nvml.dll")] static extern int nvmlDeviceGetHandleByIndex_v2(uint i,out IntPtr dev);
    [DllImport("nvml.dll")] static extern int nvmlDeviceGetUtilizationRates(IntPtr dev,out Util usage);
    [DllImport("nvml.dll")] static extern int nvmlDeviceGetEncoderUtilization(IntPtr dev,out uint usage,out uint period);
    [DllImport("nvml.dll")] static extern int nvmlDeviceGetEncoderSessions(IntPtr dev,ref uint n,[Out] Session[] sessions);
    static void Run() {
        if (nvmlInit_v2()!=0) return;
        try {
            IntPtr device;
            if (nvmlDeviceGetHandleByIndex_v2(0,out device)!=0) return;
            var sessions = new Session[64];
            var json = new JavaScriptSerializer();
            string line;
            while ((line=Console.ReadLine())!=null) {
                uint pid, enc, period, count=(uint)sessions.Length;
                if (!uint.TryParse(line,out pid)) break;
                Util usage;
                uint? gpu = nvmlDeviceGetUtilizationRates(device,out usage)==0 ? usage.gpu : (uint?)null;
                uint? busy = nvmlDeviceGetEncoderUtilization(device,out enc,out period)==0 ? enc : (uint?)null;
                bool? active=null;
                double? hwMs=null;
                if (nvmlDeviceGetEncoderSessions(device,ref count,sessions)==0 && count<=sessions.Length) {
                    active=false;
                    for(int i=0;i<count;i++) {
                        if(pid==0 || sessions[i].pid!=pid) continue;
                        active=true;
                        if(sessions[i].latencyUs>0) hwMs=sessions[i].latencyUs/1000.0;
                        break;
                    }
                }
                Console.WriteLine(json.Serialize(new { gpu=gpu, busy=busy, active=active, hwMs=hwMs }));
            }
        } finally { nvmlShutdown(); }
    }
    static void Main() {
        try { Run(); }
        catch (DllNotFoundException) {}
        catch (EntryPointNotFoundException) {}
        catch (BadImageFormatException) {}
        catch (System.IO.IOException) {}
    }
}
