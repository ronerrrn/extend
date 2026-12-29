using System;
using System.Diagnostics;
using System.IO;
using System.Text;
using System.Threading.Tasks;
using System.Web.Script.Serialization;
using System.Windows.Threading;
using Map = System.Collections.Generic.Dictionary<string,object>;

// One child per probe or stream. Only fixed commands go to its stdin.
// Drain the private output off the UI thread, never mirror it to logs.
sealed class Backend {
    readonly Dispatcher ui;
    readonly Action<string,object> message;
    readonly Action<int> finished;
    readonly Process process = new Process();
    public Backend(Dispatcher dispatcher, Action<string,object> receive, Action<int> done) {
        ui=dispatcher; message=receive; finished=done;
    }
    public void Start(string options) {
        string root=Path.Combine(AppDomain.CurrentDomain.BaseDirectory,"runtime");
        var config=new ProcessStartInfo {
            FileName=Path.Combine(root,"node.exe"),WorkingDirectory=root,
            Arguments="experiments/native-media/host.cjs --window "+options,
            CreateNoWindow=true,UseShellExecute=false,RedirectStandardInput=true,
            RedirectStandardOutput=true,RedirectStandardError=true,StandardOutputEncoding=Encoding.UTF8
        };
        config.EnvironmentVariables.Remove("NODE_OPTIONS");
        config.EnvironmentVariables.Remove("NODE_PATH");
        process.StartInfo=config;
        process.ErrorDataReceived+=delegate {};
        try {
            if (!process.Start()) throw new IOException();
            process.BeginErrorReadLine();
            Command("open");
            Task.Run((Action)Read);
        } catch {
            process.Dispose();
            throw;
        }
    }
    public void Command(string line) {
        try {
            process.StandardInput.WriteLine(line);
            process.StandardInput.Flush();
        } catch (IOException) { }
          catch (InvalidOperationException) { }
    }
    void Read() {
        var json=new JavaScriptSerializer {MaxJsonLength=131072, RecursionLimit=6};
        int result=1;
        try {
            string line;
            while ((line=process.StandardOutput.ReadLine())!=null) {
                var obj=json.Deserialize<Map>(line);
                var kind=(string)obj["type"];
                var value=obj["data"];
                ui.BeginInvoke(message,new object[]{kind,value});
            }
            process.WaitForExit();
            result=process.ExitCode;
        } catch {
            Command("stop");
            try { process.StandardInput.Close(); process.WaitForExit(); } catch { }
        } finally {
            process.Dispose();
            ui.BeginInvoke(finished,result);
        }
    }
}
