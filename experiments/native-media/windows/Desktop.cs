using System;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Threading;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Interop;
using System.Windows.Markup;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Shapes;
using System.Windows.Threading;
using Map = System.Collections.Generic.Dictionary<string,object>;
using Path = System.IO.Path;

[assembly: AssemblyTitle("Extend")]
[assembly: AssemblyProduct("Extend")]
[assembly: AssemblyVersion("0.4.1.0")]

sealed class Desktop {
    [DllImport("wtsapi32.dll")] static extern bool WTSRegisterSessionNotification(IntPtr hwnd,int flags);
    [DllImport("wtsapi32.dll")] static extern bool WTSUnRegisterSessionNotification(IntPtr hwnd);
    [DllImport("dwmapi.dll")] static extern int DwmSetWindowAttribute(IntPtr hwnd,int attr,ref int value,int size);

    readonly Window win;
    readonly Metrics metrics;
    readonly DispatcherTimer timer=new DispatcherTimer();
    readonly int[] sizes={1080,900,720};
    readonly int[] rates={60,30,120};
    readonly int[] qualities={5,12,24};
    readonly bool check;
    readonly string preview;
    readonly ComboBox resolution,fps,quality,network;
    readonly Button start,rotate;
    Backend child;
    bool useCompatibility;
    IntPtr hwnd;
    bool available,probing,started,stopping,closing,live,vertical,failed;
    int width,height,hz;
    long until;
    DateTime lastRx,lastPing;
    string addressLabel="";
    const string Instructions="Подключите телефон к той же сети, что и ПК.";
    static readonly Brush white=new SolidColorBrush(Color.FromRgb(248,248,248));
    static readonly Brush charcoal=new SolidColorBrush(Color.FromRgb(32,32,32));

    T Get<T>(string id) where T:class {
        var item=win.FindName(id) as T;
        if (item==null) throw new InvalidOperationException(id);
        return item;
    }
    void Show(string id,bool visible) { Get<FrameworkElement>(id).Visibility=visible?Visibility.Visible:Visibility.Collapsed; }
    void Text(string id,string text) { Get<TextBlock>(id).Text=text; }
    void Notice(string text) { Text("Message",text);Show("Notice",text.Length>0); }
    void ButtonAction(string id,Action call) { Get<Button>(id).Click+=delegate {call();}; }
    ComboBox Select(string name,string[] choices) {
        var combo=Get<ComboBox>(name);
        foreach (var choice in choices) combo.Items.Add(choice);
        if (choices.Length>0) combo.SelectedIndex=0;
        return combo;
    }
    Desktop(bool test,string output) {
        check=test;preview=output;
        using (var stream=Assembly.GetExecutingAssembly().GetManifestResourceStream("Main.xaml"))
            win=(Window)XamlReader.Load(stream);
        win.Height=Math.Min(win.Height,SystemParameters.WorkArea.Height-20);
        win.Width=Math.Min(win.Width,SystemParameters.WorkArea.Width-20);
        metrics=new Metrics(Get<UniformGrid>("Columns"));
        resolution=Select("Resolution",new[]{"1920 × 1080","1600 × 900","1280 × 720","1080 × 1920","900 × 1600","720 × 1280"});
        fps=Select("Fps",new[]{"60 FPS","30 FPS","120 FPS"});
        quality=Select("Quality",new[]{"Экономное","Стандартное","Высокое"});
        quality.SelectedIndex=1;
        network=Select("Network",new string[0]);
        start=Get<Button>("Start");rotate=Get<Button>("Rotate");
        resolution.SelectionChanged+=delegate { Portrait(resolution.SelectedIndex>=3); };
        network.SelectionChanged+=delegate { Controls(); };
        ButtonAction("Start",()=>{if(child==null) Begin(false);else Stop();});
        ButtonAction("Refresh",()=>Begin(true));
        ButtonAction("Rotate",()=>{
            if(child==null) resolution.SelectedIndex=(resolution.SelectedIndex+3)%6;
            else { rotate.IsEnabled=false; child.Command("rotate"); }
        });
        ButtonAction("Lite",()=>{resolution.SelectedIndex=vertical?5:2;fps.SelectedIndex=1;quality.SelectedIndex=0;});
        ButtonAction("Compat",()=>{
            if(child!=null)return;
            useCompatibility=true;
            win.Close();
        });
        ButtonAction("Reset",Reset);
        ButtonAction("Revoke",Reset);
        ButtonAction("Settings",()=>{
            try { Process.Start(new ProcessStartInfo("ms-settings:display"){UseShellExecute=true}); }
            catch { Notice("Не удалось открыть параметры дисплея Windows."); }
        });
        ButtonAction("Diagnostics",()=>{
            var details=Get<StackPanel>("Details");
            bool open=details.Visibility!=Visibility.Visible;
            Show("Details",open);
            Get<System.Windows.Shapes.Path>("Chevron").RenderTransform=new RotateTransform(open?90:0);
            if(open) win.Dispatcher.BeginInvoke(new Action(()=>details.BringIntoView()),DispatcherPriority.Loaded);
        });
        timer.Interval=TimeSpan.FromSeconds(1);
        timer.Tick+=delegate {Tick();};
        win.SourceInitialized+=delegate {
            hwnd=new WindowInteropHelper(win).Handle;
            HwndSource.FromHwnd(hwnd).AddHook(OnMessage);
            int dark=1;
            DwmSetWindowAttribute(hwnd,20,ref dark,sizeof(int));
            if(!WTSRegisterSessionNotification(hwnd,0)) {
                Notice("Windows не отправляет уведомления о блокировке. Запуск запрещён.");
                Controls();Get<Button>("Refresh").IsEnabled=false;
                if(check) QuitTest(3);
                return;
            }
            timer.Start();
            Begin(true);
        };
        win.Closing+=(s,e)=>{
            if(child!=null) {
                closing=true;e.Cancel=true;
                Stop();
            }
        };
        win.Closed+=delegate {timer.Stop();if(hwnd!=IntPtr.Zero)WTSUnRegisterSessionNotification(hwnd);};
    }
    IntPtr OnMessage(IntPtr handle,int message,IntPtr w,IntPtr l,ref bool handled) {
        if(SessionMessages.RequiresStop(message,w)) Stop();
        return IntPtr.Zero;
    }
    void Tick() {
        var now=DateTime.UtcNow;
        if(until>0) {
            long left=Math.Max(0,(until-DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()+999)/1000);
            Get<Button>("Reset").Content="Новый код    "+(left/60)+":"+(left%60).ToString("00");
            if(left==0) ClearInvite();
        }
        if(live && lastRx!=DateTime.MinValue && (now-lastRx).TotalSeconds>6.5) {
            metrics.Update("rx",new Map());lastRx=DateTime.MinValue;
            Text("Address",addressLabel);
        }
        if(live && (now-lastPing).TotalSeconds>7) {Text("Rtt","—");metrics.Set("rtt","—");}
    }
    void ClearInvite() {
        until=0;
        Get<Image>("Qr").Source=null;
        Text("Url","");Text("Code","");
        Show("Invite",false);
    }
    void Reset() {
        if(child==null || stopping)return;
        ClearInvite();child.Command("reset");
    }
    void Portrait(bool on) {
        vertical=on;
        Text("RotateLabel",on?"В альбомный":"В книжный");
        Get<Rectangle>("RotateTarget").RenderTransform=new RotateTransform(on?90:0);
        Get<Canvas>("Tablet").RenderTransform=new RotateTransform(on?-90:0);
        if(started && width>0) {
            if ((height>width)!=on) {int w=width;width=height;height=w;}
            Text("Display","MttVDD    ·    "+width+" × "+height+"    ·    "+hz+" Гц");
            metrics.Set("source",width+" × "+height);
        }
    }
    void Controls() {
        bool idle=child==null;
        foreach(var c in new Control[]{resolution,fps,quality,network,Get<Button>("Lite"),Get<Button>("Refresh"),
                                       Get<CheckBox>("Follow"),Get<CheckBox>("Record")}) c.IsEnabled=idle;
        Get<Button>("Compat").IsEnabled=idle && File.Exists(CompatibilityPath);
        start.IsEnabled=idle ? available && network.SelectedIndex>=0 : !probing && !stopping;
        rotate.IsEnabled=idle || (started && !stopping);
        Text("Action",stopping?"Остановка…":probing?"Проверка…":idle?"Запустить":started?"Остановить":"Отменить");
        bool active=!idle && !probing;
        start.Background=active?charcoal:white;start.Foreground=active?white:charcoal;
        Get<System.Windows.Shapes.Path>("Symbol").Data=Geometry.Parse(active?"M0,0 H10 V10 H0 Z":"M0,0 L10,6 0,12 Z");
        Get<Ellipse>("Dot").Fill=started?white:Brushes.Transparent;
        Get<Canvas>("Tablet").Opacity=started?1:.63;
    }
    void ClearStats() {
        metrics.Clear();
        foreach(var k in new[]{"Rate","Rtt","Bitrate","Codec"}) Text(k,"—");
        Text("Summary","");lastRx=lastPing=DateTime.MinValue;
    }
    void Home() {
        started=live=stopping=false;
        width=height=0;
        ClearInvite();ClearStats();
        Show("Idle",true);Show("Peer",false);
        Text("Phone","");Text("Address","");
        Text("Title","Второй экран");Text("Detail",Instructions);
        Text("Display","Сеанс остановлен");
        Portrait(resolution.SelectedIndex>=3);
    }
    string Args() {
        IPAddress ip;
        string address=network.SelectedItem as string;
        if (!IPAddress.TryParse(address,out ip) || ip.ToString()!=address ||
            ip.AddressFamily!=System.Net.Sockets.AddressFamily.InterNetwork) throw new InvalidOperationException();
        return "--desktop --ip="+ip+" --size="+sizes[resolution.SelectedIndex%3]+
          " --fps="+rates[fps.SelectedIndex]+" --mbps="+qualities[quality.SelectedIndex]+
          (vertical?" --portrait":"")+(Get<CheckBox>("Follow").IsChecked==true?" --follow-phone":"")+
          (Get<CheckBox>("Record").IsChecked==true?" --record=window":"");
    }
    void Begin(bool scan) {
        if(child!=null || closing)return;
        Notice("");failed=false;
        probing=scan;
        if(scan) { available=false;Text("Display","Проверка дисплея…"); }
        else { Text("File",""); Text("Display","Подготовка дисплея…"); }
        child=new Backend(win.Dispatcher,ReceiveSafe,Ended);
        Controls();
        try {child.Start(scan?"--probe":Args());}
        catch {Ended(1);}
    }
    void Stop() {
        if(child==null || stopping)return;
        stopping=true; live=false;
        ClearInvite(); Show("Peer",false);Show("Idle",true);
        Text("Title","Второй экран");Text("Detail","Восстанавливаем параметры дисплея…");
        child.Command("stop"); Controls();
    }
    void Ended(int code) {
        bool scan=probing;
        child=null;probing=false;
        if(closing) {win.Close();return;}
        if(!scan || code!=0 || stopping)Home();
        if(code!=0 && !failed) Notice("Не удалось запустить компоненты Extend. Проверьте папку runtime и драйверы.");
        Controls();
        if(scan && check) {
            try {if(code!=0 || failed || stopping) throw new IOException();SelfTest();QuitTest(0);}
            catch {QuitTest(4);}
        }
    }
    void ReceiveSafe(string type,object value) {
        if(stopping && type!="error")return;
        try {Receive(type,value);}
        catch(Exception ex) {if(check)Console.Error.WriteLine(type+" "+ex.GetType().Name);failed=true;Notice("Ошибка ответа медиапроцесса.");Stop();}
    }
    void Receive(string type,object value) {
        var row=value as Map;
        switch(type) {
            case "probe":
                var saved=network.SelectedItem as string;
                network.Items.Clear();
                foreach(var ip in (System.Collections.IEnumerable)row["ips"]) network.Items.Add((string)ip);
                if(network.Items.Count!=0) network.SelectedIndex=network.Items.Contains(saved)?network.Items.IndexOf(saved):0;
                bool present=(bool)row["available"],active=(bool)row["active"],recover=(bool)row["recovery"];
                available=present && (!active || recover);
                Text("Display",!present?"Требуется MttVDD":recover?"Требуется восстановление":active?"Монитор активен в Windows":"Монитор отключён");
                if(!present) Notice("Проверьте установку MttVDD и оставьте физический монитор основным.");
                else if(!available) Notice("Виртуальный монитор уже используется. Остановите предыдущий сеанс и обновите список.");
                else if(network.Items.Count==0) Notice("Подключитесь к локальной сети Ethernet или Wi-Fi и обновите список.");
                break;
            case "screen":
                width=Convert.ToInt32(row["width"]);height=Convert.ToInt32(row["height"]);hz=Convert.ToInt32(row["hz"]);
                break;
            case "status":
                var state=(string)row["state"];
                started=true;live=state=="connected";
                ClearInvite();ClearStats();Portrait(vertical);Controls();
                var waiting=state=="waiting";
                if(waiting || live)Notice("");
                Show("Idle",false);Show("Peer",!waiting);
                Text("Phone",live?"Телефон подключён":state=="joining"?"Подключение…":"Переподключение…");
                addressLabel=row.ContainsKey("ip")?(string)row["ip"]:"Ждём устройство";
                Text("Address",addressLabel);
                Text("Title",waiting?"Сканируйте QR-код":live?"Экран подключён":"Второй экран");
                Text("Detail",waiting?"Или откройте адрес в браузере телефона и введите код.":live?"Перетащите окно на второй монитор.":"Откройте Extend на телефоне.");
                if(waiting) until=Convert.ToInt64(row["until"]);
                break;
            case "invite":
                var bitmap=new BitmapImage();
                using(var data=new MemoryStream(Convert.FromBase64String((string)row["qr"]))) {
                    bitmap.BeginInit();bitmap.CacheOption=BitmapCacheOption.OnLoad;bitmap.StreamSource=data;bitmap.EndInit();
                }
                bitmap.Freeze();Get<Image>("Qr").Source=bitmap;
                Text("Url",(string)row["url"]);Text("Code",(string)row["code"]);
                Show("Invite",true);Tick();
                break;
            case "orientation":
                resolution.SelectedIndex=resolution.SelectedIndex%3+((bool)value?3:0);
                Portrait((bool)value);
                rotate.IsEnabled=true;
                break;
            case "recording":
                Text("File","Запись в %APPDATA%\\Extend\\"+(string)value);
                break;
            case "error": failed=true;Notice((string)value);break;
            case "warning": Notice((string)value);break;
            case "ping":
                if(!live)break;
                lastPing=DateTime.UtcNow;
                Text("Rtt",value+" мс");metrics.Set("rtt",value+" мс");break;
            case "tx":
                if(!live)break;
                if(Get<TextBlock>("Message").Text=="Восстановление дисплея…")Notice("");
                Text("Rate",Metrics.N(row,"fps"));Text("Bitrate",Metrics.N(row,"mbps"," Мбит/с",2));
                Text("Codec","H.264 · NVENC");
                Text("Summary",Metrics.Size(row)+"    ·    Лимит "+Metrics.Text(row,"fpsLimit")+" FPS");
                metrics.Update(type,row);break;
            case "rx":
                if(!live)break;
                lastRx=DateTime.UtcNow;
                metrics.Update(type,row);
                Text("Address",addressLabel+"\n"+Metrics.Size(row)+"   ·   "+Metrics.N(row,"shown"," FPS"));
                if(Metrics.Text(row,"hw")=="0" && row.ContainsKey("decodeMs") && Convert.ToDouble(row["decodeMs"])>100)
                    Notice("Программное декодирование занимает более 100 мс. Для следующего запуска попробуйте лёгкий режим.");
                break;
            case "system":
                if(live)metrics.Update(type,row);
                break;
        }
    }

    // Local layout and state checks. No display activation, signaling, real invite or screen capture.
    void SelfTest() {
        // A wide WPARAM on an unrelated message used to throw in the WPF hook.
        bool handled=false;
        var wide=new IntPtr(0x100000007L);
        OnMessage(hwnd,0x8001,wide,IntPtr.Zero,ref handled);
        if(handled || SessionMessages.RequiresStop(0x8001,new IntPtr(7)) ||
           SessionMessages.RequiresStop(0x02B1,wide) || SessionMessages.RequiresStop(0x02B1,new IntPtr(8)))
            throw new InvalidOperationException();
        foreach(int change in new[]{2,4,6,7})
            if(!SessionMessages.RequiresStop(0x02B1,new IntPtr(change))) throw new InvalidOperationException();
        if(network.Items.Count==0) {network.Items.Add("192.0.2.1");network.SelectedIndex=0;}
        if(!String.IsNullOrEmpty(preview)) {
            network.Items.Clear();network.Items.Add("192.0.2.1");network.SelectedIndex=0;
            available=true;Notice("");Text("Display","Монитор отключён");Controls();
            Render(preview);
        }
        resolution.SelectedIndex=1;
        rotate.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        if(resolution.SelectedIndex!=4 || Get<TextBlock>("RotateLabel").Text!="В альбомный")throw new Exception();
        if(!Args().Contains("--portrait") || !Args().Contains("--size=900")) throw new Exception();
        Get<Button>("Lite").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        if(!Args().Contains("--size=720 --fps=30 --mbps=5")) throw new Exception();
        Receive("screen",new Map{{"width",720},{"height",1280},{"hz",60}});
        Receive("status",new Map{{"state","waiting"},{"until",DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()+20000}});
        Receive("invite",new Map{{"qr","R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw=="},{"url",""},{"code",""}});
        if(Get<Image>("Qr").Source==null) throw new Exception();
        Receive("status",new Map{{"state","connected"}});
        if(Get<Image>("Qr").Source!=null || until!=0) throw new Exception();
        Receive("orientation",false);
        if(width!=1280 || height!=720 || resolution.SelectedIndex!=2 || Get<TextBlock>("RotateLabel").Text!="В книжный") throw new Exception();
        Receive("tx",new Map{{"fps",30},{"width",1280},{"height",720},{"fpsLimit",30}});
        Receive("rx",new Map{{"shown",30},{"width",1280},{"height",720}});
        Get<Button>("Diagnostics").RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        if(!live || Get<StackPanel>("Details").Visibility!=Visibility.Visible) throw new Exception();
        if(!String.IsNullOrEmpty(preview)) {
            win.UpdateLayout();
            Get<ScrollViewer>("Page").ScrollToBottom();
            Render(Path.ChangeExtension(preview,"metrics.png"));
        }
        Home();
        if(live || Get<TextBlock>("Rate").Text!="—") throw new Exception();
    }
    void Render(string path) {
        win.UpdateLayout();
        var root=(FrameworkElement)win.Content;
        int w=(int)root.ActualWidth,h=(int)root.ActualHeight;
        var image=new RenderTargetBitmap(w,h,96,96,PixelFormats.Pbgra32);
        image.Render(root);
        var png=new PngBitmapEncoder();png.Frames.Add(BitmapFrame.Create(image));
        using(var stream=File.Create(path))png.Save(stream);
    }
    void QuitTest(int result) {Environment.ExitCode=result;win.Dispatcher.BeginInvoke(new Action(win.Close));}
    static readonly string Root=AppDomain.CurrentDomain.BaseDirectory;
    static readonly string CompatibilityPath=Path.Combine(Root,"Extend-Compatibility.exe");

    static bool EncoderReady() {
        var config=new ProcessStartInfo(Path.Combine(Root,@"runtime\build\native\Release\extend-media.exe"),"--check-encoder") {
            UseShellExecute=false,CreateNoWindow=true,WorkingDirectory=Root
        };
        try {
            using(var probe=Process.Start(config)) {
                if(probe.WaitForExit(6000))return probe.ExitCode==0;
                probe.Kill();
            }
        } catch(System.ComponentModel.Win32Exception) {}
          catch(InvalidOperationException) {}
        return false;
    }

    static int Compatibility(bool software) {
        if(!File.Exists(CompatibilityPath)) {
            MessageBox.Show("Нет компонента совместимости. Переустановите Extend.","Extend");
            return 1;
        }
        var config=new ProcessStartInfo(CompatibilityPath,software?"--software":"") {
            WorkingDirectory=Root,UseShellExecute=false
        };
        config.EnvironmentVariables.Remove("ELECTRON_RUN_AS_NODE");
        config.EnvironmentVariables.Remove("NODE_OPTIONS");
        config.EnvironmentVariables.Remove("NODE_PATH");
        using(var compat=Process.Start(config)) {
            compat.WaitForExit();
            return compat.ExitCode;
        }
    }

    [STAThread] static int Main(string[] args) {
        bool test=args.Length>0 && args[0]=="--check";
        string failure="Ошибка запуска Extend.";
        try {
            bool first;
            using(var mutex=new Mutex(true,@"Local\ExtendDesktop",out first)) {
                if(!first){
                    if(!test)MessageBox.Show("Окно Extend уже открыто.","Extend");
                    return 2;
                }
                bool software=Array.IndexOf(args,"--software")>=0;
                if(!test && (software || Array.IndexOf(args,"--compat")>=0 || !EncoderReady()))
                    return Compatibility(software);
                var app=new Application();
                var desktop=new Desktop(test,test && args.Length==2?args[1]:null);
                if(test) {
                    desktop.win.ShowInTaskbar=false;
                    desktop.win.ShowActivated=false;
                    desktop.win.WindowStartupLocation=WindowStartupLocation.Manual;
                    desktop.win.Left=-10000;desktop.win.Top=-10000;
                }
                failure="Ошибка в окне Extend.";
                app.Run(desktop.win);
                if(desktop.useCompatibility)return Compatibility(false);
                return Environment.ExitCode;
            }
        } catch(Exception e) {
            if(test)Console.Error.WriteLine(e.GetType().Name);
            else MessageBox.Show(failure+"\nТип ошибки — "+e.GetType().Name,"Extend");
            return 1;
        }
    }
}
