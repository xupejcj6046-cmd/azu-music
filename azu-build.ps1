# 阿梓音樂 一鍵編譯（Windows PowerShell）
# 用法：在專案資料夾執行  .\azu-build.ps1            → 編 release（正式版，用 package.properties 裡的鑰匙簽章）
#                           .\azu-build.ps1 -Debug     → 編 debug（測試版，套件名多 .debug，可跟正式版並存）
# 為什麼要這樣繞：安卓編譯工具不接受中文路徑 → 用 subst 把專案資料夾掛成 M:\ 再編
# 第一次編譯會由 Gradle 從 Google 官方 SDK 自動下載 NDK 和 CMake 3.22.1（hificore 的 C++ 音訊程式要用）
param([switch]$Debug)
$ErrorActionPreference = 'Stop'

$jdk = Get-ChildItem 'C:\Program Files\Eclipse Adoptium' -Directory -Filter 'jdk-21*' | Select-Object -First 1
if (-not $jdk) { throw '找不到 Temurin JDK 21' }
$env:JAVA_HOME = $jdk.FullName
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk'

$root = $PSScriptRoot
if (-not (Test-Path 'M:\gradlew.bat')) { subst M: $root }
if (-not (Test-Path 'M:\azu-build.ps1')) { throw 'M: 已經被別的東西佔用，請改用其他磁碟代號' }

# Gradle 會把警告寫到 stderr，PowerShell 5.1 會誤當成錯誤，所以下面只看結束代碼
$ErrorActionPreference = 'Continue'
Push-Location 'M:\'
try {
    $task = if ($Debug) { ':app:assembleDebug' } else { ':app:assembleRelease' }
    $kind = if ($Debug) { 'debug' } else { 'release' }
    & .\gradlew.bat $task --no-daemon
    if ($LASTEXITCODE -ne 0) { throw '阿梓音樂編譯失敗' }
    Get-ChildItem "M:\app\build\outputs\apk\$kind\*.apk" | Select-Object Name, Length, LastWriteTime
} finally {
    Pop-Location
}
