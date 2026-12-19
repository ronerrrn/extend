# Windows PowerShell 5.1 x64. No change to execution policy or certificate stores.
param([switch]$Install)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$cache = Join-Path $root '.cache'
$zip = Join-Path $cache 'vdd.zip'
$release = 'https://github.com/VirtualDrivers/Virtual-Display-Driver/releases/download/26.12.3/VirtualDisplayDriver-x64.Driver.Only.zip'
$digest = '9238068c6288e05445381e7bfb111d71e1a554d44f5f9293d5156d181c83c066'
if (-not [Environment]::Is64BitProcess) { throw 'Use x64 PowerShell.' }
if (!$Install) {
    New-Item -ItemType Directory -Force $cache | Out-Null
    if (!(Test-Path -LiteralPath $zip)) {
        & "$env:SystemRoot\System32\curl.exe" -fLsS $release -o $zip
        if ($LASTEXITCODE) { throw 'Download failed.' }
    }
}
if ((Get-FileHash -LiteralPath $zip).Hash -ne $digest) { throw 'Unexpected VDD release hash.' }
if (!$Install) {
    $child = Start-Process "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -Verb RunAs -Wait -PassThru -ArgumentList "-NoProfile -File ""$PSCommandPath"" -Install"
    if ($child.ExitCode) { throw "Setup failed ($($child.ExitCode)). Check Windows device installation log (setupapi.dev.log)." }
    return
}

try {
    if (Get-PnpDevice -Class Display -PresentOnly | Where-Object FriendlyName -eq 'Virtual Display Driver') {
        throw 'Virtual Display Driver already present. No changes made.'
    }
    # Extract the pinned release afresh, without using any other files from the checkout.
    $dir = Join-Path $env:TEMP ('Extend-' + [guid]::NewGuid())
    Expand-Archive -LiteralPath $zip -DestinationPath $dir
    $signature = Get-AuthenticodeSignature -LiteralPath (Join-Path $dir 'MttVDD.cat')
    if ($signature.Status -ne 'Valid' -or $signature.SignerCertificate.Thumbprint -ne '3CF8CF26D8BA266C3A483AB7D26D4A818E317D76') {
        throw 'Invalid SignPath Foundation catalog.'
    }
    Add-Type -TypeDefinition @'
using System;
using System.ComponentModel;
using System.Text;
using System.Runtime.InteropServices;
public static class VddSetup {
    [StructLayout(LayoutKind.Sequential)]
    struct Device { public int size; public Guid id; public int devInst; public IntPtr reserved; }
    [DllImport("setupapi.dll", SetLastError=true)]
    static extern IntPtr SetupDiCreateDeviceInfoList(ref Guid id, IntPtr parent);
    [DllImport("setupapi.dll", SetLastError=true, CharSet=CharSet.Unicode)]
    static extern bool SetupDiCreateDeviceInfo(IntPtr list, string name, ref Guid id, string desc, IntPtr parent, int flags, ref Device data);
    [DllImport("setupapi.dll", SetLastError=true, CharSet=CharSet.Unicode)]
    static extern bool SetupDiSetDeviceRegistryProperty(IntPtr list, ref Device data, int prop, byte[] bytes, int size);
    [DllImport("setupapi.dll", SetLastError=true)]
    static extern bool SetupDiCallClassInstaller(int function, IntPtr list, ref Device data);
    [DllImport("setupapi.dll")]
    static extern bool SetupDiDestroyDeviceInfoList(IntPtr list);
    [DllImport("newdev.dll", SetLastError=true, CharSet=CharSet.Unicode)]
    static extern bool UpdateDriverForPlugAndPlayDevices(IntPtr parent, string hwid, string path, int flags, out bool restart);

    static void Check(bool ok) {
        if (!ok) throw new Win32Exception(Marshal.GetLastWin32Error());
    }
    public static bool Install(string path) {
        var id = new Guid("4d36e968-e325-11ce-bfc1-08002be10318");
        const string hwid = @"Root\MttVDD";
        var data = new Device { size = Marshal.SizeOf(typeof(Device)) };
        var z = IntPtr.Zero;
        var list = SetupDiCreateDeviceInfoList(ref id, z);
        Check(list != new IntPtr(-1));
        try {
            Check(SetupDiCreateDeviceInfo(list, "Display", ref id, null, z, 1, ref data));
            var bytes = Encoding.Unicode.GetBytes(hwid + "\0\0");
            Check(SetupDiSetDeviceRegistryProperty(list, ref data, 1, bytes, bytes.Length));
            Check(SetupDiCallClassInstaller(0x19, list, ref data)); // DIF_REGISTERDEVICE
            bool restart;
            try { Check(UpdateDriverForPlugAndPlayDevices(z, hwid, path, 0, out restart)); }
            catch {
                SetupDiCallClassInstaller(5, list, ref data); // DIF_REMOVE only the new node
                throw;
            }
            return restart;
        } finally { SetupDiDestroyDeviceInfoList(list); }
    }
}
'@
    if ([VddSetup]::Install((Join-Path $dir 'MttVDD.inf'))) {
        Write-Host 'Windows requires a restart.'
        Read-Host 'Enter to close'
    }
} catch {
    Write-Host $_ -ForegroundColor Red
    Read-Host 'Enter to close'
    exit 1
} finally {
    if ($dir -and (Test-Path -LiteralPath $dir)) {
        foreach ($name in 'MttVDD.inf','MttVDD.dll','MttVDD.cat','vdd_settings.xml') {
            Remove-Item -LiteralPath (Join-Path $dir $name) -ErrorAction SilentlyContinue
        }
        [IO.Directory]::Delete($dir)
    }
}
