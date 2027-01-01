# Extend the user's existing ConnectPhone login launcher only if the listener was enabled.
$ErrorActionPreference = 'Stop'
$dir = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\pc-agent\ConnectPhone.Agent\bin\Release\net8.0-windows')).Path
$launcher = Join-Path $dir 'launch-hidden.vbs'
$marker = Join-Path $dir 'data\secondary-listener.enabled'
if (!(Test-Path -LiteralPath $marker)) { throw 'Secondary listener not enabled.' }
$original = Get-Content -LiteralPath $launcher -Raw
if ($original.Contains('start-secondary-listener.ps1')) { return }
if (!$original.Contains('ConnectPhone.Agent.exe')) { throw 'Unexpected login launcher.' }
$hostExe = (Get-Command pwsh.exe -CommandType Application -ErrorAction Stop | Select-Object -First 1).Source
$extra = @"
If fso.FileExists(dir & "\data\secondary-listener.enabled") And fso.FileExists("$hostExe") Then
  secondary = fso.GetAbsolutePathName(dir & "\..\..\..\..\..\scripts\start-secondary-listener.ps1")
  If fso.FileExists(secondary) Then
    shell.Run """$hostExe"" -NoProfile -NonInteractive -File """ & secondary & """", 0, False
  End If
End If
"@
Add-Content -LiteralPath $launcher -Value ("`r`n" + $extra) -Encoding ASCII
