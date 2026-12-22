param(
    [string]$Sdk = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { 'D:\AndroidSDK' })
)

$ErrorActionPreference = 'Stop'
$proj = $PSScriptRoot
$bt = Join-Path $Sdk 'build-tools\34.0.0'
$platform = Join-Path $Sdk 'platforms\android-34\android.jar'
if (-not (Test-Path $bt) -or -not (Test-Path $platform)) {
    throw "找不到 Android SDK 34 的 build-tools/platforms，请设置 ANDROID_HOME 或传入 -Sdk 指向 SDK 根目录（当前：$Sdk）"
}

# 0) 校验签名密钥环境变量（keystore 永不放入源码仓库，也不包含任何默认硬编码口令）
$ks = $env:STUDYWHALE_KS
$ksPass = $env:STUDYWHALE_KS_PASS
$keyPass = if ($env:STUDYWHALE_KEY_PASS) { $env:STUDYWHALE_KEY_PASS } else { $ksPass }
$keyAlias = if ($env:STUDYWHALE_KEY_ALIAS) { $env:STUDYWHALE_KEY_ALIAS } else { 'studywhale-release' }
if (-not $ks -or -not (Test-Path $ks)) {
    throw '缺少签名密钥：请设置环境变量 STUDYWHALE_KS 指向你的私有 keystore.jks（切勿将 keystore 放入仓库）'
}
if (-not $ksPass) {
    throw '缺少签名口令：请设置环境变量 STUDYWHALE_KS_PASS（以及可选的 STUDYWHALE_KEY_PASS / STUDYWHALE_KEY_ALIAS）'
}

$build = Join-Path $proj 'build'
if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Force -Path $build, (Join-Path $build 'gen'), (Join-Path $build 'classes'), (Join-Path $build 'dex'), (Join-Path $proj 'dist') | Out-Null

# 提取当前签名证书 DER 的 SHA-256，在构建期生成 BuildCert.java 供 IntegrityGuard 运行时自检
$keytoolCmd = if (Get-Command keytool -ErrorAction SilentlyContinue) {
    'keytool'
} else {
    Join-Path (Split-Path (Get-Command javac).Source) 'keytool.exe'
}
$certDer = Join-Path $build 'signing-cert.der'
& $keytoolCmd -exportcert -keystore $ks -storepass $ksPass -alias $keyAlias -file $certDer | Out-Null
if ($LASTEXITCODE -ne 0 -or -not (Test-Path $certDer)) {
    throw "无法从 keystore 提取签名证书（请检查口令与别名 STUDYWHALE_KEY_ALIAS=$keyAlias）"
}
$certSha256 = (Get-FileHash -Path $certDer -Algorithm SHA256).Hash.ToLowerInvariant()
Remove-Item $certDer -Force -ErrorAction SilentlyContinue

$genPkgDir = Join-Path $build 'gen\com\whale\studyhelper'
New-Item -ItemType Directory -Force -Path $genPkgDir | Out-Null
$buildCertJava = @"
package com.whale.studyhelper;

/** 构建期由 build.ps1 自动从当前签名证书提取生成，请勿手动提交。 */
final class BuildCert {
    static final String SHA256 = "$certSha256";
    private BuildCert() {}
}
"@
[IO.File]::WriteAllText((Join-Path $genPkgDir 'BuildCert.java'), $buildCertJava, (New-Object Text.UTF8Encoding($false)))
Write-Host ("签名证书指纹已绑定： " + $certSha256.Substring(0, 16) + "...")

# 1) 资源编译 + 链接并生成 R.java
& (Join-Path $bt 'aapt2.exe') compile --dir (Join-Path $proj 'res') -o (Join-Path $build 'res.zip')
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile 失败' }
& (Join-Path $bt 'aapt2.exe') link -o (Join-Path $build 'app-unsigned.apk') -I $platform `
    --manifest (Join-Path $proj 'AndroidManifest.xml') -R (Join-Path $build 'res.zip') `
    --java (Join-Path $build 'gen') --min-sdk-version 26 --target-sdk-version 34 -A (Join-Path $proj 'assets') --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link 失败' }

# 2) javac（-parameters 必须带：javac 21 生成的匿名类缺参数名会让旧版 d8 空指针）
$sources = @()
$sources += Get-ChildItem (Join-Path $build 'gen') -Recurse -Filter *.java | ForEach-Object FullName
$sources += Get-ChildItem (Join-Path $proj 'src') -Recurse -Filter *.java | ForEach-Object FullName
$sourceList = Join-Path $build 'sources.txt'
[IO.File]::WriteAllLines($sourceList, $sources, (New-Object Text.UTF8Encoding($false)))
& cmd /c "javac --release 8 -encoding UTF-8 -parameters -classpath `"$platform`" -d `"$build\classes`" @`"$sourceList`" 2> `"$build\javac.err`""
if ($LASTEXITCODE -ne 0) {
    Get-Content (Join-Path $build 'javac.err') -Encoding Default | Select-Object -First 40
    throw 'javac 编译失败'
}

# 3) R8（压缩 + 混淆 + 优化）直接产出 dex；找不到 r8.jar 时退回 d8（不混淆）并警告
$classes = Get-ChildItem (Join-Path $build 'classes') -Recurse -Filter *.class | ForEach-Object FullName
$r8 = Join-Path $Sdk 'cmdline-tools\latest\lib\r8.jar'
$dexFiles = @()
if (Test-Path $r8) {
    $r8out = Join-Path $build 'r8out'
    New-Item -ItemType Directory -Force -Path $r8out | Out-Null
    $r8args = Join-Path $build 'r8.args'
    $argLines = @('--release', '--lib', $platform.Replace('\','/'), '--min-api', '26',
        '--output', $r8out.Replace('\','/'),
        '--pg-conf', (Join-Path $proj 'proguard-rules.pro').Replace('\','/'))
    $argLines += ($classes | ForEach-Object { $_.Replace('\','/') })
    [IO.File]::WriteAllLines($r8args, $argLines, (New-Object Text.UTF8Encoding($false)))
    & cmd /c "java -cp `"$r8`" com.android.tools.r8.R8 @`"$r8args`" 2> `"$build\r8.err`""
    if ($LASTEXITCODE -ne 0) {
        Get-Content (Join-Path $build 'r8.err') -Encoding Default | Select-Object -First 50
        throw 'R8 混淆失败'
    }
    $dexFiles = @(Get-ChildItem $r8out -Filter 'classes*.dex' | Sort-Object Name)
    if ($dexFiles.Count -eq 0) { throw 'R8 未产出 classes*.dex' }
    $dexInfo = ($dexFiles | ForEach-Object { $_.Name + ' ' + $_.Length + 'B' }) -join ', '
    Write-Host ("R8 混淆完成： " + $dexInfo)
} else {
    Write-Warning '未找到 r8.jar，退回 d8：本次产物未混淆！'
    $d8args = Join-Path $build 'd8.args'
    $argLines = @('--release', '--lib', $platform.Replace('\','/'), '--min-api', '26', '--output', (Join-Path $build 'dex').Replace('\','/'))
    $argLines += ($classes | ForEach-Object { $_.Replace('\','/') })
    [IO.File]::WriteAllLines($d8args, $argLines, (New-Object Text.UTF8Encoding($false)))
    & (Join-Path $bt 'd8.bat') "@$d8args"
    if ($LASTEXITCODE -ne 0) { throw 'd8 失败' }
    $dexFiles = @(Get-ChildItem (Join-Path $build 'dex') -Filter 'classes*.dex' | Sort-Object Name)
}
$withDex = Join-Path $build 'app-dex.apk'
Copy-Item (Join-Path $build 'app-unsigned.apk') $withDex -Force
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open($withDex, [System.IO.Compression.ZipArchiveMode]::Update)
foreach ($df in $dexFiles) {
    [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, $df.FullName, $df.Name, [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
}
$zip.Dispose()

# 4) 对齐
$aligned = Join-Path $build 'app-aligned.apk'
& (Join-Path $bt 'zipalign.exe') -f 4 $withDex $aligned
if ($LASTEXITCODE -ne 0) { throw 'zipalign 失败' }

# 5) 签名（自动从 AndroidManifest.xml 读取 versionName 命名产物）
[xml]$manifestXml = Get-Content (Join-Path $proj 'AndroidManifest.xml') -Encoding UTF8
$verName = $manifestXml.manifest.GetAttribute('versionName', 'http://schemas.android.com/apk/res/android')
if (-not $verName) { $verName = 'release' }
$out = Join-Path $proj ("dist\StudyWhale-v$verName.apk")
& (Join-Path $bt 'apksigner.bat') sign --ks $ks --ks-key-alias $keyAlias --ks-pass "pass:$ksPass" --key-pass "pass:$keyPass" --out $out $aligned
if ($LASTEXITCODE -ne 0) { throw 'apksigner 签名失败' }
& (Join-Path $bt 'apksigner.bat') verify --verbose $out | Select-Object -First 6
$sizeKb = [math]::Round((Get-Item $out).Length / 1024.0, 1)
Write-Host ("OK -> " + $out + " (" + $sizeKb + " KB)")
