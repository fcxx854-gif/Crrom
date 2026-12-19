# Run on Windows with Android Studio / Android SDK Platform 34 and Java 17 installed.
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if (-not $env:JAVA_HOME) {
    $studioJbr = Join-Path $env:ProgramFiles 'Android\Android Studio\jbr'
    if (Test-Path (Join-Path $studioJbr 'bin\java.exe')) { $env:JAVA_HOME = $studioJbr }
}
if (-not $env:ANDROID_HOME) {
    if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_HOME = $env:ANDROID_SDK_ROOT }
    else { $env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
}
if (-not (Test-Path (Join-Path $env:ANDROID_HOME 'platforms\android-34\android.jar'))) {
    throw "Install Android SDK Platform 34 in Android Studio > SDK Manager first."
}
if (-not $env:JAVA_HOME) { throw "Set JAVA_HOME to a JDK 17 installation or Android Studio's jbr." }
$cache = Join-Path $env:LOCALAPPDATA 'CarromScopeBuild'
$gradleRoot = Join-Path $cache 'gradle-8.7'
$exe = Join-Path $gradleRoot 'bin\gradle.bat'
if (-not (Test-Path $exe)) {
    New-Item -ItemType Directory -Force $cache | Out-Null
    $archive = Join-Path $cache 'gradle-8.7-bin.zip'
    Write-Host "Fetching Gradle 8.7 from its official distribution server..."
    Invoke-WebRequest -Uri 'https://services.gradle.org/distributions/gradle-8.7-bin.zip' -OutFile $archive
    $shaFile = Join-Path $cache 'gradle-8.7-bin.zip.sha256'
    Invoke-WebRequest -Uri 'https://services.gradle.org/distributions/gradle-8.7-bin.zip.sha256' -OutFile $shaFile
    $expected = ((Get-Content $shaFile -Raw).Trim() -split '\s+')[0].ToLower()
    $actual = (Get-FileHash -Algorithm SHA256 $archive).Hash.ToLower()
    if ($expected -ne $actual) { throw "Gradle archive checksum mismatch." }
    Expand-Archive -Path $archive -DestinationPath $cache -Force
}
& $exe --no-daemon :app:assembleDebug
if ($LASTEXITCODE -ne 0) { throw "Android build failed (exit code $LASTEXITCODE)." }
$apk = Join-Path $PSScriptRoot 'app\build\outputs\apk\debug\app-debug.apk'
if (-not (Test-Path $apk)) { throw "Gradle did not produce an APK." }
Copy-Item $apk (Join-Path $PSScriptRoot 'CarromScope_1.3.0-experimental.apk') -Force
Write-Host "APK built: CarromScope_1.3.0-experimental.apk"
