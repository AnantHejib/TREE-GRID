@echo off
setlocal enabledelayedexpansion
title TreeSurveyApp Installer
cls
echo ===================================================
echo      TreeSurveyApp - 1-Click Android Installer
echo ===================================================
echo.

set VERSION=1.3.0
for /f "tokens=2 delims==" %%a in ('findstr /r "versionName.*=" app\build.gradle.kts 2^>nul') do (
    set RAW_VER=%%a
    set RAW_VER=!RAW_VER:"=!
    set RAW_VER=!RAW_VER: =!
    if not "!RAW_VER!"=="" set VERSION=!RAW_VER!
)

echo [TARGET] Installing Version: v!VERSION!
echo.

set ADB="%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"

if exist %ADB% (
    echo [1] Checking for connected USB Android devices...
    %ADB% devices
    echo.
    echo [2] Attempting direct install to phone - v!VERSION!...
    %ADB% install -r TreeSurveyApp.apk
    if %ERRORLEVEL% EQU 0 (
        echo.
        echo ===================================================
        echo [SUCCESS] TreeSurveyApp v!VERSION! installed successfully!
        echo ===================================================
        pause
        exit /b 0
    )
)

echo.
echo ===================================================
echo [HOW TO INSTALL ON YOUR PHONE]:
echo.
echo OPTION A (Via USB Cable):
echo   1. Plug your Android phone into this laptop via USB cable.
echo   2. Enable 'USB Debugging' in Developer Options on your phone.
echo   3. Run this script again!
echo.
echo OPTION B (Direct File Transfer):
echo   1. Copy the file 'TreeSurveyApp.apk' directly to your phone.
echo   2. On your phone, tap 'TreeSurveyApp.apk' in Files / Downloads.
echo   3. Tap 'Install'.
echo ===================================================
pause
