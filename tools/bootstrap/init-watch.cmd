@echo off
setlocal
chcp 65001 >nul
cd /d "%~dp0"

if not exist "r.sh" (
  echo [错误] 找不到同目录下的 r.sh
  pause
  exit /b 1
)

where adb >nul 2>nul
if errorlevel 1 (
  echo [错误] 未找到 adb，请先安装 Android Platform Tools 并加入 PATH
  pause
  exit /b 1
)

echo 正在检查手表固件...
for /f "usebackq delims=" %%i in (`adb shell getprop ro.product.model`) do set MODEL=%%i
for /f "usebackq delims=" %%i in (`adb shell getprop ro.build.display.id`) do set DISPLAY_ID=%%i
if not "%MODEL%"=="OWW211" (
  echo [错误] 机型不匹配：%MODEL%（仅支持 OWW211）
  pause
  exit /b 1
)
if not "%DISPLAY_ID%"=="OWW211_11_A.142" (
  echo [错误] 固件版本不匹配：%DISPLAY_ID%（仅支持 OWW211_11_A.142）
  pause
  exit /b 1
)

echo 正在推送首次引导脚本到 /data/local/tmp/r.sh ...
adb push r.sh /data/local/tmp/r.sh
if errorlevel 1 (
  echo [错误] 推送失败
  pause
  exit /b 1
)
adb shell "chmod 755 /data/local/tmp/r.sh"
for /f "usebackq tokens=1" %%h in (`adb shell "sha256sum /data/local/tmp/r.sh"`) do set REMOTE_SHA=%%h
if not "%REMOTE_SHA%"=="e14dd850f0e63ce2ee253ed1b93eda06061b57ce6ad5dca6c74f90395c41a589" (
  echo [错误] 校验不匹配：%REMOTE_SHA%
  pause
  exit /b 1
)

echo.
echo [完成] /data/local/tmp/r.sh 已就绪且重启后永久保留。
echo 接下来请在手表上打开 NextOPPO Watch：
echo   1. 在「资源」页下载或扫描 /sdcard/Download 中的 Magisk-v30.7.apk
echo   2. 回到「启动」页点击「激活 Root」即可。
pause
