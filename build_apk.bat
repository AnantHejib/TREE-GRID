@echo off
setlocal enabledelayedexpansion
title TreeSurveyApp APK Builder and Packager
cls
echo ===================================================
echo   TreeSurveyApp - Automated Versioned APK Builder
echo ===================================================
echo.

cd /d "%~dp0"

echo [1/3] Compiling Android APK with Gradle...
call gradlew.bat assembleDebug

if %ERRORLEVEL% NEQ 0 (
    echo.
    echo [ERROR] Gradle build failed! Check logs above.
    pause
    exit /b 1
)

echo.
echo [2/3] Extracting version from app/build.gradle.kts...
set VERSION=1.3.0
for /f "tokens=2 delims==" %%a in ('findstr /r "versionName.*=" app\build.gradle.kts') do (
    set RAW_VER=%%a
    set RAW_VER=!RAW_VER:"=!
    set RAW_VER=!RAW_VER: =!
    if not "!RAW_VER!"=="" set VERSION=!RAW_VER!
)

echo [INFO] Detected App Version: v!VERSION!

echo.
echo [3/3] Packaging versioned APKs...
if exist "app\build\outputs\apk\debug\app-debug.apk" (
    copy /y "app\build\outputs\apk\debug\app-debug.apk" "TreeSurveyApp-v!VERSION!.apk" >nul
    copy /y "app\build\outputs\apk\debug\app-debug.apk" "TreeSurveyApp.apk" >nul
    echo.
    echo ===================================================
    echo [SUCCESS] Created: TreeSurveyApp-v!VERSION!.apk
    echo [SUCCESS] Created: TreeSurveyApp.apk - Latest Pointer
    echo ===================================================
) else (
    echo [ERROR] app-debug.apk not found!
)

echo.
pause
