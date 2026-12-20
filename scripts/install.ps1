# Windows PowerShell 5.1 x64. No change to execution policy or certificate stores.
param([switch]$Install, [switch]$Unattended, [string]$ArchivePath)
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
# Despite the archive name, the INF targets NTamd64.
$release = 'https://github.com/VirtualDrivers/Virtual-Display-Driver/releases/download/25.7.23/VirtualDisplayDriver-x86.Driver.Only.zip'
$digest = 'e24210692b442b39af763536330ce78b423f19342b7a7792c26de3944e418b3a'
if (-not [Environment]::Is64BitProcess) { throw 'Use x64 PowerShell.' }

$cleanupZip = $false
if ($Unattended) {
    if ((Get-PnpDevice -Class Display -PresentOnly -ErrorAction SilentlyContinue | Where-Object FriendlyName -eq 'Virtual Display Driver') -or (Test-Path -LiteralPath 'C:\VirtualDisplayDriver')) {
        Write-Host 'Virtual Display Driver is already installed. Skipping.'
        exit 0
    }
    $zip = Join-Path $env:TEMP ('Extend-vdd-' + [guid]::NewGuid() + '.zip')
    $cleanupZip = $true
    & "$env:SystemRoot\System32\curl.exe" -fLsS $release -o $zip
    if ($LASTEXITCODE) { throw 'Download failed.' }
    $Install = $true
} else {
    if ($ArchivePath) {
        $zip = $ArchivePath
    } else {
        $cache = Join-Path $root '.cache'
        try {
            New-Item -ItemType Directory -Force $cache -ErrorAction Stop | Out-Null
            $probe = Join-Path $cache '.write-test'
            [IO.File]::WriteAllText($probe, '')
            Remove-Item -LiteralPath $probe -ErrorAction SilentlyContinue
        } catch {
            $cache = Join-Path $env:LOCALAPPDATA 'Extend\cache'
            New-Item -ItemType Directory -Force $cache | Out-Null
        }
        $zip = Join-Path $cache 'v25.zip'
    }
    if (!$Install) {
        if (!(Test-Path -LiteralPath $zip)) {
            & "$env:SystemRoot\System32\curl.exe" -fLsS $release -o $zip
            if ($LASTEXITCODE) { throw 'Download failed.' }
        }
    }
}
if ((Get-FileHash -LiteralPath $zip).Hash -ne $digest) {
    if ($cleanupZip -and (Test-Path -LiteralPath $zip)) { Remove-Item -LiteralPath $zip -ErrorAction SilentlyContinue }
    throw 'Unexpected VDD release hash.'
}
if (!$Install) {
    $child = Start-Process "$env:SystemRoot\System32\WindowsPowerShell\v1.0\powershell.exe" -Verb RunAs -Wait -PassThru -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File ""$PSCommandPath"" -Install -ArchivePath ""$zip"""
    if ($child.ExitCode) { throw "Setup failed ($($child.ExitCode)). Check Windows device installation log (setupapi.dev.log)." }
    return
}

try {
    if (Get-PnpDevice -Class Display -PresentOnly | Where-Object FriendlyName -eq 'Virtual Display Driver') {
        if ($Unattended) { Write-Host 'Virtual Display Driver already present. No changes made.'; exit 0 }
        throw 'Virtual Display Driver already present. No changes made.'
    }
    # Extract the pinned release afresh, without using any other files from the checkout.
    $temp = Join-Path $env:TEMP ('Extend-' + [guid]::NewGuid())
    Expand-Archive -LiteralPath $zip -DestinationPath $temp
    $dir = Join-Path $temp 'VirtualDisplayDriver'
    $signature = Get-AuthenticodeSignature -LiteralPath (Join-Path $dir 'MttVDD.cat')
    if ($signature.Status -ne 'Valid' -or $signature.SignerCertificate.Thumbprint -ne '3CF8CF26D8BA266C3A483AB7D26D4A818E317D76') {
        throw 'Invalid SignPath Foundation catalog.'
    }
    $settings = 'C:\VirtualDisplayDriver'
    if (Test-Path -LiteralPath $settings) {
        if ($Unattended) { Write-Host 'Existing driver configuration found. Keeping existing configuration.'; exit 0 }
        throw 'Existing driver configuration found. Refusing to overwrite.'
    }
    $config = [xml](Get-Content -LiteralPath (Join-Path $dir 'vdd_settings.xml') -Raw)
    $config.vdd_settings.resolutions.InnerXml = '<resolution><width>1920</width><height>1080</height><refresh_rate>60</refresh_rate></resolution><resolution><width>1600</width><height>900</height><refresh_rate>60</refresh_rate></resolution><resolution><width>1280</width><height>720</height><refresh_rate>60</refresh_rate></resolution>'
    $config.vdd_settings.global.InnerXml = '<g_refresh_rate>60</g_refresh_rate>'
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
    New-Item -ItemType Directory -Path $settings | Out-Null
    $config.Save("$settings\vdd_settings.xml")
    try { $restart = [VddSetup]::Install((Join-Path $dir 'MttVDD.inf')) }
    catch {
        Remove-Item -LiteralPath "$settings\vdd_settings.xml"
        [IO.Directory]::Delete($settings)
        throw
    }
    if ($restart) {
        if ($Unattended) { exit 3010 }
        Write-Host 'Windows requires a restart.'
        Read-Host 'Enter to close'
    }
} catch {
    Write-Host $_ -ForegroundColor Red
    if (!$Unattended) { Read-Host 'Enter to close' }
    exit 1
} finally {
    if ($dir -and (Test-Path -LiteralPath $dir)) {
        foreach ($name in 'MttVDD.inf','MttVDD.dll','MttVDD.cat','vdd_settings.xml') {
            Remove-Item -LiteralPath (Join-Path $dir $name) -ErrorAction SilentlyContinue
        }
        [IO.Directory]::Delete($dir)
        [IO.Directory]::Delete($temp)
    }
    if ($cleanupZip -and $zip -and (Test-Path -LiteralPath $zip)) {
        Remove-Item -LiteralPath $zip -ErrorAction SilentlyContinue
    }
}
