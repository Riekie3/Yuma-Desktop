; Yuma Desktop (Rust preview) installer, Inno Setup 6.
; GPL-3.0 License | Contributors: see git history
;
; For this user only: no administrator rights. Its own name, program entry and folder, so it sits
; beside an installed Yuma Desktop and cannot change it. The data folder is never touched: not by
; installing, not by removing. Removing takes away only what installing put there.
;
; Build it with  desktop\rust\tools\package.ps1  (step R8.5), which makes the folder packed here.

#ifndef SourceDir
  #define SourceDir "..\target\package\folder"
#endif
#ifndef OutputDir
  #define OutputDir "..\target\package"
#endif
#define AppVersion "2.0.0"

; ---- The one switch ------------------------------------------------------------------------
; 0: the preview. 1: the final build (real name, and 1.5.0 is removed first). It stays 0 until
; after Gate B, and only the owner or the review turns it on (plan section 11). tools\package.ps1
; reads it too and then builds the program with the feature "final-identity".
#define Final 0

#if Final
  #define AppTitle "Yuma Desktop"
  #define AppGuid "{{B7B1B0C4-3C0E-4B7B-9D0B-4B8A1F2C9E51}"
  #define AppFolder "Yuma Desktop 2"
  #define AppExe "Yuma Desktop.exe"
  #define SetupName "YumaDesktop-" + AppVersion + "-windows-x64"
  ; The upgrade code of 1.5.0's Windows Installer package (desktop/app/build.gradle.kts).
  #define OldUpgradeCode "{{FAAD6DC3-11C0-4AB1-A281-48638413D240}"
#else
  #define AppTitle "Yuma Desktop (Rust preview)"
  #define AppGuid "{{7F3C9A52-1D6E-4E0A-B2C8-5A9E37D4F810}"
  #define AppFolder "Yuma Desktop Rust preview"
  #define AppExe "YumaRust.exe"
  #define SetupName "YumaDesktop-RustPreview-" + AppVersion + "-windows-x64"
#endif

[Setup]
AppId={#AppGuid}
AppName={#AppTitle}
AppVersion={#AppVersion}
AppVerName={#AppTitle} {#AppVersion}
AppPublisher=Rie
AppSupportURL=https://github.com/Riekie3/Yuma-Desktop
PrivilegesRequired=lowest
DefaultDirName={localappdata}\Programs\{#AppFolder}
DisableProgramGroupPage=yes
DisableReadyPage=no
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0.19041
CloseApplications=yes
RestartApplications=no
SetupIconFile=..\..\app\icons\yuma.ico
UninstallDisplayIcon={app}\{#AppExe}
UninstallDisplayName={#AppTitle}
WizardStyle=modern
ShowLanguageDialog=no
OutputDir={#OutputDir}
OutputBaseFilename={#SetupName}
Compression=lzma2/max
SolidCompression=yes
VersionInfoCompany=Rie
VersionInfoDescription={#AppTitle} Setup
VersionInfoVersion={#AppVersion}.0
VersionInfoProductName={#AppTitle}
LicenseFile=..\..\..\LICENSE

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked

[Files]
; The folder of package.ps1 as it is: the program, the brain with its Java (and Java's licences),
; libmpv with its licences and source list, the Visual C++ runtime and the GPL.
Source: "{#SourceDir}\*"; DestDir: "{app}"; Excludes: "YumaRust.exe"; Flags: ignoreversion recursesubdirs createallsubdirs
Source: "{#SourceDir}\YumaRust.exe"; DestDir: "{app}"; DestName: "{#AppExe}"; Flags: ignoreversion

[Icons]
Name: "{autoprograms}\{#AppTitle}"; Filename: "{app}\{#AppExe}"; Comment: "Unofficial music player"
Name: "{autodesktop}\{#AppTitle}"; Filename: "{app}\{#AppExe}"; Tasks: desktopicon

[Run]
Filename: "{app}\{#AppExe}"; Description: "Launch {#AppTitle}"; Flags: nowait postinstall skipifsilent

#if Final
[Code]
// 1.5.0 was installed by Windows Installer. It is found by its upgrade code and removed before the
// new files are put down. Its data folder (%APPDATA%\YumaDesktop) is not part of the package.
function MsiEnumRelatedProducts(UpgradeCode: String; Reserved, Index: Cardinal; ProductCode: String): Cardinal;
  external 'MsiEnumRelatedProductsW@msi.dll stdcall';

function PrepareToInstall(var NeedsRestart: Boolean): String;
var
  Code: String;
  ExitCode: Integer;
  Tries: Integer;
begin
  Result := '';
  for Tries := 1 to 5 do
  begin
    Code := StringOfChar(' ', 39);
    if MsiEnumRelatedProducts(ExpandConstant('{#OldUpgradeCode}'), 0, 0, Code) <> 0 then
      exit;
    SetLength(Code, 38);
    if not Exec(ExpandConstant('{sys}\msiexec.exe'), '/x ' + Code + ' /passive /norestart', '', SW_SHOW,
      ewWaitUntilTerminated, ExitCode) or ((ExitCode <> 0) and (ExitCode <> 3010)) then
    begin
      Result := 'The earlier Yuma Desktop could not be removed. Close it and run Setup again.';
      exit;
    end;
  end;
end;
#endif
