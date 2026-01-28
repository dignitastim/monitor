@echo off
echo ========================================
echo    Class Monitor - Windows App Builder
echo ========================================
echo.

REM Check if Python is installed
python --version >nul 2>&1
if errorlevel 1 (
    echo ERROR: Python is not installed or not in PATH
    echo Please install Python from https://python.org
    pause
    exit /b 1
)

echo Installing dependencies...
pip install -r requirements.txt

echo.
echo Building executable...
pyinstaller --onefile --windowed --name "ClassMonitor" --icon=icon.ico app.py 2>nul || pyinstaller --onefile --windowed --name "ClassMonitor" app.py

echo.
echo ========================================
if exist "dist\ClassMonitor.exe" (
    echo SUCCESS! Executable created at:
    echo   dist\ClassMonitor.exe
) else (
    echo Build completed. Check dist folder.
)
echo ========================================
pause
