using System.Diagnostics;
using System.Globalization;
using System.Net;
using System.Net.Sockets;
using System.Runtime.InteropServices;

namespace ConnectPhone.Agent.Services;

public record CommandResult(int ExitCode, string Stdout, string Stderr, bool TimedOut);

public class PowerAndCommandService
{
    private readonly ConfigService _configService;

    public PowerAndCommandService(ConfigService configService)
    {
        _configService = configService;
    }

    public void LockWorkstation()
    {
        LockWorkStation();
    }

    public void SleepWorkstation()
    {
        SetSuspendState(hibernate: false, forceCritical: false, disableWakeEvent: false);
    }

    public void RestartWorkstation()
    {
        Process.Start(new ProcessStartInfo
        {
            FileName = "shutdown.exe",
            Arguments = "/r /t 3 /c \"Restart requested from ConnectPhone\"",
            CreateNoWindow = true,
            UseShellExecute = false
        });
    }

    public void ShutdownWorkstation()
    {
        Process.Start(new ProcessStartInfo
        {
            FileName = "shutdown.exe",
            Arguments = "/s /t 3 /c \"Shutdown requested from ConnectPhone\"",
            CreateNoWindow = true,
            UseShellExecute = false
        });
    }

    public async Task SendWakeOnLanAsync(string macAddress, string? broadcastIp = null)
    {
        var clean = macAddress.Replace(":", "").Replace("-", "").Replace(".", "").Trim();
        if (clean.Length != 12)
            throw new ArgumentException("Invalid MAC address format. Expected 12 hex characters.");

        var macBytes = new byte[6];
        for (int i = 0; i < 6; i++)
        {
            macBytes[i] = byte.Parse(clean.Substring(i * 2, 2), NumberStyles.HexNumber);
        }

        // Magic packet: 6x 0xFF followed by 16x MAC address
        var packet = new byte[6 + 16 * 6];
        for (int i = 0; i < 6; i++) packet[i] = 0xFF;
        for (int i = 0; i < 16; i++)
        {
            Buffer.BlockCopy(macBytes, 0, packet, 6 + i * 6, 6);
        }

        var targetIp = string.IsNullOrWhiteSpace(broadcastIp)
            ? IPAddress.Broadcast
            : IPAddress.Parse(broadcastIp);

        using var udp = new UdpClient { EnableBroadcast = true };
        await udp.SendAsync(packet, packet.Length, new IPEndPoint(targetIp, 9));
        await udp.SendAsync(packet, packet.Length, new IPEndPoint(targetIp, 7));
    }

    public async Task<CommandResult> ExecutePowerShellAsync(string command, int timeoutSeconds = 30)
    {
        if (!_configService.GetConfig().AllowRemoteCommands)
            throw new UnauthorizedAccessException("Remote commands are disabled in PC Agent settings.");

        if (string.IsNullOrWhiteSpace(command))
            throw new ArgumentException("Command cannot be empty.");

        var psi = new ProcessStartInfo
        {
            FileName = "powershell.exe",
            Arguments = $"-NoProfile -NonInteractive -ExecutionPolicy Bypass -Command \"{command.Replace("\"", "\\\"")}\"",
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            UseShellExecute = false,
            CreateNoWindow = true
        };

        using var proc = new Process { StartInfo = psi };
        proc.Start();

        var stdoutTask = proc.StandardOutput.ReadToEndAsync();
        var stderrTask = proc.StandardError.ReadToEndAsync();

        using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(Math.Clamp(timeoutSeconds, 2, 120)));
        bool timedOut = false;
        try
        {
            await proc.WaitForExitAsync(cts.Token);
        }
        catch (OperationCanceledException)
        {
            timedOut = true;
            try { proc.Kill(entireProcessTree: true); } catch { /* ignore */ }
        }

        var stdout = await stdoutTask;
        var stderr = await stderrTask;
        return new CommandResult(timedOut ? -1 : proc.ExitCode, stdout, stderr, timedOut);
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool LockWorkStation();

    [DllImport("powrprof.dll", SetLastError = true)]
    private static extern bool SetSuspendState(bool hibernate, bool forceCritical, bool disableWakeEvent);
}
