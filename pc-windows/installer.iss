; SyncDecK installer (built by GitHub Actions with Inno Setup)
#ifndef Version
  #define Version "0.0.0"
#endif

[Setup]
AppId={{6C1B3B7A-5D0E-4B53-9E0B-5C9A1C7D2A11}
AppName=SyncDecK
AppVersion={#Version}
AppPublisher=Hridoy Saha
AppPublisherURL=https://github.com/sahahridoy95/SyncDecK
DefaultDirName={autopf}\SyncDecK
DefaultGroupName=SyncDecK
UninstallDisplayIcon={app}\SyncDecK.exe
SetupIconFile=core\icon.ico
OutputDir=.
OutputBaseFilename=SyncDecK-Setup
Compression=lzma2
SolidCompression=yes
PrivilegesRequired=lowest
WizardStyle=modern
DisableProgramGroupPage=yes
CloseApplications=yes
ArchitecturesInstallIn64BitMode=x64compatible

[Tasks]
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Shortcuts:"
Name: "startup"; Description: "Start SyncDecK quietly when Windows starts"; GroupDescription: "Options:"

[Files]
Source: "SyncDecK.exe"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{group}\SyncDecK"; Filename: "{app}\SyncDecK.exe"
Name: "{group}\Uninstall SyncDecK"; Filename: "{uninstallexe}"
Name: "{autodesktop}\SyncDecK"; Filename: "{app}\SyncDecK.exe"; Tasks: desktopicon

[Registry]
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; ValueType: string; ValueName: "SyncDecK"; ValueData: """{app}\SyncDecK.exe"" --background"; Flags: uninsdeletevalue; Tasks: startup

[Run]
Filename: "{app}\SyncDecK.exe"; Description: "Open SyncDecK now"; Flags: nowait postinstall skipifsilent

[UninstallRun]
Filename: "{sys}\taskkill.exe"; Parameters: "/f /im SyncDecK.exe"; Flags: runhidden; RunOnceId: "StopSyncDecK"
