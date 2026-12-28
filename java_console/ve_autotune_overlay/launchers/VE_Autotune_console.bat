@echo off
rem [tag:ve_autotune_overlay] Starts the stock rusEFI console with the VE Autotune+ tab.
rem Keep this file, ve_autotune_overlay.jar and rusefi_console.jar in the same folder (the bundle's "console" folder).
cd /d "%~dp0"
if exist "%~dp0..\jre\bin\javaw.exe" (
    start "" "%~dp0..\jre\bin\javaw.exe" -jar "%~dp0ve_autotune_overlay.jar" %*
) else if defined JAVA_HOME (
    start "" "%JAVA_HOME%\bin\javaw.exe" -jar "%~dp0ve_autotune_overlay.jar" %*
) else (
    start "" javaw -jar "%~dp0ve_autotune_overlay.jar" %*
)
