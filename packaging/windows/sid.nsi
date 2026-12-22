; SID installer for Windows. Built by package-windows.sh with makensis.
Unicode true
ManifestDPIAware true
RequestExecutionLevel admin
!include "MUI2.nsh"
!include "x64.nsh"
!include "LogicLib.nsh"

Name "SID — Parental Control for Windows"
Caption "SID — Parental Control for Windows"
OutFile "..\..\build\windows\SID-Setup-${VERSION}.exe"
InstallDir "$PROGRAMFILES64\SID"
BrandingText "Developed by 2GS Development"
VIProductVersion "${VERSION}.0"
VIAddVersionKey "ProductName" "SID"
VIAddVersionKey "FileDescription" "SID Parental Control installer"
VIAddVersionKey "CompanyName" "2GS Development"
VIAddVersionKey "LegalCopyright" "Developed by 2GS Development"
VIAddVersionKey "FileVersion" "${VERSION}"
VIAddVersionKey "ProductVersion" "${VERSION}"

!define MUI_ICON "..\..\build\windows\installer.ico"
!define MUI_WELCOMEPAGE_TITLE "SID — Parental Control for Windows"
!define MUI_WELCOMEPAGE_TEXT "SID limits or blocks apps and shuts this PC down at the time you set.$\r$\n$\r$\nBefore you start, give each child their own standard account in Settings, under Accounts. Have your phone ready with an authenticator app, such as Google Authenticator.$\r$\n$\r$\nIf SID is already installed, this updates it and keeps your rules."
!define MUI_FINISHPAGE_TITLE "SID is installed"
!define MUI_FINISHPAGE_TEXT "Open SID and scan its code with your phone. Until you do, no limits are on.$\r$\n$\r$\nTo remove SID later, open it, unlock it, and choose Uninstall SID in Settings."
!define MUI_FINISHPAGE_RUN
!define MUI_FINISHPAGE_RUN_TEXT "Open SID"
!define MUI_FINISHPAGE_RUN_FUNCTION OpenSID
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_INSTFILES
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_LANGUAGE "English"

Function .onInit
  ${IfNot} ${RunningX64}
    MessageBox MB_ICONSTOP "SID needs 64-bit Windows 10 or 11." /SD IDOK
    Abort
  ${EndIf}
  SetRegView 64
FunctionEnd

Function OpenSID
  ; Through Explorer, so SID opens as the signed-in person, not as administrator.
  Exec '"$WINDIR\explorer.exe" "$INSTDIR\SID.exe"'
FunctionEnd

Section "SID"
  SetRegView 64
  ; Stop an older SID so its files can be replaced. Rules and the key stay.
  nsExec::Exec 'sc.exe stop SID'
  Sleep 2500
  nsExec::Exec 'taskkill.exe /f /im SID.exe'
  nsExec::Exec 'taskkill.exe /f /im sidd.exe'
  Sleep 500

  SetOutPath "$INSTDIR"
  File "..\..\build\windows\SID.exe"
  File "..\..\build\windows\sidd.exe"
  File "..\..\build\windows\WebView2Loader.dll"

  ; The service: started with Windows, restarted if it ever stops by itself.
  nsExec::Exec 'sc.exe create SID binPath= "\"$INSTDIR\sidd.exe\"" start= auto DisplayName= "SID Parental Control"'
  nsExec::Exec 'sc.exe config SID binPath= "\"$INSTDIR\sidd.exe\"" start= auto'
  nsExec::Exec 'sc.exe description SID "Enforces app limits and shutdown times set in SID."'
  nsExec::Exec 'sc.exe failure SID reset= 0 actions= restart/2000/restart/2000/restart/2000'
  nsExec::Exec 'sc.exe failureflag SID 1'
  ; Keep running in Safe Mode, which a child can start without a password.
  WriteRegStr HKLM "SYSTEM\CurrentControlSet\Control\SafeBoot\Minimal\SID" "" "Service"
  WriteRegStr HKLM "SYSTEM\CurrentControlSet\Control\SafeBoot\Network\SID" "" "Service"

  ; Listed in Installed apps. Removing opens SID, which asks for the parent key.
  WriteRegStr HKLM "SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\SID" "DisplayName" "SID Parental Control"
  WriteRegStr HKLM "SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\SID" "DisplayVersion" "${VERSION}"
  WriteRegStr HKLM "SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\SID" "Publisher" "2GS Development"
  WriteRegStr HKLM "SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\SID" "DisplayIcon" "$INSTDIR\SID.exe"
  WriteRegStr HKLM "SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\SID" "InstallLocation" "$INSTDIR"
  WriteRegStr HKLM "SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\SID" "UninstallString" '"$INSTDIR\SID.exe"'
  WriteRegDWORD HKLM "SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\SID" "NoModify" 1
  WriteRegDWORD HKLM "SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall\SID" "NoRepair" 1

  SetShellVarContext all
  CreateShortCut "$SMPROGRAMS\SID.lnk" "$INSTDIR\SID.exe"

  nsExec::ExecToStack 'sc.exe start SID'
  Pop $0
  Sleep 1500
  nsExec::ExecToStack 'sc.exe query SID'
  Pop $0
  Pop $1
  ${If} $1 == ""
    MessageBox MB_ICONEXCLAMATION "SID's service didn't start. Restart the PC, then open SID." /SD IDOK
  ${EndIf}

  ; The window needs Microsoft Edge WebView2, part of Windows 11.
  ReadRegStr $0 HKLM "SOFTWARE\WOW6432Node\Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}" "pv"
  ${If} $0 == ""
  ${OrIf} $0 == "0.0.0.0"
    MessageBox MB_YESNO|MB_ICONINFORMATION "SID's window needs Microsoft Edge WebView2, which isn't on this PC. Limits work without it, but you need it to set them. Open Microsoft's download page now?" /SD IDNO IDNO +2
    ExecShell "open" "https://developer.microsoft.com/microsoft-edge/webview2/"
  ${EndIf}
SectionEnd
