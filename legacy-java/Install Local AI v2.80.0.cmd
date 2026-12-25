@echo off
setlocal
cd /d "%~dp0"
echo Trinity v2.80.0   -   Optional local Stable Diffusion 1.5
echo This downloads missing files from GitHub and Hugging Face, about 2.2 GB.
echo No administrator access, Python or account required. See TESTING.md for licenses.
choice /M "Install or verify the local renderer"
if errorlevel 2 exit /b 0
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Install-LocalAI.ps1"
if errorlevel 1 (
  echo Setup could not finish. Read the message above, then see TESTING.md.
  pause
  exit /b 1
)
pause
