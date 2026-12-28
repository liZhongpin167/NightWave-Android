param(
    [Parameter(Mandatory)][string] $Adb,
    [ValidatePattern('^emulator-\d+$')][string] $Serial = 'emulator-5564',
    [ValidateRange(1, 5)][int] $Samples = 3
)

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [Text.UTF8Encoding]::new()
$package = 'io.github.lizhongpin167.nightwave'

function Read-Player {
    $xml = (& $Adb -s $Serial shell uiautomator dump /dev/tty) -join ''
    $hierarchy = [regex]::Match($xml, '<hierarchy\b.*</hierarchy>')
    if (!$hierarchy.Success) { throw 'Emulator accessibility hierarchy is unavailable.' }
    [xml] $hierarchy.Value
}

function Get-Bounds($node) {
    if (!$node) { throw 'Expected NightWave control is missing.' }
    @([regex]::Matches($node.bounds, '\d+') | ForEach-Object { [int] $_.Value })
}

function Tap-Label($ui, [string] $label) {
    $left, $top, $right, $bottom = Get-Bounds ($ui.SelectSingleNode("//node[@content-desc='$label']"))
    & $Adb -s $Serial shell input tap ([int](($left + $right) / 2)) ([int](($top + $bottom) / 2))
}

function Read-Sample([string] $scenario, [int] $sample) {
    $stats = (& $Adb -s $Serial shell dumpsys gfxinfo $package) -join "`n"
    $counts = [regex]::Match($stats, 'Total frames rendered:\s*(\d+)[\s\S]*?Janky frames:\s*(\d+)')
    $p50 = [regex]::Match($stats, '50th percentile:\s*(\d+)ms')
    $p95 = [regex]::Match($stats, '95th percentile:\s*(\d+)ms')
    if (!$counts.Success -or !$p50.Success -or !$p95.Success -or [int]$counts.Groups[1].Value -lt 30) {
        throw "Frame sample $scenario/$sample is missing or too small."
    }
    [pscustomobject]@{
        Scenario = $scenario
        Sample = $sample
        Frames = [int]$counts.Groups[1].Value
        Jank = [int]$counts.Groups[2].Value
        P50ms = [int]$p50.Groups[1].Value
        P95ms = [int]$p95.Groups[1].Value
    }
}

$ui = Read-Player
if (!$ui.SelectSingleNode('//node[@text="Midnight / 夜航"]') -or
    !$ui.SelectSingleNode('//node[@content-desc="播放"]')) {
    throw 'Open the paused Midnight / 夜航 synthetic fixture in cover mode before measuring.'
}
$lyrics = Get-Bounds ($ui.SelectSingleNode('//node[@content-desc="显示歌词"]'))
$seek = Get-Bounds ($ui.SelectSingleNode('//node[@content-desc="歌曲进度"]'))
$lyricsX = [int](($lyrics[0] + $lyrics[2]) / 2)
$lyricsY = [int](($lyrics[1] + $lyrics[3]) / 2)
$seekY = [int](($seek[1] + $seek[3]) / 2)
$beginX = [int]($seek[0] + ($seek[2] - $seek[0]) * .20)
$endX = [int]($seek[0] + ($seek[2] - $seek[0]) * .70)
$controls = Get-Bounds ($ui.SelectSingleNode('//node[@content-desc="播放"]'))

Tap-Label $ui '播放'
try {
    foreach ($sample in 1..$Samples) {
        & $Adb -s $Serial shell input tap $beginX $seekY
        & $Adb -s $Serial shell input tap $lyricsX $lyricsY
        Start-Sleep -Milliseconds 450
        & $Adb -s $Serial shell input tap $lyricsX $lyricsY
        Start-Sleep -Milliseconds 450
        & $Adb -s $Serial shell dumpsys gfxinfo $package reset | Out-Null
        foreach ($cycle in 1..3) {
            & $Adb -s $Serial shell input tap $lyricsX $lyricsY
            Start-Sleep -Milliseconds 350
            & $Adb -s $Serial shell input tap $lyricsX $lyricsY
            Start-Sleep -Milliseconds 350
        }
        Read-Sample 'lyrics' $sample

        & $Adb -s $Serial shell input tap $beginX $seekY
        Start-Sleep -Milliseconds 450
        & $Adb -s $Serial shell dumpsys gfxinfo $package reset | Out-Null
        foreach ($cycle in 1..3) {
            & $Adb -s $Serial shell input swipe $beginX $seekY $endX $seekY 430
            Start-Sleep -Milliseconds 350
            & $Adb -s $Serial shell input swipe $endX $seekY $beginX $seekY 430
            Start-Sleep -Milliseconds 350
        }
        Read-Sample 'seek' $sample
    }
} finally {
    & $Adb -s $Serial shell input tap ([int](($controls[0] + $controls[2]) / 2)) ([int](($controls[1] + $controls[3]) / 2))
}
