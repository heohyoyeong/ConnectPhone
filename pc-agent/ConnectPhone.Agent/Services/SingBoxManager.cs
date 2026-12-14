using System.Collections.Concurrent;
using System.Diagnostics;
using System.Text;
using System.Text.Json;

namespace ConnectPhone.Agent.Services;

public class SingBoxManager : IHostedService, IDisposable
{
    private readonly ConfigService _configService;
    private readonly ILogger<SingBoxManager> _logger;
    private readonly ConcurrentQueue<string> _logs = new();
    private readonly object _procLock = new();

    private Process? _process;
    private CancellationTokenSource? _cts;
    private Task? _monitorTask;
    private volatile bool _isRunning;
    private string? _lastError;

    public bool IsRunning => _isRunning;
    public string? LastError => _lastError;

    public SingBoxManager(ConfigService configService, ILogger<SingBoxManager> logger)
    {
        _configService = configService;
        _logger = logger;
    }

    public IReadOnlyList<string> GetRecentLogs() => _logs.ToArray();

    public Task StartAsync(CancellationToken cancellationToken)
    {
        _cts = new CancellationTokenSource();
        _monitorTask = Task.Run(() => RunLoopAsync(_cts.Token), cancellationToken);
        return Task.CompletedTask;
    }

    public async Task StopAsync(CancellationToken cancellationToken)
    {
        _cts?.Cancel();
        StopProcess();
        if (_monitorTask != null)
        {
            try { await _monitorTask.WaitAsync(TimeSpan.FromSeconds(3), cancellationToken); }
            catch { /* ignore */ }
        }
    }

    public void Restart()
    {
        AppendLog("[Agent] Restarting sing-box with updated configuration...");
        StopProcess();
    }

    private async Task RunLoopAsync(CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            try
            {
                var sbPath = _configService.SingBoxExecutablePath;
                if (!File.Exists(sbPath))
                {
                    _lastError = $"sing-box.exe not found at {sbPath}";
                    AppendLog($"[Error] {_lastError}");
                    await Task.Delay(5000, ct);
                    continue;
                }

                var configPath = WriteSingBoxConfig();
                var psi = new ProcessStartInfo
                {
                    FileName = sbPath,
                    Arguments = $"run -c \"{configPath}\"",
                    WorkingDirectory = _configService.DataDir,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true,
                    UseShellExecute = false,
                    CreateNoWindow = true
                };

                var proc = new Process { StartInfo = psi, EnableRaisingEvents = true };
                proc.OutputDataReceived += (_, e) => { if (e.Data != null) AppendLog(e.Data); };
                proc.ErrorDataReceived += (_, e) => { if (e.Data != null) AppendLog(e.Data); };

                lock (_procLock)
                {
                    _process = proc;
                }

                if (!proc.Start())
                {
                    _lastError = "Failed to launch sing-box process.";
                    AppendLog($"[Error] {_lastError}");
                    await Task.Delay(3000, ct);
                    continue;
                }

                _isRunning = true;
                _lastError = null;
                var cfg = _configService.GetConfig();
                AppendLog($"[Agent] sing-box VPN server started on port {cfg.VpnListenPort} (VLESS+Reality SNI: {cfg.RealitySni})");
                proc.BeginOutputReadLine();
                proc.BeginErrorReadLine();

                await proc.WaitForExitAsync(ct);
                _isRunning = false;
                AppendLog($"[Agent] sing-box exited with code {proc.ExitCode}");
            }
            catch (OperationCanceledException)
            {
                break;
            }
            catch (Exception ex)
            {
                _isRunning = false;
                _lastError = ex.Message;
                AppendLog($"[Error] {ex.Message}");
                _logger.LogError(ex, "sing-box monitor error");
            }

            if (!ct.IsCancellationRequested)
            {
                try { await Task.Delay(1500, ct); } catch { break; }
            }
        }
    }

    private string WriteSingBoxConfig()
    {
        var cfg = _configService.GetConfig();
        var sbConfig = new
        {
            log = new { level = "info", timestamp = true },
            inbounds = new object[]
            {
                new
                {
                    type = "vless",
                    tag = "vless-in",
                    listen = "::",
                    listen_port = cfg.VpnListenPort,
                    users = new[]
                    {
                        new
                        {
                            uuid = cfg.Uuid,
                            flow = "xtls-rprx-vision"
                        }
                    },
                    tls = new
                    {
                        enabled = true,
                        server_name = cfg.RealitySni,
                        reality = new
                        {
                            enabled = true,
                            handshake = new
                            {
                                server = cfg.RealitySni,
                                server_port = 443
                            },
                            private_key = cfg.RealityPrivateKey,
                            short_id = new[] { cfg.RealityShortId }
                        }
                    }
                }
            },
            outbounds = new object[]
            {
                new { type = "direct", tag = "direct" }
            },
            route = new
            {
                rules = new object[]
                {
                    new
                    {
                        domain = new[] { "pc.connectphone.internal" },
                        action = "route-options",
                        override_address = "127.0.0.1",
                        override_port = cfg.AgentApiPort
                    },
                    new
                    {
                        ip_cidr = new[] { "10.254.0.1/32" },
                        action = "route-options",
                        override_address = "127.0.0.1",
                        override_port = cfg.AgentApiPort
                    }
                },
                final = "direct"
            }
        };

        var json = JsonSerializer.Serialize(sbConfig, new JsonSerializerOptions { WriteIndented = true });
        var path = Path.Combine(_configService.DataDir, "sing-box-server.json");
        File.WriteAllText(path, json, new UTF8Encoding(false));
        return path;
    }

    private void StopProcess()
    {
        lock (_procLock)
        {
            try
            {
                if (_process != null && !_process.HasExited)
                {
                    _process.Kill(entireProcessTree: true);
                }
            }
            catch { /* ignore */ }
            finally
            {
                _process?.Dispose();
                _process = null;
                _isRunning = false;
            }
        }
    }

    private void AppendLog(string line)
    {
        _logs.Enqueue($"{DateTime.Now:HH:mm:ss} {line}");
        while (_logs.Count > 120)
        {
            _logs.TryDequeue(out _);
        }
    }

    public void Dispose()
    {
        _cts?.Cancel();
        StopProcess();
        _cts?.Dispose();
    }
}
