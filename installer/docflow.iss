; Docflow — Inno Setup script
; Builds a per-user Windows installer from the jpackage app-image.
; Produces Docflow-Setup-<version>.exe.

#ifndef Version
  #define Version "1.0.0"
#endif
; VersionInfo must be a strict Windows VERSIONINFO string (N.N.N or
; N.N.N.N). AppVersion / AppVerName / install dir use the free-form
; `Version` which may include a branch label; VersionInfoVersion is
; always the numeric-only sibling. Defaults to Version when the CI
; doesn't override it (tag releases already pass a numeric string).
#ifndef VersionInfo
  #define VersionInfo Version
#endif
#ifndef AppImageDir
  #define AppImageDir "..\dist\Docflow"
#endif

#define AppName       "Docflow"
#define AppPublisher  "Aryamind Technologies"
#define AppURL        "https://aryamind.ma"
#define AppExeName    "Docflow.exe"

[Setup]
AppId={{E7F2A1E8-4E4F-4E2B-8F3E-DDC0F1A2B3C4}
AppName={#AppName}
AppVersion={#Version}
AppVerName={#AppName} {#Version}
AppPublisher={#AppPublisher}
AppPublisherURL={#AppURL}
AppSupportURL={#AppURL}
VersionInfoCompany={#AppPublisher}
VersionInfoProductName={#AppName}
VersionInfoVersion={#VersionInfo}

; Per-user install — no admin elevation. Omitting
; PrivilegesRequiredOverridesAllowed (not setting it to "none" — that
; is not a valid value in Inno 6.7.1) means no runtime override of
; the privilege requirement, which is what we want.
PrivilegesRequired=lowest
DefaultDirName={autopf}\{#AppName}
DefaultGroupName={#AppName}
DisableProgramGroupPage=yes
DisableDirPage=no
AllowNoIcons=yes

; Locale: French only for now.
ShowLanguageDialog=no

; UI
WizardStyle=modern
WizardResizable=no
UninstallDisplayIcon={app}\{#AppExeName}
LicenseFile={#AppImageDir}\LICENCE.txt

; Output
OutputDir=..\dist
OutputBaseFilename=Docflow-Setup-{#Version}
Compression=lzma2/ultra
SolidCompression=yes

; Windows 10+
MinVersion=10.0

[Languages]
Name: "fr"; MessagesFile: "compiler:Languages\French.isl"

[Tasks]
Name: "desktopicon"; Description: "Créer un raccourci sur le Bureau"; GroupDescription: "Raccourcis :"; Flags: unchecked
Name: "autostart";   Description: "Démarrer Docflow avec Windows";    GroupDescription: "Options :"; Flags: unchecked

[Files]
; Program files (app-image produced by jpackage).
Source: "{#AppImageDir}\*"; DestDir: "{app}"; Flags: recursesubdirs createallsubdirs ignoreversion
Source: "{#AppImageDir}\LICENCE.txt"; DestDir: "{app}"; Flags: ignoreversion
; GUIDE.pdf (optional; shipped if present).
Source: "{#AppImageDir}\GUIDE.pdf"; DestDir: "{app}"; Flags: ignoreversion skipifsourcedoesntexist

[Dirs]
; Per-user data store, backups and output.
Name: "{localappdata}\Docflow\data";    Permissions: users-modify
Name: "{localappdata}\Docflow\logs";    Permissions: users-modify
Name: "{localappdata}\Docflow\output";  Permissions: users-modify
Name: "{localappdata}\Docflow\backups"; Permissions: users-modify

[Icons]
Name: "{autoprograms}\{#AppName}"; Filename: "{app}\{#AppExeName}"
Name: "{autodesktop}\{#AppName}";  Filename: "{app}\{#AppExeName}"; Tasks: desktopicon
Name: "{autoprograms}\Désinstaller {#AppName}"; Filename: "{uninstallexe}"

[Registry]
; "Start with Windows" — written only when the task is selected.
Root: HKCU; Subkey: "Software\Microsoft\Windows\CurrentVersion\Run"; \
    ValueType: string; ValueName: "{#AppName}"; \
    ValueData: """{app}\{#AppExeName}"""; \
    Tasks: autostart; Flags: uninsdeletevalue

[Run]
Filename: "{app}\{#AppExeName}"; Description: "Lancer {#AppName}"; \
    Flags: nowait postinstall skipifsilent

[UninstallRun]
; Give any running engine 5 s to shut down cleanly.
Filename: "{sys}\taskkill.exe"; Parameters: "/IM {#AppExeName} /T /F"; Flags: runhidden; RunOnceId: "KillEngine"

[Code]
var
  LicencePage: TInputFileWizardPage;
  BackupPage:  TInputDirWizardPage;
  KeepDataPage: TOutputMsgMemoWizardPage;
  KeepUserData: Boolean;

procedure InitializeWizard;
begin
  LicencePage := CreateInputFilePage(wpSelectDir,
    'Fichier de licence',
    'Sélectionnez votre fichier licence.json fourni par Aryamind.',
    'Laissez vide pour installer sans licence (Docflow restera en mode lecture seule jusqu''à ce qu''une licence soit déposée dans {localappdata}\Docflow\data\).');
  LicencePage.Add('Fichier de licence :', 'licence.json|*.json', '.json');

  BackupPage := CreateInputDirPage(LicencePage.ID,
    'Dossier des sauvegardes',
    'Docflow sauvegarde automatiquement votre base + vos fichiers chaque jour.',
    'Choisissez où conserver les archives (par défaut : votre dossier Documents).',
    False, 'Documents\Docflow\Sauvegardes');
  BackupPage.Add('');
  BackupPage.Values[0] := ExpandConstant('{userdocs}\Docflow\Sauvegardes');
end;

procedure CurStepChanged(CurStep: TSetupStep);
var
  LicenceSrc, LicenceDst: String;
  BackupDir: String;
  Lines: TArrayOfString;
begin
  if CurStep = ssPostInstall then begin
    LicenceSrc := LicencePage.Values[0];
    LicenceDst := ExpandConstant('{localappdata}\Docflow\data\licence.json');
    if (LicenceSrc <> '') and FileExists(LicenceSrc) then begin
      ForceDirectories(ExpandConstant('{localappdata}\Docflow\data'));
      FileCopy(LicenceSrc, LicenceDst, False);
    end;
    BackupDir := BackupPage.Values[0];
    if BackupDir <> '' then begin
      ForceDirectories(BackupDir);
      SetArrayLength(Lines, 1);
      Lines[0] := 'docflow.backups-dir=' + BackupDir;
      SaveStringsToFile(ExpandConstant('{app}\docflow.properties'), Lines, False);
    end;
  end;
end;

function InitializeUninstall(): Boolean;
begin
  // Under /VERYSILENT or /SILENT, UninstallSilent is True and we must
  // NOT display any MsgBox — unins000.exe hangs forever in CI waiting
  // for input against a dialog nobody can click. Silent mode defaults
  // to keep-data (the safe choice: the next reinstall picks up the
  // same numbering sequences). An operator doing an interactive
  // uninstall still gets the Yes/No dialog.
  if UninstallSilent then begin
    KeepUserData := True;
  end else begin
    KeepUserData := (MsgBox(
      'Conserver vos factures, l''historique et les sauvegardes ?' + #13#10 + #13#10 +
      'Choisir "Oui" laisse %LOCALAPPDATA%\Docflow intact — vous pourrez réinstaller Docflow et retrouver votre numérotation.' + #13#10 +
      'Choisir "Non" supprime définitivement ces données.',
      mbConfirmation, MB_YESNO or MB_DEFBUTTON1) = IDYES);
  end;
  Result := True;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usPostUninstall then begin
    if not KeepUserData then begin
      DelTree(ExpandConstant('{localappdata}\Docflow'), True, True, True);
    end;
  end;
end;
