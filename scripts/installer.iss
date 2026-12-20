#ifndef MyAppVersion
  #define MyAppVersion "0.3.0"
#endif

[Setup]
AppId={{7D5B9E24-6A4F-4E91-9A2D-3E8C1F42B610}
AppName=Extend
AppVersion={#MyAppVersion}
AppVerName=Extend {#MyAppVersion}
AppPublisher=Extend
AppPublisherURL=https://github.com/ronerrrn/extend
AppSupportURL=https://github.com/ronerrrn/extend/issues
AppUpdatesURL=https://github.com/ronerrrn/extend/releases
DefaultDirName={autopf}\Extend
DefaultGroupName=Extend
AllowNoIcons=yes
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0.17763
PrivilegesRequired=admin
SetupIconFile=extend.ico
UninstallDisplayIcon={app}\Extend.ico
UninstallDisplayName=Extend {#MyAppVersion}
OutputDir=..\dist
OutputBaseFilename=Extend-Setup
Compression=lzma2/normal
SolidCompression=yes
WizardStyle=modern
CloseApplications=yes
RestartApplications=no
DirExistsWarning=no
DisableProgramGroupPage=yes

[Languages]
Name: "russian"; MessagesFile: "compiler:Languages\Russian.isl"
Name: "english"; MessagesFile: "compiler:Default.isl"

[CustomMessages]
russian.DriverGroup=Компоненты виртуального монитора:
russian.InstallVddTask=Установить подписанный драйвер виртуального дисплея (Virtual Display Driver 25.7.23, требуется интернет)
russian.InstallingVddStatus=Загрузка, проверка подписи и установка Virtual Display Driver 25.7.23...
russian.VddInstallWarning=Extend установлен, но автоматическая установка драйвера виртуального дисплея не завершилась (например, нет доступа к GitHub или действие отменено).%n%nВы можете установить драйвер позже через меню «Пуск» → Extend → «Установить драйвер виртуального дисплея».
russian.VcRedistNotice=В системе не обнаружен Microsoft Visual C++ 2015–2022 Redistributable (x64), который может понадобиться для работы драйвера виртуального дисплея.%n%nЕсли виртуальный монитор не запустится, установите официальный пакет Microsoft:%nhttps://aka.ms/vs/17/release/vc_redist.x64.exe
russian.SoftwareModeShortcut=Extend (программный режим)
russian.InstallDriverShortcut=Установить драйвер виртуального дисплея
russian.UninstallShortcut=Удалить Extend

english.DriverGroup=Virtual display components:
english.InstallVddTask=Install signed Virtual Display Driver 25.7.23 (internet required)
english.InstallingVddStatus=Downloading, verifying signature, and installing Virtual Display Driver 25.7.23...
english.VddInstallWarning=Extend was installed, but automatic Virtual Display Driver installation did not complete (for example, offline environment or cancelled prompt).%n%nYou can install the driver later via Start Menu -> Extend -> Install Virtual Display Driver.
english.VcRedistNotice=Microsoft Visual C++ 2015-2022 Redistributable (x64) was not detected and may be required by Virtual Display Driver.%n%nIf the virtual monitor fails to start, install the official Microsoft package:%nhttps://aka.ms/vs/17/release/vc_redist.x64.exe
english.SoftwareModeShortcut=Extend (Software Mode)
english.InstallDriverShortcut=Install Virtual Display Driver
english.UninstallShortcut=Uninstall Extend

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"
Name: "installvdd"; Description: "{cm:InstallVddTask}"; GroupDescription: "{cm:DriverGroup}"; Check: not IsVddInstalled

[Files]
Source: "..\dist\Extend\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{autoprograms}\Extend\Extend"; Filename: "{app}\Extend.exe"; IconFilename: "{app}\Extend.ico"
Name: "{autoprograms}\Extend\{cm:SoftwareModeShortcut}"; Filename: "{app}\Extend.exe"; Parameters: "--software"; IconFilename: "{app}\Extend.ico"
Name: "{autoprograms}\Extend\{cm:InstallDriverShortcut}"; Filename: "{sys}\WindowsPowerShell\v1.0\powershell.exe"; Parameters: "-NoProfile -ExecutionPolicy Bypass -File ""{app}\scripts\install.ps1"""; IconFilename: "{app}\Extend.ico"
Name: "{autoprograms}\Extend\{cm:UninstallShortcut}"; Filename: "{uninstallexe}"
Name: "{autodesktop}\Extend"; Filename: "{app}\Extend.exe"; IconFilename: "{app}\Extend.ico"; Tasks: desktopicon

[Run]
Filename: "{app}\Extend.exe"; Description: "{cm:LaunchProgram,Extend}"; Flags: nowait postinstall skipifsilent runasoriginaluser

[Code]
var
  VddNeedsReboot: Boolean;

function IsVddInstalled(): Boolean;
var
  SubKeys: TArrayOfString;
  I: Integer;
  HwId: String;
begin
  Result := False;
  if RegGetSubkeyNames(HKLM64, 'SYSTEM\CurrentControlSet\Enum\ROOT\DISPLAY', SubKeys) then
  begin
    for I := 0 to GetArrayLength(SubKeys) - 1 do
    begin
      if RegQueryMultiStringValue(HKLM64, 'SYSTEM\CurrentControlSet\Enum\ROOT\DISPLAY\' + SubKeys[I], 'HardwareID', HwId) then
      begin
        if Pos('root\mttvdd', Lowercase(HwId)) > 0 then
        begin
          Result := True;
          Exit;
        end;
      end;
    end;
  end;
end;

function IsVcRedistInstalled(): Boolean;
var
  Installed: Cardinal;
begin
  Result := RegQueryDWordValue(HKLM64, 'SOFTWARE\Microsoft\VisualStudio\14.0\VC\Runtimes\x64', 'Installed', Installed) and (Installed = 1);
end;

procedure CurStepChanged(CurStep: TSetupStep);
var
  ResultCode: Integer;
begin
  if CurStep = ssPostInstall then
  begin
    if WizardIsTaskSelected('installvdd') then
    begin
      WizardForm.StatusLabel.Caption := CustomMessage('InstallingVddStatus');
      if Exec(
        ExpandConstant('{sys}\WindowsPowerShell\v1.0\powershell.exe'),
        ExpandConstant('-NoProfile -ExecutionPolicy Bypass -File "{app}\scripts\install.ps1" -Unattended'),
        ExpandConstant('{app}'),
        SW_HIDE,
        ewWaitUntilTerminated,
        ResultCode
      ) then
      begin
        if ResultCode = 3010 then
          VddNeedsReboot := True
        else if ResultCode <> 0 then
        begin
          if not WizardSilent then
            MsgBox(CustomMessage('VddInstallWarning'), mbInformation, MB_OK);
        end;
      end
      else
      begin
        if not WizardSilent then
          MsgBox(CustomMessage('VddInstallWarning'), mbInformation, MB_OK);
      end;
    end;

    if (not IsVcRedistInstalled()) and (not WizardSilent) then
      MsgBox(CustomMessage('VcRedistNotice'), mbInformation, MB_OK);
  end;
end;

function NeedRestart(): Boolean;
begin
  Result := VddNeedsReboot;
end;
