@echo off
echo ========================================
echo   Deploy Class Monitor to VPS
echo ========================================

cd /d "%~dp0"

echo [1/5] Preparing files...
if exist deploy_temp rmdir /s /q deploy_temp
mkdir deploy_temp
xcopy /E /I backend deploy_temp\backend
xcopy /E /I dashboard deploy_temp\dashboard

echo [2/5] Compressing...
cd deploy_temp
tar -czf ..\class-monitor.tar.gz backend dashboard
cd ..
rmdir /s /q deploy_temp

echo [3/5] Uploading to server...
scp class-monitor.tar.gz root@157.173.115.224:/tmp/

echo [4/5] Setting up on server...
ssh root@157.173.115.224 "mkdir -p /var/www/class-monitor && cd /var/www/class-monitor && tar -xzf /tmp/class-monitor.tar.gz && rm /tmp/class-monitor.tar.gz && cd backend && npm install --production"

echo [5/5] Starting with PM2...
ssh root@157.173.115.224 "cd /var/www/class-monitor/backend && pm2 delete class-monitor 2>/dev/null; PORT=3002 pm2 start server.js --name class-monitor && pm2 save"

del class-monitor.tar.gz

echo ========================================
echo   Deploy Complete!
echo   Backend running on port 3002
echo ========================================
echo.
echo Next: Set up nginx for monitor.gledajlekcije.com
echo Run: ssh root@157.173.115.224
echo.
pause
