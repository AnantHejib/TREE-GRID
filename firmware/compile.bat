@echo off
setlocal
cd /d "%~dp0"

set SKETCH=%1
if "%SKETCH%"=="" set SKETCH=treepod_v3\treepod_v3.ino

echo ============================================================
echo  Treepod_V3 - Compiling Sketch: %SKETCH%
echo ============================================================

.\bin\arduino-cli.exe compile --fqbn "esp32:esp32:esp32s3:CDCOnBoot=cdc,USBMode=hwcdc,PSRAM=opi,FlashSize=16M" "%SKETCH%"

if %ERRORLEVEL% equ 0 (
    echo.
    echo [SUCCESS] Compilation finished successfully!
) else (
    echo.
    echo [ERROR] Compilation failed.
)
if not "%NO_PAUSE%"=="1" pause
