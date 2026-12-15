using System.Net.WebSockets;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using ConnectPhone.Agent.Models;
using ConnectPhone.Agent.Services;

var builder = WebApplication.CreateBuilder(new WebApplicationOptions
{
    Args = args,
    ContentRootPath = AppContext.BaseDirectory,
    WebRootPath = Path.Combine(AppContext.BaseDirectory, "wwwroot")
});

var configService = new ConfigService();
var agentPort = configService.GetConfig().AgentApiPort;

// Bind strictly to loopback so control APIs are NEVER exposed to LAN or Internet directly.
// Remote Android clients reach this server exclusively through the encrypted sing-box VLESS+Reality tunnel.
builder.WebHost.UseUrls($"http://127.0.0.1:{agentPort}");
builder.Logging.SetMinimumLevel(LogLevel.Warning);

builder.Services.AddSingleton(configService);
builder.Services.AddSingleton<SingBoxManager>();
builder.Services.AddHostedService(sp => sp.GetRequiredService<SingBoxManager>());
builder.Services.AddSingleton<SystemMonitorService>();
builder.Services.AddSingleton<FileExplorerService>();
builder.Services.AddSingleton<PowerAndCommandService>();
builder.Services.AddSingleton<RemoteDesktopService>();

var app = builder.Build();
app.UseWebSockets(new WebSocketOptions { KeepAliveInterval = TimeSpan.FromSeconds(15) });

// Security middleware:
// 1) /api/* and /ws/* require valid X-Auth-Token header or ?token= query
// 2) /local/* and / are only accessible via localhost/127.0.0.1 Host header (blocking VPN-proxied Host headers)
app.Use(async (ctx, next) =>
{
    var path = ctx.Request.Path.Value ?? "/";
    if (path.StartsWith("/api/", StringComparison.OrdinalIgnoreCase) ||
        path.StartsWith("/ws/", StringComparison.OrdinalIgnoreCase))
    {
        var expected = configService.GetConfig().AuthToken;
        var provided = ctx.Request.Headers["X-Auth-Token"].FirstOrDefault()
                       ?? ctx.Request.Query["token"].FirstOrDefault()
                       ?? "";

        if (!ConstantTimeEquals(expected, provided))
        {
            ctx.Response.StatusCode = StatusCodes.Status401Unauthorized;
            await ctx.Response.WriteAsJsonAsync(new { error = "Unauthorized: invalid auth token" });
            return;
        }
    }
    else
    {
        var host = ctx.Request.Host.Host.ToLowerInvariant();
        if (host is not ("127.0.0.1" or "localhost"))
        {
            ctx.Response.StatusCode = StatusCodes.Status403Forbidden;
            await ctx.Response.WriteAsync("Local dashboard is only accessible directly on the PC.");
            return;
        }
    }

    await next();
});

app.UseDefaultFiles();
app.UseStaticFiles();

// =====================================================================
// Local PC Management Endpoints (accessible only via 127.0.0.1 / localhost)
// =====================================================================
app.MapGet("/local/status", (ConfigService cfgSvc, SingBoxManager sb) =>
{
    var (lanIp, mac) = cfgSvc.GetPrimaryNetworkInfo();
    return Results.Ok(new
    {
        vpnRunning = sb.IsRunning,
        lastError = sb.LastError,
        lanIp,
        macAddress = mac,
        pairingUri = cfgSvc.BuildPairingUri(),
        config = cfgSvc.GetConfig()
    });
});

app.MapGet("/local/qr", (ConfigService cfgSvc) =>
{
    var png = cfgSvc.GeneratePairingQrPng(10);
    return Results.File(png, "image/png");
});

app.MapGet("/local/logs", (SingBoxManager sb) => Results.Ok(new { logs = sb.GetRecentLogs() }));

app.MapPost("/local/settings", (UpdateSettingsRequest req, ConfigService cfgSvc, SingBoxManager sb) =>
{
    var updated = cfgSvc.UpdateConfig(req);
    sb.Restart();
    return Results.Ok(updated);
});

app.MapPost("/local/regenerate-keys", (ConfigService cfgSvc, SingBoxManager sb) =>
{
    var updated = cfgSvc.RegenerateKeys();
    sb.Restart();
    return Results.Ok(updated);
});

// =====================================================================
// Authenticated Remote Control APIs (via encrypted VPN tunnel)
// =====================================================================
app.MapGet("/api/ping", (ConfigService cfgSvc, SingBoxManager sb) =>
{
    var (lanIp, mac) = cfgSvc.GetPrimaryNetworkInfo();
    return Results.Ok(new
    {
        ok = true,
        pcName = cfgSvc.GetConfig().PcName,
        machineName = Environment.MachineName,
        osVersion = Environment.OSVersion.VersionString,
        lanIp,
        macAddress = mac,
        vpnRunning = sb.IsRunning,
        serverTimeUtc = DateTime.UtcNow
    });
});

// --- Monitoring ---
app.MapGet("/api/metrics", (SystemMonitorService monitor) => Results.Ok(monitor.GetMetrics()));

app.Map("/ws/metrics", async (HttpContext ctx, SystemMonitorService monitor) =>
{
    if (!ctx.WebSockets.IsWebSocketRequest)
    {
        ctx.Response.StatusCode = 400;
        return;
    }

    using var ws = await ctx.WebSockets.AcceptWebSocketAsync();
    var jsonOpts = new JsonSerializerOptions { PropertyNamingPolicy = JsonNamingPolicy.CamelCase };

    while (ws.State == WebSocketState.Open && !ctx.RequestAborted.IsCancellationRequested)
    {
        var metrics = monitor.GetMetrics();
        var bytes = Encoding.UTF8.GetBytes(JsonSerializer.Serialize(metrics, jsonOpts));
        await ws.SendAsync(bytes, WebSocketMessageType.Text, true, ctx.RequestAborted);
        await Task.Delay(1500, ctx.RequestAborted);
    }
});

// --- File Explorer & Transfer ---
app.MapGet("/api/files/drives", (FileExplorerService files) => Results.Ok(files.GetDrives()));

app.MapGet("/api/files/list", (string? path, FileExplorerService files) =>
{
    try { return Results.Ok(files.ListDirectory(path)); }
    catch (Exception ex) { return Results.BadRequest(new { error = ex.Message }); }
});

app.MapGet("/api/files/download", (string path, FileExplorerService files) =>
{
    try
    {
        var fullPath = files.ResolveExistingFile(path);
        return Results.File(fullPath, "application/octet-stream", Path.GetFileName(fullPath), enableRangeProcessing: true);
    }
    catch (Exception ex) { return Results.BadRequest(new { error = ex.Message }); }
});

app.MapPost("/api/files/upload", async (HttpRequest req, string dir, FileExplorerService files) =>
{
    try
    {
        var targetDir = Path.GetFullPath(dir);
        if (!Directory.Exists(targetDir))
            return Results.BadRequest(new { error = "Destination directory does not exist." });

        if (!req.HasFormContentType)
            return Results.BadRequest(new { error = "Multipart form data expected." });

        var form = await req.ReadFormAsync();
        var uploaded = new List<string>();
        foreach (var file in form.Files)
        {
            var safeName = Path.GetFileName(file.FileName);
            if (string.IsNullOrWhiteSpace(safeName)) continue;
            var destPath = Path.Combine(targetDir, safeName);
            await using var fs = File.Create(destPath);
            await file.CopyToAsync(fs);
            uploaded.Add(destPath);
        }

        return Results.Ok(new { uploaded });
    }
    catch (Exception ex) { return Results.BadRequest(new { error = ex.Message }); }
}).DisableAntiforgery();

app.MapPost("/api/files/mkdir", (MkdirRequest req, FileExplorerService files) =>
{
    try { return Results.Ok(new { created = files.CreateDirectory(req.ParentDir, req.FolderName) }); }
    catch (Exception ex) { return Results.BadRequest(new { error = ex.Message }); }
});

app.MapDelete("/api/files/delete", (string path, FileExplorerService files) =>
{
    try { files.DeleteEntry(path); return Results.Ok(new { deleted = path }); }
    catch (Exception ex) { return Results.BadRequest(new { error = ex.Message }); }
});

// --- Power, WoL, Remote Commands ---
app.MapPost("/api/power/lock", (PowerAndCommandService svc) => { svc.LockWorkstation(); return Results.Ok(new { ok = true }); });
app.MapPost("/api/power/sleep", (PowerAndCommandService svc) => { svc.SleepWorkstation(); return Results.Ok(new { ok = true }); });
app.MapPost("/api/power/restart", (PowerAndCommandService svc) => { svc.RestartWorkstation(); return Results.Ok(new { ok = true }); });
app.MapPost("/api/power/shutdown", (PowerAndCommandService svc) => { svc.ShutdownWorkstation(); return Results.Ok(new { ok = true }); });

app.MapPost("/api/power/wol", async (WolRequest req, PowerAndCommandService svc) =>
{
    try
    {
        await svc.SendWakeOnLanAsync(req.MacAddress, req.BroadcastIp);
        return Results.Ok(new { ok = true });
    }
    catch (Exception ex) { return Results.BadRequest(new { error = ex.Message }); }
});

app.MapPost("/api/command", async (CommandRequest req, PowerAndCommandService svc) =>
{
    try
    {
        var result = await svc.ExecutePowerShellAsync(req.Command, req.TimeoutSeconds ?? 30);
        return Results.Ok(result);
    }
    catch (Exception ex) { return Results.BadRequest(new { error = ex.Message }); }
});

// --- Remote Desktop ---
app.MapGet("/api/desktop/displays", (RemoteDesktopService desktop) => Results.Ok(desktop.GetDisplays()));

app.Map("/ws/desktop", async (HttpContext ctx, RemoteDesktopService desktop) =>
{
    if (!ctx.WebSockets.IsWebSocketRequest)
    {
        ctx.Response.StatusCode = 400;
        return;
    }

    int displayIndex = int.TryParse(ctx.Request.Query["display"], out var d) ? d : 0;
    int maxWidth = int.TryParse(ctx.Request.Query["width"], out var w) ? Math.Clamp(w, 480, 1920) : 1280;
    int quality = int.TryParse(ctx.Request.Query["quality"], out var q) ? Math.Clamp(q, 20, 90) : 55;
    int fps = int.TryParse(ctx.Request.Query["fps"], out var f) ? Math.Clamp(f, 2, 24) : 12;

    using var ws = await ctx.WebSockets.AcceptWebSocketAsync();
    using var linkedCts = CancellationTokenSource.CreateLinkedTokenSource(ctx.RequestAborted);
    var ct = linkedCts.Token;

    // Sender loop: streams JPEG screen frames as binary WebSocket messages
    var sendTask = Task.Run(async () =>
    {
        while (ws.State == WebSocketState.Open && !ct.IsCancellationRequested)
        {
            var sw = System.Diagnostics.Stopwatch.StartNew();
            try
            {
                var frame = desktop.CaptureJpegFrame(displayIndex, maxWidth, quality);
                await ws.SendAsync(frame, WebSocketMessageType.Binary, true, ct);
            }
            catch (OperationCanceledException) { break; }
            catch { await Task.Delay(250, ct); }

            int delayMs = Math.Max(15, (1000 / fps) - (int)sw.ElapsedMilliseconds);
            try { await Task.Delay(delayMs, ct); } catch { break; }
        }
    }, ct);

    // Receiver loop: processes mouse, keyboard, and stream setting updates
    var buffer = new byte[16 * 1024];
    try
    {
        while (ws.State == WebSocketState.Open && !ct.IsCancellationRequested)
        {
            var result = await ws.ReceiveAsync(buffer, ct);
            if (result.MessageType == WebSocketMessageType.Close) break;
            if (result.MessageType != WebSocketMessageType.Text) continue;

            var json = Encoding.UTF8.GetString(buffer, 0, result.Count);
            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;
            var type = root.TryGetProperty("type", out var tp) ? tp.GetString() ?? "" : "";

            switch (type)
            {
                case "mouse_move":
                    desktop.MoveMouseNormalized(
                        displayIndex,
                        root.GetProperty("x").GetDouble(),
                        root.GetProperty("y").GetDouble());
                    break;
                case "mouse_rel":
                    desktop.MoveMouseRelative(
                        root.GetProperty("dx").GetInt32(),
                        root.GetProperty("dy").GetInt32());
                    break;
                case "mouse_btn":
                    if (root.TryGetProperty("x", out var bx) && root.TryGetProperty("y", out var by))
                    {
                        desktop.MoveMouseNormalized(displayIndex, bx.GetDouble(), by.GetDouble());
                    }
                    desktop.MouseButton(
                        root.TryGetProperty("button", out var btn) ? btn.GetString() ?? "left" : "left",
                        root.TryGetProperty("action", out var act) ? act.GetString() ?? "click" : "click");
                    break;
                case "mouse_scroll":
                    desktop.MouseScroll(root.GetProperty("delta").GetInt32());
                    break;
                case "text":
                    desktop.SendUnicodeText(root.GetProperty("text").GetString() ?? "");
                    break;
                case "key":
                    desktop.SendVirtualKey(
                        (ushort)root.GetProperty("vk").GetInt32(),
                        root.TryGetProperty("action", out var ka) ? ka.GetString() ?? "press" : "press");
                    break;
                case "combo":
                    var vks = root.GetProperty("vks").EnumerateArray().Select(e => (ushort)e.GetInt32()).ToArray();
                    desktop.SendKeyCombo(vks);
                    break;
                case "config":
                    if (root.TryGetProperty("display", out var cd)) displayIndex = cd.GetInt32();
                    if (root.TryGetProperty("width", out var cw)) maxWidth = Math.Clamp(cw.GetInt32(), 480, 1920);
                    if (root.TryGetProperty("quality", out var cq)) quality = Math.Clamp(cq.GetInt32(), 20, 90);
                    if (root.TryGetProperty("fps", out var cf)) fps = Math.Clamp(cf.GetInt32(), 2, 24);
                    break;
            }
        }
    }
    catch { /* client disconnected */ }
    finally
    {
        linkedCts.Cancel();
        try { await sendTask; } catch { /* ignore */ }
    }
});

// Print startup banner
var cfg = configService.GetConfig();
var (lan, _) = configService.GetPrimaryNetworkInfo();
Console.WriteLine("============================================================");
Console.WriteLine("  ConnectPhone PC Agent v1.0 (VLESS + XTLS-Reality)");
Console.WriteLine($"  Local Setup & QR Dashboard : http://127.0.0.1:{cfg.AgentApiPort}");
Console.WriteLine($"  PC LAN VPN Endpoint        : {lan}:{cfg.VpnListenPort}");
Console.WriteLine($"  Reality SNI                : {cfg.RealitySni}");
Console.WriteLine("============================================================");

app.Run();

static bool ConstantTimeEquals(string a, string b)
{
    if (string.IsNullOrEmpty(a) || string.IsNullOrEmpty(b)) return false;
    var ba = Encoding.UTF8.GetBytes(a);
    var bb = Encoding.UTF8.GetBytes(b);
    return ba.Length == bb.Length && CryptographicOperations.FixedTimeEquals(ba, bb);
}

record MkdirRequest(string ParentDir, string FolderName);
record WolRequest(string MacAddress, string? BroadcastIp);
record CommandRequest(string Command, int? TimeoutSeconds);
