$ErrorActionPreference = "Stop"

$root = $PSScriptRoot
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
$bt = "$sdk\build-tools\36.0.0"
$androidJar = "$sdk\platforms\android-37.0\android.jar"
$jdk = "C:\Program Files\Java\jdk-21.0.12\bin"
$env:JAVA_HOME = "C:\Program Files\Java\jdk-21.0.12"
$env:PATH = "$jdk;$env:PATH"

$out = "$root\build"
$resZip = "$out\compiled_res.zip"
$gen = "$out\gen"
$classes = "$out\classes"
$dexOut = "$out\dex"
$unalignedApk = "$out\app-unaligned.apk"
$alignedApk = "$out\app-aligned.apk"
$signedApk = "$out\live-voicemail-dialer.apk"
$keystore = "$root\debug.keystore"

if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory -Force -Path $gen, $classes, $dexOut | Out-Null

$probeSrc = Join-Path (Split-Path $root -Parent) "DownlinkProbe.java"
if (Test-Path $probeSrc) {
    Write-Host "0. Building call recording / downlink helper JAR..."
    $probeCls = "$out\probe_cls"
    $probeDex = "$out\probe_dex"
    New-Item -ItemType Directory -Force -Path $probeCls, $probeDex | Out-Null
    & "$jdk\javac.exe" --release 11 -d $probeCls $probeSrc
    if ($LASTEXITCODE -ne 0) { throw "DownlinkProbe javac failed" }
    & "$bt\d8.bat" --min-api 34 --lib $androidJar --output $probeDex "$probeCls\DownlinkProbe.class"
    if ($LASTEXITCODE -ne 0) { throw "DownlinkProbe d8 failed" }
    $rawDir = "$root\res\raw"
    New-Item -ItemType Directory -Force -Path $rawDir | Out-Null
    $probeJar = "$rawDir\poco_pal_downlink.jar"
    & "$jdk\jar.exe" --create --file $probeJar -C $probeDex classes.dex
    if ($LASTEXITCODE -ne 0) { throw "DownlinkProbe jar failed" }
    Copy-Item $probeJar (Join-Path (Split-Path $root -Parent) "poco-pal-downlink.jar") -Force
}

Write-Host "1. Compiling resources with aapt2..."
& "$bt\aapt2.exe" compile --dir "$root\res" -o $resZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "2. Linking APK base & generating R.java..."
& "$bt\aapt2.exe" link `
    --manifest "$root\AndroidManifest.xml" `
    -I $androidJar `
    --java $gen `
    --min-sdk-version 34 `
    --target-sdk-version 37 `
    -o $unalignedApk `
    $resZip
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "3. Compiling Java sources..."
$javaFiles = @(Get-ChildItem -Recurse -Path "$root\src", $gen -Filter *.java | ForEach-Object { $_.FullName })
& "$jdk\javac.exe" --release 11 -classpath $androidJar -d $classes @javaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "4. Dexing classes with d8..."
$classesJar = "$out\classes.jar"
& "$jdk\jar.exe" --create --file $classesJar -C $classes .
if ($LASTEXITCODE -ne 0) { throw "jar packaging failed" }
& "$bt\d8.bat" --min-api 34 --lib $androidJar --output $dexOut $classesJar
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "5. Packaging classes.dex into APK..."
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($unalignedApk, [System.IO.Compression.ZipArchiveMode]::Update)
try {
    Get-ChildItem -Path $dexOut -Filter "*.dex" | ForEach-Object {
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $_.FullName, $_.Name, [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    }
} finally {
    $zip.Dispose()
}

Write-Host "6. Aligning APK..."
& "$bt\zipalign.exe" -f 4 $unalignedApk $alignedApk
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

if (-not (Test-Path $keystore)) {
    Write-Host "7. Generating debug keystore..."
    & "$jdk\keytool.exe" -genkeypair -v -keystore $keystore -alias androiddebugkey `
        -keyalg RSA -keysize 2048 -validity 10000 `
        -storepass android -keypass android `
        -dname "CN=Android Debug,O=Android,C=US" | Out-Null
}

Write-Host "8. Signing APK..."
& "$bt\apksigner.bat" sign --ks $keystore --ks-pass pass:android --key-pass pass:android `
    --out $signedApk $alignedApk
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

$backupDir = Join-Path (Split-Path $root -Parent) "backups"
New-Item -ItemType Directory -Force -Path $backupDir | Out-Null
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$backupApk = Join-Path $backupDir "dialer_$stamp.apk"
Copy-Item $signedApk $backupApk -Force
$oldBackups = Get-ChildItem -Path $backupDir -Filter "*.apk" | Sort-Object Name -Descending | Select-Object -Skip 3
foreach ($old in $oldBackups) {
    Remove-Item $old.FullName -Force
}

Write-Host "SUCCESS: $signedApk (backup kept: $backupApk; retaining last 3 builds in $backupDir)"
