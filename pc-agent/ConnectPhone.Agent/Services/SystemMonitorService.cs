using System.Net.NetworkInformation;
using System.Runtime.InteropServices;

namespace ConnectPhone.Agent.Services;

public record DiskMetric(string Name, string Label, long TotalBytes, long FreeBytes, double UsedPercent);

public record SystemMetrics(
    string MachineName,
    string OsVersion,
    double CpuPercent,
    long MemoryTotalBytes,
    long MemoryUsedBytes,
    double MemoryUsedPercent,
    long UptimeSeconds,
    long NetRxBytesPerSec,
    long NetTxBytesPerSec,
    bool HasBattery,
    int BatteryPercent,
    bool IsCharging,
    List<DiskMetric> Disks,
    DateTime TimestampUtc
);

public class SystemMonitorService
{
    private readonly object _lock = new();
    private ulong _prevIdle;
    private ulong _prevKernel;
    private ulong _prevUser;
    private bool _hasCpuSample;

    private long _prevRxBytes;
    private long _prevTxBytes;
    private DateTime _prevNetTime = DateTime.MinValue;

    public SystemMonitorService()
    {
        // Prime initial CPU and network counters
        SampleCpuPercent();
        SampleNetworkSpeed();
    }

    public SystemMetrics GetMetrics()
    {
        var cpu = SampleCpuPercent();
        var (memTotal, memUsed, memPercent) = GetMemoryInfo();
        var (rxRate, txRate) = SampleNetworkSpeed();
        var (hasBattery, batteryPct, isCharging) = GetBatteryInfo();
        var disks = GetDiskInfo();

        return new SystemMetrics(
            MachineName: Environment.MachineName,
            OsVersion: RuntimeInformation.OSDescription,
            CpuPercent: Math.Round(cpu, 1),
            MemoryTotalBytes: memTotal,
            MemoryUsedBytes: memUsed,
            MemoryUsedPercent: Math.Round(memPercent, 1),
            UptimeSeconds: Environment.TickCount64 / 1000,
            NetRxBytesPerSec: rxRate,
            NetTxBytesPerSec: txRate,
            HasBattery: hasBattery,
            BatteryPercent: batteryPct,
            IsCharging: isCharging,
            Disks: disks,
            TimestampUtc: DateTime.UtcNow
        );
    }

    private double SampleCpuPercent()
    {
        lock (_lock)
        {
            if (!GetSystemTimes(out var idleFt, out var kernelFt, out var userFt))
                return 0.0;

            var idle = ToUInt64(idleFt);
            var kernel = ToUInt64(kernelFt);
            var user = ToUInt64(userFt);

            if (!_hasCpuSample)
            {
                _prevIdle = idle;
                _prevKernel = kernel;
                _prevUser = user;
                _hasCpuSample = true;
                return 0.0;
            }

            var idleDelta = idle - _prevIdle;
            var kernelDelta = kernel - _prevKernel;
            var userDelta = user - _prevUser;
            var total = kernelDelta + userDelta;

            _prevIdle = idle;
            _prevKernel = kernel;
            _prevUser = user;

            if (total == 0) return 0.0;
            var busy = total > idleDelta ? total - idleDelta : 0;
            return Math.Clamp((double)busy / total * 100.0, 0.0, 100.0);
        }
    }

    private (long Total, long Used, double Percent) GetMemoryInfo()
    {
        var mem = new MEMORYSTATUSEX { dwLength = (uint)Marshal.SizeOf<MEMORYSTATUSEX>() };
        if (!GlobalMemoryStatusEx(ref mem))
            return (0, 0, 0);

        long total = (long)mem.ullTotalPhys;
        long avail = (long)mem.ullAvailPhys;
        long used = Math.Max(0, total - avail);
        double pct = total > 0 ? (double)used / total * 100.0 : 0.0;
        return (total, used, pct);
    }

    private (long RxPerSec, long TxPerSec) SampleNetworkSpeed()
    {
        lock (_lock)
        {
            long rx = 0, tx = 0;
            try
            {
                foreach (var nic in NetworkInterface.GetAllNetworkInterfaces())
                {
                    if (nic.OperationalStatus != OperationalStatus.Up) continue;
                    if (nic.NetworkInterfaceType == NetworkInterfaceType.Loopback) continue;
                    var stats = nic.GetIPv4Statistics();
                    rx += stats.BytesReceived;
                    tx += stats.BytesSent;
                }
            }
            catch { /* ignore */ }

            var now = DateTime.UtcNow;
            if (_prevNetTime == DateTime.MinValue)
            {
                _prevRxBytes = rx;
                _prevTxBytes = tx;
                _prevNetTime = now;
                return (0, 0);
            }

            var elapsed = (now - _prevNetTime).TotalSeconds;
            if (elapsed < 0.2) return (0, 0);

            long rxRate = (long)Math.Max(0, (rx - _prevRxBytes) / elapsed);
            long txRate = (long)Math.Max(0, (tx - _prevTxBytes) / elapsed);

            _prevRxBytes = rx;
            _prevTxBytes = tx;
            _prevNetTime = now;
            return (rxRate, txRate);
        }
    }

    private static (bool HasBattery, int Percent, bool IsCharging) GetBatteryInfo()
    {
        if (!GetSystemPowerStatus(out var status))
            return (false, 100, true);

        bool noBattery = (status.BatteryFlag & 128) != 0 || status.BatteryLifePercent == 255;
        if (noBattery)
            return (false, 100, true);

        return (true, status.BatteryLifePercent, status.ACLineStatus == 1);
    }

    private static List<DiskMetric> GetDiskInfo()
    {
        var list = new List<DiskMetric>();
        foreach (var d in DriveInfo.GetDrives())
        {
            try
            {
                if (!d.IsReady || d.DriveType is not (DriveType.Fixed or DriveType.Removable))
                    continue;
                long total = d.TotalSize;
                long free = d.AvailableFreeSpace;
                double usedPct = total > 0 ? (double)(total - free) / total * 100.0 : 0.0;
                list.Add(new DiskMetric(
                    d.Name,
                    string.IsNullOrWhiteSpace(d.VolumeLabel) ? d.DriveType.ToString() : d.VolumeLabel,
                    total,
                    free,
                    Math.Round(usedPct, 1)
                ));
            }
            catch { /* ignore inaccessible drives */ }
        }
        return list;
    }

    private static ulong ToUInt64(FILETIME ft) => ((ulong)ft.dwHighDateTime << 32) | ft.dwLowDateTime;

    [StructLayout(LayoutKind.Sequential)]
    private struct FILETIME
    {
        public uint dwLowDateTime;
        public uint dwHighDateTime;
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Auto)]
    private struct MEMORYSTATUSEX
    {
        public uint dwLength;
        public uint dwMemoryLoad;
        public ulong ullTotalPhys;
        public ulong ullAvailPhys;
        public ulong ullTotalPageFile;
        public ulong ullAvailPageFile;
        public ulong ullTotalVirtual;
        public ulong ullAvailVirtual;
        public ulong ullAvailExtendedVirtual;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct SYSTEM_POWER_STATUS
    {
        public byte ACLineStatus;
        public byte BatteryFlag;
        public byte BatteryLifePercent;
        public byte SystemStatusFlag;
        public int BatteryLifeTime;
        public int BatteryFullLifeTime;
    }

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool GetSystemTimes(out FILETIME lpIdleTime, out FILETIME lpKernelTime, out FILETIME lpUserTime);

    [DllImport("kernel32.dll", CharSet = CharSet.Auto, SetLastError = true)]
    private static extern bool GlobalMemoryStatusEx(ref MEMORYSTATUSEX lpBuffer);

    [DllImport("kernel32.dll", SetLastError = true)]
    private static extern bool GetSystemPowerStatus(out SYSTEM_POWER_STATUS lpSystemPowerStatus);
}
