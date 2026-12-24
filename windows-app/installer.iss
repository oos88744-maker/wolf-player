#ifndef AppVer
  #define AppVer "1"
#endif

[Setup]
AppId={{B6E1C5A2-7F3D-4A8B-9E21-3C5D7A9F1B24}
AppName=OS Player
AppVersion={#AppVer}
AppPublisher=OS
DefaultDirName={localappdata}\OS Player
DisableDirPage=yes
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
OutputDir=Output
OutputBaseFilename=OSPlayer-Setup
Compression=lzma2
SolidCompression=yes
CloseApplications=force
UninstallDisplayIcon={app}\os_player.exe
UninstallDisplayName=OS Player

[Files]
Source: "build\windows\x64\runner\Release\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs

[Icons]
Name: "{userdesktop}\OS Player"; Filename: "{app}\os_player.exe"
Name: "{userprograms}\OS Player"; Filename: "{app}\os_player.exe"

[Run]
Filename: "{app}\os_player.exe"; Description: "Run OS Player"; Flags: nowait postinstall
