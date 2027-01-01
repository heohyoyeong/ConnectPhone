# Optional TCP 443 entry point. All authentication stays on the original 8443 listener.
# Run only on the PC where the extra listener is explicitly enabled.
$ErrorActionPreference = 'Stop'
$dir = Join-Path $PSScriptRoot '..\pc-agent\ConnectPhone.Agent\bin\Release\net8.0-windows'
$binary = (Resolve-Path -LiteralPath (Join-Path $dir 'bin-deps\sing-box.exe')).Path
$settings = Join-Path $dir 'data\config.json'
$enabled = Join-Path $dir 'data\secondary-listener.enabled'
$relayConfig = Join-Path $PSScriptRoot 'secondary-listener.json'

function Find-ConnectPhoneListener([int]$port) {
    Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue |
        Select-Object -First 1 -ExpandProperty OwningProcess
}

while (Test-Path -LiteralPath $enabled) {
    if (Find-ConnectPhoneListener 443) { return }
    $ownerId = Find-ConnectPhoneListener 8443
    $primary = if ($ownerId) { Get-Process -Id $ownerId -ErrorAction SilentlyContinue }
    if (!$primary -or $primary.Path -ne $binary) {
        Start-Sleep -Seconds 5
        continue
    }
    if ((Get-Content -LiteralPath $settings -Raw | ConvertFrom-Json).vpnListenPort -ne 8443) { return }
    $relay = Start-Process -FilePath $binary -ArgumentList "run -c `"$relayConfig`"" -WindowStyle Hidden -PassThru
    try {
        while (!$primary.WaitForExit(2000) -and (Test-Path -LiteralPath $enabled)) {
            if ($relay.HasExited) { return }
        }
    } finally {
        if (!$relay.HasExited) { $relay.Kill() }
    }
    if (!(Get-Process -Name 'ConnectPhone.Agent' -ErrorAction SilentlyContinue)) { return }
}
