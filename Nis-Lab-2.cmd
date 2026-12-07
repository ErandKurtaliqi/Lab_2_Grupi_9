@echo off
setlocal
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0run.ps1" -ClassicDemo
set "lab_exit=%ERRORLEVEL%"
echo.
if not "%lab_exit%"=="0" echo Ekzekutimi deshtoi. Kontrolloni mesazhin me lart.
pause
exit /b %lab_exit%
