param(
    [Parameter(Mandatory=$true)][string]$Adb,
    [Parameter(Mandatory=$true)][string]$Serial,
    [Parameter(Mandatory=$true)][string]$Apk,
    [Parameter(Mandatory=$true)][string]$TestApk
)
$ErrorActionPreference = 'Stop'
# This regression requires empty app data. Never clear a physical user's phone.
if ($Serial -notmatch '^emulator-\d+$') { throw 'Fresh-install validation is restricted to a disposable emulator.' }
$qemu = (& $Adb -s $Serial shell getprop ro.kernel.qemu).Trim()
if ($qemu -ne '1') { throw 'Target did not identify as an emulator.' }
foreach ($file in @($Apk, $TestApk)) {
    & $Adb -s $Serial install --no-streaming -r $file
    if ($LASTEXITCODE -ne 0) { throw "APK installation failed: $file" }
}
$cleared = & $Adb -s $Serial shell pm clear tw.eric.streampocket
if ($LASTEXITCODE -ne 0 -or $cleared -notmatch 'Success') { throw 'Could not reset the disposable test installation.' }
$result = & $Adb -s $Serial shell am instrument -w -e expectFresh true -e class tw.eric.streampocket.FreshInstallTest tw.eric.streampocket.test/androidx.test.runner.AndroidJUnitRunner
$result
if (($result -join "`n") -notmatch 'OK \(1 test\)') { throw 'First-run runtime extraction failed.' }
