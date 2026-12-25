# Builds door-button.apk using only the Android SDK and Android Studio's Java. No Gradle needed.
# Without -KeyStore it signs with a throwaway key, which is fine for your own phone.
param([string]$KeyStore, [string]$PasswordFile)
$root = $PSScriptRoot
$sdk = $env:ANDROID_HOME
if (-not $sdk) { $sdk = "$env:LOCALAPPDATA\Android\Sdk" }
$bt = (Get-ChildItem "$sdk\build-tools" -Directory | Sort-Object { [version]($_.Name -replace '-.*') } | Select-Object -Last 1).FullName
$jar = Get-ChildItem "$sdk\platforms\*\android.jar" | Sort-Object { [double]($_.Directory.Name -replace '^android-(\d+(\.\d+)?).*', '$1') } | Select-Object -Last 1 -ExpandProperty FullName
$jbin = "C:\Program Files\Android\Android Studio\jbr\bin"
$out = "$root\build"
$src = "$root\src"
$manifest = "$root\AndroidManifest.xml"
$apk = "$root\door-button.apk"
function Assert-Step($name) {
    if ($LASTEXITCODE -ne 0) { Write-Output "FAILED: $name (exit $LASTEXITCODE)"; exit 1 }
    Write-Output "ok: $name"
}

New-Item -ItemType Directory -Force "$out\classes", "$out\dex" | Out-Null
Get-ChildItem "$out\classes", "$out\dex" -Recurse -File | Remove-Item -Force

& "$bt\aapt2.exe" compile --dir "$root\res" -o "$out\res.zip"
Assert-Step "compile resources"
& "$bt\aapt2.exe" link -o "$out\base.apk" -I $jar --manifest $manifest --java "$out\gen" "$out\res.zip"
Assert-Step "package manifest and resources"

$files = Get-ChildItem $src, "$out\gen" -Recurse -Filter *.java | ForEach-Object FullName
& "$jbin\javac.exe" -nowarn -encoding UTF-8 -source 17 -target 17 -classpath $jar -d "$out\classes" $files
Assert-Step "compile"

$classes = Get-ChildItem "$out\classes" -Recurse -Filter *.class | ForEach-Object FullName
& "$jbin\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --min-api 34 --lib $jar --output "$out\dex" $classes
Assert-Step "convert to dex"

Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::Open("$out\base.apk", 'Update')
[IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$out\dex\classes.dex", 'classes.dex') | Out-Null
$zip.Dispose()

& "$bt\zipalign.exe" -f 4 "$out\base.apk" "$out\aligned.apk"
Assert-Step "align"

if ($KeyStore) {
    $ks = $KeyStore
    $pass = "file:$PasswordFile"
} else {
    # Throwaway signing key with Android's standard debug password.
    $ks = "$root\debug.keystore"
    $pass = 'pass:android'
    if (-not (Test-Path $ks)) {
        & "$jbin\keytool.exe" -genkeypair -keystore $ks -storepass android -keypass android -alias debug -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Door Button Debug"
        Assert-Step "create debug key"
    }
}
& "$jbin\java.exe" -jar "$bt\lib\apksigner.jar" sign --ks $ks --ks-pass $pass --v4-signing-enabled false --out $apk "$out\aligned.apk"
Assert-Step "sign"
& "$jbin\java.exe" -jar "$bt\lib\apksigner.jar" verify $apk
Assert-Step "verify signature"
