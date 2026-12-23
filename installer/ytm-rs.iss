; Inno Setup script for Ark (Windows installer).
; Build: cargo build --release, then
;   iscc installer\ytm-rs.iss
; Output: installer\Output\ark-setup-<version>.exe
; ARM64: cargo build --release --target aarch64-pc-windows-msvc, then
;   iscc /DArm64 installer\ytm-rs.iss  ->  ark-setup-<version>-arm64.exe

#define AppName "Ark"
#ifndef AppVersion
  #define AppVersion "1.0.0"
#endif
#define AppExe "ark.exe"
#ifdef Arm64
  #define Arch "arm64"
  #define Suffix "-arm64"
  #define BinDir "..\target\aarch64-pc-windows-msvc\release"
#else
  #define Arch "x64compatible"
  #define Suffix ""
  #define BinDir "..\target\release"
#endif

[Setup]
; Distinct AppId so Ark installs separately from Aeri (ytm-rs).
AppId={{9F3B2A1C-7E4D-4B8A-A219-6C5D0E8F1234}
AppName={#AppName}
AppVersion={#AppVersion}
AppPublisher=Tharun
AppPublisherURL=https://github.com/Tharun-evo/ark
AppSupportURL=https://github.com/Tharun-evo/ark/issues
DefaultDirName={autopf}\{#AppName}
DefaultGroupName={#AppName}
DisableProgramGroupPage=yes
UsePreviousGroup=no
PrivilegesRequired=lowest
PrivilegesRequiredOverridesAllowed=dialog
ArchitecturesAllowed={#Arch}
ArchitecturesInstallIn64BitMode={#Arch}
MinVersion=10.0
OutputBaseFilename=ark-setup-{#AppVersion}{#Suffix}
Compression=lzma2/ultra
SolidCompression=yes
WizardStyle=modern
SetupIconFile=..\assets\icon\icon.ico
WizardImageFile=wizard-large.png
WizardSmallImageFile=wizard-small.png
UninstallDisplayIcon={app}\ark.ico
CloseApplications=yes

#ifdef Arm64
[Messages]
WindowsVersionNotSupported=This is the Ark installer for Windows on ARM PCs, and this PC has an Intel or AMD processor.%n%nDownload ark-setup-{#AppVersion}.exe instead, the one without -arm64 in its name.
#endif

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked

[Files]
Source: "{#BinDir}\{#AppExe}"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\assets\icon\icon.ico"; DestDir: "{app}"; DestName: "ark.ico"; Flags: ignoreversion
Source: "..\README.md"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\LICENSE"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\NOTICE.md"; DestDir: "{app}"; Flags: ignoreversion
Source: "..\assets\icon\variants\*.ico"; DestDir: "{app}\icons"; Flags: ignoreversion

[Icons]
Name: "{group}\{#AppName}"; Filename: "{app}\{#AppExe}"; IconFilename: "{code:ShortcutIcon}"
Name: "{group}\Uninstall {#AppName}"; Filename: "{uninstallexe}"
Name: "{autodesktop}\{#AppName}"; Filename: "{app}\{#AppExe}"; IconFilename: "{code:ShortcutIcon}"; Tasks: desktopicon

[Registry]
; ark:// deep links.
Root: HKA; Subkey: "Software\Classes\ark"; ValueType: string; ValueName: ""; ValueData: "URL:ark Protocol"; Flags: uninsdeletekey
Root: HKA; Subkey: "Software\Classes\ark"; ValueType: string; ValueName: "URL Protocol"; ValueData: ""
Root: HKA; Subkey: "Software\Classes\ark\DefaultIcon"; ValueType: string; ValueName: ""; ValueData: """{app}\{#AppExe}"",0"
Root: HKA; Subkey: "Software\Classes\ark\shell\open\command"; ValueType: string; ValueName: ""; ValueData: """{app}\{#AppExe}"" ""%1"""
; Settings › General › Open when you sign in writes this value; it goes with the app.
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: none; ValueName: "ark"; Flags: uninsdeletevalue dontcreatekey

[UninstallDelete]
; Installers downloaded by the in-app updater.
Type: filesandordirs; Name: "{userappdata}\Ark\data\updates"
Type: files; Name: "{userprograms}\{#AppName}\{#AppName}.lnk"
Type: dirifempty; Name: "{userprograms}\{#AppName}"

[Run]
Filename: "{app}\{#AppExe}"; Description: "{cm:LaunchProgram,{#AppName}}"; Flags: nowait postinstall skipifsilent

[Code]
const
  IconVariants = ',official,smilering,gear,wave,vinyl,lyrics,duet,kawarp,fluent,';

function ShortcutIcon(Param: String): String;
var
  Saved: AnsiString;
  Id, Ico: String;
begin
  Result := ExpandConstant('{app}\ark.ico');
  if not LoadStringFromFile(ExpandConstant('{userappdata}\Ark\data\app_icon'), Saved) then
    Exit;
  Id := Trim(String(Saved));
  if (Id = '') or (Pos(',', Id) > 0) or (Pos(',' + Id + ',', IconVariants) = 0) then
    Exit;
  Ico := ExpandConstant('{app}\icons\') + Id + '.ico';
  if FileExists(Ico) then
    Result := Ico;
end;

procedure RemoveUserScheme(Scheme: String);
var
  Key, Command: String;
begin
  Key := 'Software\Classes\' + Scheme;
  if RegQueryStringValue(HKCU, Key + '\shell\open\command', '', Command)
    and (CompareText(Command, ExpandConstant('"{app}\{#AppExe}" "%1"')) = 0) then
    RegDeleteKeyIncludingSubkeys(HKCU, Key);
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if (CurUninstallStep <> usPostUninstall) or not IsAdminInstallMode then
    Exit;
  RemoveUserScheme('ark');
end;
