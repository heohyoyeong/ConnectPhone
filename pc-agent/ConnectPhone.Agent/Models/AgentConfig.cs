namespace ConnectPhone.Agent.Models;

public class AgentConfig
{
    public string PcName { get; set; } = Environment.MachineName;
    public string PublicHost { get; set; } = "";
    public int VpnListenPort { get; set; } = 8443;
    public int ExternalPort { get; set; } = 8443;
    public int AgentApiPort { get; set; } = 18443;
    public string Uuid { get; set; } = "";
    public string RealityPrivateKey { get; set; } = "";
    public string RealityPublicKey { get; set; } = "";
    public string RealityShortId { get; set; } = "";
    public string RealitySni { get; set; } = "www.microsoft.com";
    public string AuthToken { get; set; } = "";
    public bool AllowRemoteCommands { get; set; } = true;
}

public class PairingPayload
{
    public int V { get; set; } = 1;
    public string Name { get; set; } = "";
    public string Host { get; set; } = "";
    public int Port { get; set; }
    public string LanHost { get; set; } = "";
    public int LanPort { get; set; }
    public string Uuid { get; set; } = "";
    public string Pbk { get; set; } = "";
    public string Sid { get; set; } = "";
    public string Sni { get; set; } = "";
    public string Token { get; set; } = "";
    public string Mac { get; set; } = "";
}

public class UpdateSettingsRequest
{
    public string? PcName { get; set; }
    public string? PublicHost { get; set; }
    public int? VpnListenPort { get; set; }
    public int? ExternalPort { get; set; }
    public string? RealitySni { get; set; }
    public bool? AllowRemoteCommands { get; set; }
}
