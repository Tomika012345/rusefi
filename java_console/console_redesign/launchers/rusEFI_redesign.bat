@echo off
rem [tag:console_redesign] Starts the stock rusEFI console with the redesigned window.
rem Keep this file, rusefi_redesign.jar and rusefi_console.jar in the same folder (the bundle's "console" folder).
cd /d "%~dp0"
if exist "%~dp0..\jre\bin\javaw.exe" (
    start "" "%~dp0..\jre\bin\javaw.exe" -jar "%~dp0rusefi_redesign.jar" %*
) else if defined JAVA_HOME (
    start "" "%JAVA_HOME%\bin\javaw.exe" -jar "%~dp0rusefi_redesign.jar" %*
) else (
    start "" javaw -jar "%~dp0rusefi_redesign.jar" %*
)
