@echo off
rem =========================================================================
rem 本地签名 Release APK —— 标准 release 签名流程
rem   zipalign -P 16 -f 4  ->  apksigner sign  ->  apksigner verify --print-certs
rem
rem 参数来源（优先级从高到低）：
rem   1. 命令行位置参数 %1~%6
rem   2. 仓库根目录 local.properties 里的 signing.* / sdk.dir
rem   3. 交互式 set /p 提示（只问缺的）
rem
rem local.properties 示例（Gradle 风格转义：冒号写 \: ，反斜杠写双写）：
rem   sdk.dir=xxx
rem   signing.keystore=xxx
rem   signing.alias=localweave
rem   signing.storePassword=xxxx
rem   signing.keyPassword=xxxx
rem   signing.inputApk=...     （可省，默认 assembleRelease 产物）
rem   signing.outputApk=...    （可省，默认 localweave-<versionName>.apk）
rem
rem 用法：
rem   scripts\sign-release.bat                                   :: 全自动读配置
rem   scripts\sign-release.bat ks.jks alias storePwd keyPwd      :: 命令行给齐
rem
rem 注意：本脚本不含任何 del / rd 命令，不会删除任何文件。
rem       密码里若含百分号(%)或双引号(")，请改用命令行参数传入。
rem =========================================================================

setlocal DisableDelayedExpansion
chcp 936 >nul 2>&1

rem 切到仓库根目录（脚本所在目录的上一级），保证相对路径一致
pushd "%~dp0.." || goto :err

set "LP=local.properties"
set "K="
set "V="
set "SDK_DIR="
set "KEYSTORE=%~1"
set "ALIAS=%~2"
set "STORE_PWD=%~3"
set "KEY_PWD=%~4"
set "INPUT_APK=%~5"
set "OUTPUT_APK=%~6"

rem ---------- 1. 读 local.properties ----------
rem 必须用 usebackq，否则 in ("local.properties") 会被当成字符串而不是文件
if exist "%LP%" (
    for /f "usebackq eol=# tokens=1,* delims==" %%A in ("%LP%") do call :readprop "%%A" "%%B"
    echo [INFO] 已读取 %LP%
) else (
    echo [INFO] 未找到 %LP%，改用环境变量/交互输入
)

rem SDK 兜底：local.properties 没写就吃环境变量
if not defined SDK_DIR set "SDK_DIR=%ANDROID_HOME%"
if not defined SDK_DIR set "SDK_DIR=%ANDROID_SDK_ROOT%"
if not defined SDK_DIR (
    echo [ERR] 找不到 Android SDK：local.properties 无 sdk.dir，环境变量也没有。
    goto :err
)

rem ---------- 2. 选 build-tools（优先 35.0.0） ----------
set "BT_DIR="
for %%d in (
    "%SDK_DIR%\build-tools\35.0.0"
    "%SDK_DIR%\build-tools\34.0.0"
    "%SDK_DIR%\build-tools\36.0.0"
    "%SDK_DIR%\build-tools\36.1.0"
) do if exist "%%~d\apksigner.bat" if not defined BT_DIR set "BT_DIR=%%~d"
if not defined BT_DIR (
    echo [ERR] %SDK_DIR%\build-tools 下没有含 apksigner.bat 的版本目录。
    goto :err
)
echo [INFO] Android SDK  = %SDK_DIR%
echo [INFO] Build-Tools  = %BT_DIR%

rem ---------- 3. 固定 JAVA_HOME（apksigner 对宿主 JAVA_HOME 很敏感） ----------
set "JAVAC_PATH="
if not defined JAVA_HOME goto :findjdk
if exist "%JAVA_HOME%\bin\java.exe" goto :jdkok

:findjdk
for /f "delims=" %%i in ('where javac 2^>nul') do if not defined JAVAC_PATH set "JAVAC_PATH=%%i"
if not defined JAVAC_PATH (
    echo [ERR] 找不到 JDK：JAVA_HOME 无效且 PATH 里没有 javac。
    goto :err
)
for %%j in ("%JAVAC_PATH%") do set "JAVA_HOME=%%~dpj.."

:jdkok
if not exist "%JAVA_HOME%\bin\java.exe" (
    echo [ERR] %JAVA_HOME% 下没有 java.exe。
    goto :err
)
echo [INFO] JAVA_HOME    = %JAVA_HOME%
set "PATH=%JAVA_HOME%\bin;%BT_DIR%;%PATH%"

rem ---------- 4. 默认输入 / 输出 ----------
if not defined INPUT_APK set "INPUT_APK=app\build\outputs\apk\release\app-release-unsigned.apk"

set "VN="
set "META=app\build\outputs\apk\release\output-metadata.json"
if exist "%META%" for /f "tokens=2 delims=:" %%v in ('findstr /c:"versionName" "%META%"') do set "VN=%%~v"
if defined VN set "VN=%VN:"=%"
if defined VN set "VN=%VN:,=%"
if defined VN set "VN=%VN: =%"

if not defined OUTPUT_APK (
    if defined VN (
        set "OUTPUT_APK=app\build\outputs\apk\release\localweave-%VN%.apk"
    ) else (
        set "OUTPUT_APK=app\build\outputs\apk\release\localweave-signed.apk"
    )
)

echo.
echo === 签名参数 ===
echo  keystore   = %KEYSTORE%
echo  alias      = %ALIAS%
if defined STORE_PWD (echo  storePwd   = [已读取]) else (echo  storePwd   = [缺])
if defined KEY_PWD   (echo  keyPwd     = [已读取]) else (echo  keyPwd     = [缺])
echo  input apk  = %INPUT_APK%
echo  output apk = %OUTPUT_APK%
echo ================
echo.

rem ---------- 5. 交互式补齐缺失项 ----------
if not defined KEYSTORE  set /p "KEYSTORE=   keystore 路径 (jks) > "
if not defined ALIAS     set /p "ALIAS=       key alias         > "
if not defined STORE_PWD set /p "STORE_PWD=   store 密码        > "
if not defined KEY_PWD   set /p "KEY_PWD=     key 密码          > "

if not defined KEYSTORE goto :badsign
if not defined ALIAS goto :badsign
if not defined STORE_PWD goto :badsign
if not defined KEY_PWD goto :badsign
if not exist "%KEYSTORE%" (
    echo [ERR] keystore 不存在：%KEYSTORE%
    goto :err
)
if not exist "%INPUT_APK%" (
    echo [ERR] 未找到未签名 APK：%INPUT_APK%
    echo        请先执行  .\gradlew.bat assembleRelease
    goto :err
)

rem ---------- 6. 对齐产物目录（build 下，已 gitignore；只写不删） ----------
set "WORKDIR=app\build\intermediates\local-sign"
if not exist "%WORKDIR%" mkdir "%WORKDIR%" >nul 2>&1
set "ALIGNED_APK=%WORKDIR%\aligned.apk"

rem ---------- 7. zipalign（-P 16，16KB 页对齐） ----------
echo [1/3] zipalign -P 16 -f 4
call "%BT_DIR%\zipalign.exe" -P 16 -f 4 "%INPUT_APK%" "%ALIGNED_APK%"
if errorlevel 1 (
    echo [ERR] zipalign 失败
    goto :err
)

rem ---------- 8. apksigner sign（密码走环境变量，不落在命令行） ----------
echo [2/3] apksigner sign -^> "%OUTPUT_APK%"
set "SIGNING_STORE_PASSWORD=%STORE_PWD%"
set "SIGNING_KEY_PASSWORD=%KEY_PWD%"
call "%BT_DIR%\apksigner.bat" sign --ks "%KEYSTORE%" --ks-key-alias "%ALIAS%" --ks-pass env:SIGNING_STORE_PASSWORD --key-pass env:SIGNING_KEY_PASSWORD --v4-signing-enabled false --out "%OUTPUT_APK%" "%ALIGNED_APK%"
set "SIGNING_STORE_PASSWORD="
set "SIGNING_KEY_PASSWORD="
if errorlevel 1 (
    echo [ERR] apksigner sign 失败：通常是密码或 alias 不对。
    goto :err
)

rem ---------- 9. verify + 证书指纹 ----------
echo [3/3] apksigner verify --print-certs
call "%BT_DIR%\apksigner.bat" verify --print-certs "%OUTPUT_APK%"
if errorlevel 1 (
    echo [ERR] apksigner verify 失败
    goto :err
)

echo.
echo [OK] 已生成签名 APK：%OUTPUT_APK%
echo      请妥善保存上面输出的 "SHA-256 digest"（签名证书指纹），用于发布校验。
echo.
echo 文件 SHA-256：
PowerShell -NoProfile -Command "(Get-FileHash -Algorithm SHA256 '%OUTPUT_APK%').Hash"

popd
endlocal
exit /b 0

rem ===================== 子过程：解析 local.properties 一行 =====================
:readprop
set "K=%~1"
set "V=%~2"
rem 还原 Gradle 转义：\\ -> \ ，\: -> :
set "V=%V:\\=\%"
set "V=%V:\:=:%"
if /i "%K%"=="sdk.dir"             if not defined SDK_DIR   set "SDK_DIR=%V%"
if /i "%K%"=="signing.keystore"    if not defined KEYSTORE  set "KEYSTORE=%V%"
if /i "%K%"=="signing.alias"       if not defined ALIAS     set "ALIAS=%V%"
if /i "%K%"=="signing.storePassword" if not defined STORE_PWD set "STORE_PWD=%V%"
if /i "%K%"=="signing.keyPassword"   if not defined KEY_PWD   set "KEY_PWD=%V%"
if /i "%K%"=="signing.inputApk"    if not defined INPUT_APK set "INPUT_APK=%V%"
if /i "%K%"=="signing.outputApk"   if not defined OUTPUT_APK set "OUTPUT_APK=%V%"
goto :eof

:badsign
echo [ERR] 签名参数不完整（keystore / alias / 密码 缺失）。
goto :err

:err
set "STORE_PWD="
set "KEY_PWD="
set "SIGNING_STORE_PASSWORD="
set "SIGNING_KEY_PASSWORD="
popd
endlocal
exit /b 1
