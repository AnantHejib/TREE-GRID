@echo off
setlocal
cd /d "%~dp0"

set SKETCH=%1
if "%SKETCH%"=="" set SKETCH=treepod_v3\treepod_v3.ino

set PORT=%2
if "%PORT%"=="" set PORT=COM9

echo ============================================================
echo  Treepod_V3 - Uploading to %PORT%
echo  Sketch: %SKETCH%
echo ============================================================

.\bin\arduino-cli.exe upload -p %PORT% --fqbn "esp32:esp32:esp32s3:CDCOnBoot=cdc,USBMode=hwcdc,PSRAM=opi,FlashSize=16M" "%SKETCH%"

if %ERRORLEVEL% equ 0 (
    echo.
    echo [SUCCESS] Flashing completed!
) else (
    echo.
    echo [ERROR] Flashing failed. Please ensure COM port is not open in another monitor.
)
pause
