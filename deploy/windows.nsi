Unicode true
Name "汇聚星历同步"
OutFile "${EXE}"
RequestExecutionLevel user
SilentInstall silent
AutoCloseWindow true
SetCompressor zlib
VIProductVersion "${VERSION}.0"
VIAddVersionKey /LANG=2052 "ProductName" "汇聚星历同步"
VIAddVersionKey /LANG=2052 "FileDescription" "汇聚星历同步配置与运行"
VIAddVersionKey /LANG=2052 "FileVersion" "${VERSION}"
VIAddVersionKey /LANG=2052 "LegalCopyright" "Ruida"

Section
    InitPluginsDir
    SetOutPath "$PLUGINSDIR\runtime"
    File /r "${RUNTIME}/*"
    SetOutPath "$PLUGINSDIR"
    File "/oname=ephemeris-bridge.jar" "${JAR}"
    ; Wait for the GUI to exit before NSIS removes its temporary runtime.
    ClearErrors
    ExecWait '"$PLUGINSDIR\runtime\bin\javaw.exe" -Dfile.encoding=UTF-8 -jar "$PLUGINSDIR\ephemeris-bridge.jar" gui' $0
    IfErrors launchFailed
    SetErrorLevel $0
    Goto finished
launchFailed:
    MessageBox MB_OK|MB_ICONSTOP "无法启动内置 Java 运行时。请在 64 位 Windows 上运行。"
    SetErrorLevel 1
finished:
    SetOutPath "$TEMP"
SectionEnd
