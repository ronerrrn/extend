using System;
using System.Linq;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Web.Script.Serialization;
using System.Threading;

class Display {
    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    struct Device {
        public int size;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst=32)] public string name;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst=128)] public string label;
        public int flags;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst=128)] public string id;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst=128)] public string key;
    }

    // DEVMODEW, display arm of the union. Unused printer fields stay zero.
    [StructLayout(LayoutKind.Explicit, Size=220)]
    struct Mode {
        [FieldOffset(68)] public short size;
        [FieldOffset(72)] public int fields;
        [FieldOffset(76)] public int x;
        [FieldOffset(80)] public int y;
        [FieldOffset(84)] public int orientation;
        [FieldOffset(168)] public int bpp;
        [FieldOffset(172)] public int width;
        [FieldOffset(176)] public int height;
        [FieldOffset(184)] public int hz;
    }
    [DllImport("user32.dll", CharSet=CharSet.Unicode)]
    static extern bool EnumDisplayDevices(string name, int index, ref Device data, int flags);
    [DllImport("user32.dll", CharSet=CharSet.Unicode)]
    static extern bool EnumDisplaySettings(string name, int index, ref Mode mode);
    [DllImport("user32.dll", CharSet=CharSet.Unicode)]
    static extern int ChangeDisplaySettingsEx(string name, ref Mode mode, IntPtr hwnd, int flags, IntPtr param);
    [DllImport("user32.dll")]
    static extern int SetDisplayConfig(int paths, IntPtr pathInfo, int modes, IntPtr modeInfo, int flags);
    [DllImport("user32.dll")]
    static extern int GetDisplayConfigBufferSizes(int flags, out int paths, out int modes);
    [DllImport("user32.dll")]
    static extern int QueryDisplayConfig(int flags, ref int paths, [Out] PathInfo[] pathInfo, ref int modes, [Out] ModeInfo[] modeInfo, IntPtr topology);
    [StructLayout(LayoutKind.Explicit, Size=72)]
    struct PathInfo {
        [FieldOffset(20)] public long targetAdapter;
        [FieldOffset(28)] public uint targetId;
        [FieldOffset(60)] public int available;
    }
    [StructLayout(LayoutKind.Explicit, Size=64)]
    struct ModeInfo { [FieldOffset(0)] public int kind; }
    static int ConnectedCount() {
        int n, m;
        if (GetDisplayConfigBufferSizes(1, out n, out m)!=0) return -1;
        var paths = new PathInfo[n];
        if (QueryDisplayConfig(1, ref n, paths, ref m, new ModeInfo[m], IntPtr.Zero)!=0) return -1;
        return paths.Take(n).Where(p=>p.available!=0).Select(p=>new { p.targetAdapter,p.targetId }).Distinct().Count();
    }

    public string name, label, id, monitor;
    public bool active, primary, vdd;
    public int x, y, width, height, hz, orientation, bpp;
    static List<Display> All() {
        var screens = new List<Display>();
        var dev = new Device { size = Marshal.SizeOf(typeof(Device)) };
        for (int i = 0; EnumDisplayDevices(null, i, ref dev, 0); ++i) {
            var mon = new Device { size = dev.size };
            bool found = EnumDisplayDevices(dev.name, 0, ref mon, 1);
            var mode = new Mode { size = 220 };
            bool active = (dev.flags & 1) != 0 && EnumDisplaySettings(dev.name, -1, ref mode);
            screens.Add(new Display {
                name=dev.name, label=dev.label, id=dev.id, monitor=found ? mon.id : "",
                vdd=dev.label == "Virtual Display Driver" && dev.id.StartsWith(@"Root\MttVDD", StringComparison.OrdinalIgnoreCase),
                primary=(dev.flags & 4) != 0, active=active,
                x=mode.x, y=mode.y, width=mode.width, height=mode.height, hz=mode.hz,
                orientation=mode.orientation, bpp=mode.bpp
            });
        }
        return screens;
    }
    static Display Target(List<Display> screens) {
        var targets = screens.Where(s => s.vdd).ToList();
        if (targets.Count != 1) throw new Exception("Expected exactly one MttVDD adapter, found " + targets.Count);
        var target = targets[0];
        if (!target.monitor.Contains("#MTT1337#") || target.primary || !screens.Any(s => s.active && s.primary && !s.vdd))
            throw new Exception("Keep the physical screen as primary");
        return target;
    }
    static void Set(string[] args) {
        var screens = All();
        var target = Target(screens);
        bool restore = args[0] == "restore";
        bool enable = args[0] == "on" || restore;
        if (restore && !target.active) throw new Exception("VDD no longer active");
        if ((restore || (args[0]=="off" && args.Length==2)) && args[args.Length-1]!=target.monitor)
            throw new Exception("VDD identity changed");
        const int position=0x20, widthFlag=0x80000, heightFlag=0x100000, frequency=0x400000, orientation=0x80;
        var mode = new Mode { size=220, fields=position | widthFlag | heightFlag };
        if (enable) {
            mode.width=int.Parse(args[1]);
            mode.height=int.Parse(args[2]);
            mode.orientation=mode.height > mode.width ? 1 : 0;
            mode.hz=60;
            mode.bpp=32; mode.fields |= orientation | frequency | 0x40000;
            var edge = screens.Where(s=>s.active && !s.vdd).OrderByDescending(s=>s.x+s.width).First();
            mode.x = target.active ? target.x : edge.x+edge.width;
            mode.y = target.active ? target.y : edge.y;
            if (restore || (args.Length == 5 && !target.active)) {
                mode.x=int.Parse(args[3]);
                mode.y=int.Parse(args[4]);
            }
            if (restore) {
                mode.hz=int.Parse(args[5]);
                mode.orientation=int.Parse(args[6]);
                mode.bpp=int.Parse(args[7]);
            }
        } else if (!target.active) return;

        // Win10 may reject attaching an indirect adapter via DEVMODE (-1).
        // Only request system-wide Extend for exactly one physical + one known VDD.
        if (enable && !target.active) {
            if (ConnectedCount()!=2 || screens.Count(s=>s.active)!=1 || !target.monitor.Contains("#MTT1337#"))
                throw new Exception("Select Extend in Windows display settings first");
            int extend = SetDisplayConfig(0,IntPtr.Zero,0,IntPtr.Zero,0x80 | 4);
            if (extend != 0) throw new Exception("SetDisplayConfig: " + extend);
            Thread.Sleep(400);
            target = Target(All());
            if (!target.active) throw new Exception("Failed to extend desktop");
            if (args.Length != 5) { mode.x=target.x; mode.y=target.y; }
        }
        int rc = ChangeDisplaySettingsEx(target.name, ref mode, IntPtr.Zero, 1, IntPtr.Zero);
        if (rc != 0) throw new Exception("ChangeDisplaySettingsEx returned " + rc);
        for (int i=0; i<25; ++i) {
            Thread.Sleep(120);
            var now = Target(All());
            if (now.active == enable && (!enable || (now.width==mode.width && now.height==mode.height))) return;
        }
        throw new Exception("Windows did not apply display mode");
    }
    static int Main(string[] args) {
        try {
            if (args.Length > 0) {
                if ((args[0]=="on" && (args.Length == 3 || args.Length == 5)) ||
                    (args[0]=="off" && args.Length<=2) || (args[0]=="restore" && args.Length==9)) Set(args);
                else throw new Exception("Usage: display [on width height [x y] | off]");
            }
            Console.WriteLine(new JavaScriptSerializer().Serialize(All()));
            return 0;
        } catch (Exception e) { Console.Error.WriteLine(e.Message); return 1; }
    }
}


