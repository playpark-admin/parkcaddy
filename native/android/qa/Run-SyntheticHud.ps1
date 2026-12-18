# Standalone test APK. The requested emulator must already have the debug app installed.
# .\qa\Run-SyntheticHud.ps1 -Serial emulator-5580 [-OutputDir C:\Temp\ParkCaddy-ui]
# .\qa\Run-SyntheticHud.ps1 -BuildOnly
[CmdletBinding()]
param(
    [ValidatePattern('^emulator-[0-9]+$')][string] $Serial,
    [string] $OutputDir,
    [string] $SdkRoot = (Join-Path $env:LOCALAPPDATA 'Android\Sdk'),
    [string] $JdkHome = (Join-Path $env:ProgramFiles 'Java\jdk-17'),
    [switch] $BuildOnly
)
$ErrorActionPreference = 'Stop'
if (!$BuildOnly -and !$Serial) { throw 'Supply -Serial emulator-NNNN for a disposable emulator, or use -BuildOnly.' }
$target = 'app.playpark.parkcaddy.guidedpreview'
$testPackage = 'app.playpark.parkcaddy.syntheticqa'
$tools = Join-Path $SdkRoot 'build-tools\34.0.0'
$adb = Join-Path $SdkRoot 'platform-tools\adb.exe'
$platform = Join-Path $SdkRoot 'platforms\android-35\android.jar'
$keystore = Join-Path $env:USERPROFILE '.android\debug.keystore'
$work = Join-Path $env:TEMP ('parkcaddy-qa-' + [guid]::NewGuid().ToString('N'))
if (!$OutputDir) { $OutputDir = $work }
$OutputDir = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputDir)
[void][IO.Directory]::CreateDirectory($OutputDir)
[void][IO.Directory]::CreateDirectory($work)
function Invoke-QaTool([string]$File, [string[]]$ToolArgs) {
    & $File @ToolArgs
    if ($LASTEXITCODE -ne 0) { throw "$File exited with $LASTEXITCODE" }
}

function Save-QaScreenshot([string]$Name) {
    # PowerShell 5 redirects native stdout as text; stream the PNG bytes unchanged.
    $process = [Diagnostics.Process]::new()
    $process.StartInfo.FileName = $adb
    $process.StartInfo.Arguments = "-s $Serial exec-out run-as $target cat cache/$Name"
    $process.StartInfo.UseShellExecute = $false
    $process.StartInfo.CreateNoWindow = $true
    $process.StartInfo.RedirectStandardOutput = $true
    $path = Join-Path $OutputDir $Name
    $out = [IO.File]::Create($path)
    try {
        [void]$process.Start()
        $process.StandardOutput.BaseStream.CopyTo($out)
        $process.WaitForExit()
        if ($process.ExitCode -ne 0) { throw "Cannot read $Name" }
    } finally {
        $out.Dispose()
        $process.Dispose()
    }
    $bytes = [IO.File]::ReadAllBytes($path)
    if ($bytes.Length -lt 1000 -or [BitConverter]::ToString($bytes,0,8) -ne '89-50-4E-47-0D-0A-1A-0A') {
        throw "Invalid PNG from $Name"
    }
    Write-Output "Synthetic screenshot: $path"
}

$previousJavaHome = $env:JAVA_HOME
Push-Location -LiteralPath $work
try {
    $env:JAVA_HOME = $JdkHome
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'AndroidManifest.xml'),(Join-Path $PSScriptRoot 'SyntheticHud.java') -Destination $work
    [void][IO.Directory]::CreateDirectory((Join-Path $work 'dex'))
    Invoke-QaTool "$JdkHome\bin\javac.exe" @('--release','8','-encoding','UTF-8','-classpath',$platform,'-d','classes','SyntheticHud.java')
    Invoke-QaTool "$JdkHome\bin\jar.exe" @('cf','classes.jar','-C','classes','.')
    Invoke-QaTool "$tools\d8.bat" @('--lib',$platform,'--min-api','24','--output','dex','classes.jar')
    Invoke-QaTool "$tools\aapt.exe" @('package','-f','-M','AndroidManifest.xml','-I',$platform,'-F','unsigned.apk')
    Copy-Item -LiteralPath 'dex\classes.dex' -Destination 'classes.dex'
    Invoke-QaTool "$tools\aapt.exe" @('add','unsigned.apk','classes.dex')
    Invoke-QaTool "$tools\zipalign.exe" @('-f','4','unsigned.apk','aligned.apk')
    Invoke-QaTool "$tools\apksigner.bat" @('sign','--ks',$keystore,'--ks-key-alias','androiddebugkey','--ks-pass','pass:android','--key-pass','pass:android','--out','syntheticqa.apk','aligned.apk')
    Invoke-QaTool "$tools\apksigner.bat" @('verify','syntheticqa.apk')
    Write-Output "Debug-only instrumentation APK: $work\syntheticqa.apk"
    if ($BuildOnly) { return }

    $isEmulator = Invoke-QaTool $adb @('-s',$Serial,'shell','getprop','ro.kernel.qemu')
    if ("$isEmulator".Trim() -ne '1') { throw 'Only a dedicated Android emulator is permitted.' }
    $located = Invoke-QaTool $adb @('-s',$Serial,'shell','pm','path',$target)
    if ("$located" -notmatch 'package:') { throw "Install the debug $target app on $Serial first." }
    Invoke-QaTool $adb @('-s',$Serial,'install','-r','-t','syntheticqa.apk')
    $result = Invoke-QaTool $adb @('-s',$Serial,'shell','am','instrument','-w',"$testPackage/.SyntheticHud")
    $result | Set-Content -LiteralPath (Join-Path $OutputDir 'synthetic-instrumentation.log') -Encoding utf8
    Write-Output $result
    foreach ($check in 'BEARING_AND_REVALIDATION_PASS','STATUS_GUARD_AND_SHEETS_PASS','SYNTHETIC_RULER_1_3_5_CANCEL_PASS','PROFILE_APPLY_REOPEN_CLEAR_PASS','TEMP_MODEL_REOPEN_SCALE_CLEAR_PASS','EARLY_RELIEF_AND_CAMERA_HEIGHT_PASS','SYNTHETIC_CENTRE_GAP_PASS','SYNTHETIC_OCCLUSION_PASS','SYNTHETIC_HUD_PASS') {
        if (($result -join ' ') -notmatch $check) { throw "Missing $check. Inspect synthetic-instrumentation.log." }
    }
    $scenes = 'synthetic-calibration.png','synthetic-preview.png','synthetic-ready.png','synthetic-putt-5.png','synthetic-putt-10.png','synthetic-tee-100.png',
              'synthetic-settings.png','synthetic-device.png','synthetic-ruler.png','synthetic-result.png','synthetic-profile.png'
    $hashes = @{}
    foreach ($name in $scenes) {
        Save-QaScreenshot $name
        $hash = (Get-FileHash -LiteralPath (Join-Path $OutputDir $name)).Hash
        if ($hashes.ContainsKey($hash)) { throw "$name and $($hashes[$hash]) are identical." }
        $hashes[$hash] = $name
    }
} finally {
    Pop-Location
    $env:JAVA_HOME = $previousJavaHome
}
