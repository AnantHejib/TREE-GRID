@echo off
setlocal
cd /d "%~dp0"

set PORT=%1
if "%PORT%"=="" set PORT=COM9

echo ============================================================
echo  Treepod_V3 - Serial Monitor on %PORT% (115200 baud)
echo  Press Ctrl+C to exit monitor
echo ============================================================

.\bin\arduino-cli.exe monitor -p %PORT% --config baudrate=115200
