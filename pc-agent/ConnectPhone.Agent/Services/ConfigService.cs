using System.Diagnostics;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using ConnectPhone.Agent.Models;
using QRCoder;

namespace ConnectPhone.Agent.Services;

public class ConfigService
{
    private static readonly JsonSerializerOptions JsonOpts = new()
    {
        WriteIndented = true,
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase
    };

    private static readonly JsonSerializerOptions CompactJsonOpts = new()
    {
        WriteIndented = false,
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase
    };

    private readonly string _dataDir;
    private readonly string _configPath;
    private readonly string _singBoxPath;
    private readonly object _lock = new();
    private AgentConfig _config;

    public string DataDir => _dataDir;
    public string SingBoxExecutablePath => _singBoxPath;

    public ConfigService()
    {
        var baseDir = AppContext.BaseDirectory;
        _dataDir = Path.Combine(baseDir, "data");
        Directory.CreateDirectory(_dataDir);
        _configPath = Path.Combine(_dataDir, "config.json");
        _singBoxPath = Path.Combine(baseDir, "bin-deps", "sing-box.exe");
        _config = LoadOrInitialize();
    }

    public AgentConfig GetConfig()
    {
        lock (_lock)
        {
            return _config;
        }
    }

    public AgentConfig UpdateConfig(UpdateSettingsRequest req)
    {
        lock (_lock)
        {
            if (!string.IsNullOrWhiteSpace(req.PcName)) _config.PcName = req.PcName.Trim();
            if (req.PublicHost != null) _config.PublicHost = req.PublicHost.Trim();
            if (req.VpnListenPort is >= 1 and <= 65535) _config.VpnListenPort = req.VpnListenPort.Value;
            if (req.ExternalPort is >= 1 and <= 65535) _config.ExternalPort = req.ExternalPort.Value;
            if (!string.IsNullOrWhiteSpace(req.RealitySni)) _config.RealitySni = req.RealitySni.Trim();
            if (req.AllowRemoteCommands.HasValue) _config.AllowRemoteCommands = req.AllowRemoteCommands.Value;

            SaveLocked();
            return _config;
        }
    }

    public AgentConfig RegenerateKeys()
    {
        lock (_lock)
        {
            GenerateSecurityCredentials(_config);
            SaveLocked();
            return _config;
        }
    }

    public (string LanIp, string MacAddress) GetPrimaryNetworkInfo()
    {
        string bestIp = "127.0.0.1";
        string bestMac = "";

        try
        {
            foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
            {
                if (nic.OperationalStatus != OperationalStatus.Up) continue;
                if (nic.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
                var desc = nic.Description.ToLowerInvariant();
                if (desc.Contains("virtual") || desc.Contains("vmware") || desc.Contains("virtualbox") ||
                    desc.Contains("hyper-v") || desc.Contains("vethernet") || desc.Contains("wsl"))
                    continue;

                var ipProps = nic.GetIPProperties();
                var hasGateway = ipProps.GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork);
                foreach (var ua in ipProps.UnicastAddresses)
                {
                    if (ua.Address.AddressFamily == AddressFamily.InterNetwork &&
                        !ua.Address.ToString().StartsWith("169.254."))
                    {
                        var ip = ua.Address.ToString();
                        var macBytes = nic.GetPhysicalAddress().GetAddressBytes();
                        var mac = macBytes.Length == 6
                            ? string.Join(":", macBytes.Select(b => b.ToString("X2")))
                            : "";

                        if (hasGateway)
                        {
                            return (ip, mac);
                        }
                        if (bestIp == "127.0.0.1")
                        {
                            bestIp = ip;
                            bestMac = mac;
                        }
                    }
                }
            }
        }
        catch
        {
            // Fallback to default
        }

        return (bestIp, bestMac);
    }

    public PairingPayload BuildPairingPayload()
    {
        var cfg = GetConfig();
        var (lanIp, mac) = GetPrimaryNetworkInfo();
        var effectiveHost = string.IsNullOrWhiteSpace(cfg.PublicHost) ? lanIp : cfg.PublicHost;
        var effectivePort = string.IsNullOrWhiteSpace(cfg.PublicHost) ? cfg.VpnListenPort : cfg.ExternalPort;

        return new PairingPayload
        {
            V = 1,
            Name = cfg.PcName,
            Host = effectiveHost,
            Port = effectivePort,
            LanHost = lanIp,
            LanPort = cfg.VpnListenPort,
            Uuid = cfg.Uuid,
            Pbk = cfg.RealityPublicKey,
            Sid = cfg.RealityShortId,
            Sni = cfg.RealitySni,
            Token = cfg.AuthToken,
            Mac = mac
        };
    }

    public string BuildPairingUri()
    {
        var payload = BuildPairingPayload();
        var json = JsonSerializer.Serialize(payload, CompactJsonOpts);
        var b64 = Convert.ToBase64String(Encoding.UTF8.GetBytes(json))
            .TrimEnd('=')
            .Replace('+', '-')
            .Replace('/', '_');
        return $"connectphone://pair?data={b64}";
    }

    public byte[] GeneratePairingQrPng(int pixelsPerModule = 10)
    {
        var uri = BuildPairingUri();
        using var generator = new QRCodeGenerator();
        using var data = generator.CreateQrCode(uri, QRCodeGenerator.ECCLevel.L);
        var qr = new PngByteQRCode(data);
        return qr.GetGraphic(pixelsPerModule);
    }

    private AgentConfig LoadOrInitialize()
    {
        AgentConfig? loaded = null;
        if (File.Exists(_configPath))
        {
            try
            {
                var json = File.ReadAllText(_configPath, new UTF8Encoding(false));
                loaded = JsonSerializer.Deserialize<AgentConfig>(json, JsonOpts);
            }
            catch
            {
                loaded = null;
            }
        }

        var cfg = loaded ?? new AgentConfig();
        bool changed = loaded == null;

        if (string.IsNullOrWhiteSpace(cfg.Uuid) ||
            string.IsNullOrWhiteSpace(cfg.RealityPrivateKey) ||
            string.IsNullOrWhiteSpace(cfg.RealityPublicKey) ||
            string.IsNullOrWhiteSpace(cfg.RealityShortId) ||
            string.IsNullOrWhiteSpace(cfg.AuthToken))
        {
            GenerateSecurityCredentials(cfg);
            changed = true;
        }

        if (changed)
        {
            var json = JsonSerializer.Serialize(cfg, JsonOpts);
            File.WriteAllText(_configPath, json, new UTF8Encoding(false));
        }

        return cfg;
    }

    private void SaveLocked()
    {
        var json = JsonSerializer.Serialize(_config, JsonOpts);
        File.WriteAllText(_configPath, json, new UTF8Encoding(false));
    }

    private void GenerateSecurityCredentials(AgentConfig cfg)
    {
        cfg.Uuid = Guid.NewGuid().ToString();
        cfg.RealityShortId = Convert.ToHexString(RandomNumberGenerator.GetBytes(8)).ToLowerInvariant();
        cfg.AuthToken = Convert.ToHexString(RandomNumberGenerator.GetBytes(32)).ToLowerInvariant();

        if (File.Exists(_singBoxPath))
        {
            var psi = new ProcessStartInfo
            {
                FileName = _singBoxPath,
                Arguments = "generate reality-keypair",
                RedirectStandardOutput = true,
                RedirectStandardError = true,
                UseShellExecute = false,
                CreateNoWindow = true
            };
            using var proc = Process.Start(psi) ?? throw new InvalidOperationException("Failed to start sing-box");
            var output = proc.StandardOutput.ReadToEnd();
            proc.WaitForExit(5000);

            foreach (var rawLine in output.Split('\n', StringSplitOptions.RemoveEmptyEntries))
            {
                var line = rawLine.Trim();
                if (line.StartsWith("PrivateKey:", StringComparison.OrdinalIgnoreCase))
                    cfg.RealityPrivateKey = line["PrivateKey:".Length..].Trim();
                else if (line.StartsWith("PublicKey:", StringComparison.OrdinalIgnoreCase))
                    cfg.RealityPublicKey = line["PublicKey:".Length..].Trim();
            }
        }

        if (string.IsNullOrWhiteSpace(cfg.RealityPrivateKey) || string.IsNullOrWhiteSpace(cfg.RealityPublicKey))
        {
            throw new InvalidOperationException($"Failed to generate Reality keypair using {_singBoxPath}");
        }
    }
}
