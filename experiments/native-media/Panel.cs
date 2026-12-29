using System;
using System.Drawing;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows.Forms;

// A local-only view. No browser, web server for the controls, file or clipboard transfer.
sealed class Panel : Form {
    [DllImport("wtsapi32.dll")] static extern bool WTSRegisterSessionNotification(IntPtr hwnd, int flags);
    [DllImport("wtsapi32.dll")] static extern bool WTSUnRegisterSessionNotification(IntPtr hwnd);
    [DllImport("user32.dll")] static extern bool SetProcessDPIAware();
    [DllImport("user32.dll")] static extern bool IsWindowVisible(IntPtr hwnd);
    [DllImport("user32.dll")] static extern bool ShowWindow(IntPtr hwnd, int show);
    readonly Button rotate, reset, finish;
    readonly PictureBox qr = new PictureBox();
    readonly Label state, address, code, sender, viewer, system;
    readonly bool check;
    Label Line(int y, int h, float size, Color color, string text) {
        var label = new Label { Left=24, Top=y, Width=432, Height=h, ForeColor=color, Text=text,
            Font=new Font("Segoe UI",size), TextAlign=ContentAlignment.MiddleCenter };
        Controls.Add(label);
        return label;
    }
    Button ActionButton(int x, string text, Action onClick) {
        var b = new Button { Left=x, Top=557, Width=207, Height=42, Text=text, ForeColor=Color.White,
            BackColor=Color.FromArgb(43,48,55), FlatStyle=FlatStyle.Flat, Font=new Font("Segoe UI",10) };
        b.FlatAppearance.BorderSize=0;
        b.Click += delegate { onClick(); };
        Controls.Add(b);
        return b;
    }
    Panel(bool test) {
        check=test;
        Text="Extend  /  Native media     0.4.0-alpha";
        ClientSize=new Size(480,622);
        StartPosition=FormStartPosition.CenterScreen;
        FormBorderStyle=FormBorderStyle.FixedSingle;
        MaximizeBox=false;
        BackColor=Color.FromArgb(16,19,23);
        var accent=Color.FromArgb(95,226,194);
        Line(12,26,10,accent,"EXTEND     /     NVENC     +     WEBRTC");
        state=Line(39,44,16,Color.White,"Подготовка дисплея");
        qr.SetBounds(99,90,282,282);
        qr.SizeMode=PictureBoxSizeMode.Zoom;
        Controls.Add(qr);
        address=Line(377,28,11,Color.Silver,"");
        code=Line(406,36,14,Color.White,"");
        sender=Line(450,31,10,accent,"");
        viewer=Line(482,30,10,Color.White,"");
        system=Line(513,30,9,Color.Silver,"");
        reset=ActionButton(24,"Новый код",delegate { Console.WriteLine("reset"); });
        finish=ActionButton(249,"Завершить",Close);
        rotate=ActionButton(172,"Повернуть",RequestRotation);
        rotate.Visible=false;
    }
    void RequestRotation() {
        rotate.Enabled=false;
        rotate.Text="Поворот…";
        Console.WriteLine("rotate");
    }
    protected override void OnShown(EventArgs args) {
        base.OnShown(args);
        if (!WTSRegisterSessionNotification(Handle,0)) { Close(); return; }
        // STARTF_USESHOWWINDOW may hide the first ShowWindow call of a piped console child.
        if (!IsWindowVisible(Handle)) ShowWindow(Handle,1);
        if (!IsWindowVisible(Handle)) { Close(); return; }
        Console.WriteLine("ready");
        if (check) {
            UpdateLine("Olandscape");
            if (!rotate.Visible || !rotate.Enabled || rotate.Text!="В книжный") Environment.ExitCode=4;
            UpdateLine("Oportrait");
            if (rotate.Text!="В альбомный" || rotate.Right>=finish.Left) Environment.ExitCode=4;
            Close(); return;
        }
        var reader=new Thread(Read) { IsBackground=true };
        reader.Start();
    }
    void Read() {
        try {
            for (;;) {
                string text=Console.ReadLine();
                if (text==null || text.Length>100000) break;
                Invoke(new Action<string>(UpdateLine),text);
            }
        } catch { }
        try { BeginInvoke(new Action(Close)); } catch { }
    }
    void UpdateLine(string line) {
        if (line.Length<1) return;
        var text=line.Substring(1);
        switch (line[0]) {
            case 'S':
                if (qr.Image!=null) { var old=qr.Image; qr.Image=null; old.Dispose(); }
                code.Text=address.Text=sender.Text=viewer.Text=system.Text="";
                state.Text=text;
                break;
            case 'Q':
                using (var stream=new MemoryStream(Convert.FromBase64String(text)))
                using (var image=Image.FromStream(stream)) qr.Image=new Bitmap(image);
                break;
            case 'O':
                reset.Width=rotate.Width=finish.Width=136;
                finish.Left=320;
                rotate.Text=text=="portrait" ? "В альбомный" : "В книжный";
                rotate.Enabled=rotate.Visible=true;
                break;
            case 'A': address.Text=text; break;
            case 'K': code.Text=text; break;
            case 'T': sender.Text=text; break;
            case 'V': viewer.Text=text; break;
            case 'M': system.Text=text; break;
        }
    }
    protected override void WndProc(ref Message m) {
        if (m.Msg==0x02B1 && (m.WParam.ToInt32()==7 || m.WParam.ToInt32()==2 ||
            m.WParam.ToInt32()==4 || m.WParam.ToInt32()==6)) { Close(); return; }
        base.WndProc(ref m);
    }
    protected override void OnFormClosed(FormClosedEventArgs e) {
        WTSUnRegisterSessionNotification(Handle);
        Console.WriteLine("stop");
        base.OnFormClosed(e);
    }
    [STAThread] static int Main(string[] args) {
        if (!Console.IsInputRedirected || !Console.IsOutputRedirected) return 2;
        Console.InputEncoding=new System.Text.UTF8Encoding(false);
        SetProcessDPIAware();
        Application.EnableVisualStyles();
        bool created;
        using (var mutex=new Mutex(true,@"Local\ExtendNativeAlphaPanel",out created)) {
            if (!created) return 3;
            Application.Run(new Panel(args.Length==1 && args[0]=="--check"));
        }
        return Environment.ExitCode;
    }
}
