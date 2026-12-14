using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;

namespace ConnectPhone.Agent.Services;

public record DisplayInfo(int Index, int Left, int Top, int Width, int Height, bool IsPrimary);

public class RemoteDesktopService
{
    private static readonly ImageCodecInfo? JpegEncoder = ImageCodecInfo
        .GetImageEncoders()
        .FirstOrDefault(c => c.FormatID == ImageFormat.Jpeg.Guid);

    static RemoteDesktopService()
    {
        // Make process per-monitor DPI aware so screen capture and SendInput match physical pixels
        try { SetProcessDpiAwarenessContext(new IntPtr(-4)); } catch { /* ignore */ }
    }

    public List<DisplayInfo> GetDisplays()
    {
        var displays = new List<DisplayInfo>();
        int idx = 0;
        EnumDisplayMonitors(IntPtr.Zero, IntPtr.Zero, (IntPtr hMonitor, IntPtr hdcMonitor, ref RECT lprcMonitor, IntPtr dwData) =>
        {
            var mi = new MONITORINFO { cbSize = Marshal.SizeOf<MONITORINFO>() };
            if (GetMonitorInfo(hMonitor, ref mi))
            {
                displays.Add(new DisplayInfo(
                    Index: idx++,
                    Left: mi.rcMonitor.Left,
                    Top: mi.rcMonitor.Top,
                    Width: mi.rcMonitor.Right - mi.rcMonitor.Left,
                    Height: mi.rcMonitor.Bottom - mi.rcMonitor.Top,
                    IsPrimary: (mi.dwFlags & 1) != 0
                ));
            }
            return true;
        }, IntPtr.Zero);

        if (displays.Count == 0)
        {
            int w = GetSystemMetrics(0);
            int h = GetSystemMetrics(1);
            displays.Add(new DisplayInfo(0, 0, 0, Math.Max(w, 1280), Math.Max(h, 720), true));
        }

        return displays;
    }

    public byte[] CaptureJpegFrame(int displayIndex, int maxWidth = 1280, int quality = 55)
    {
        var displays = GetDisplays();
        var display = displayIndex >= 0 && displayIndex < displays.Count
            ? displays[displayIndex]
            : displays.FirstOrDefault(d => d.IsPrimary) ?? displays[0];

        int srcW = Math.Max(1, display.Width);
        int srcH = Math.Max(1, display.Height);

        using var rawBmp = new Bitmap(srcW, srcH, PixelFormat.Format24bppRgb);
        using (var g = Graphics.FromImage(rawBmp))
        {
            g.CopyFromScreen(display.Left, display.Top, 0, 0, new Size(srcW, srcH), CopyPixelOperation.SourceCopy);
            DrawCursorIfVisible(g, display.Left, display.Top);
        }

        int targetW = Math.Clamp(maxWidth, 320, srcW);
        int targetH = (int)Math.Round(srcH * ((double)targetW / srcW));

        Bitmap outputBmp = rawBmp;
        Bitmap? resized = null;
        try
        {
            if (targetW < srcW)
            {
                resized = new Bitmap(targetW, Math.Max(1, targetH), PixelFormat.Format24bppRgb);
                using var rg = Graphics.FromImage(resized);
                rg.InterpolationMode = InterpolationMode.Bilinear;
                rg.CompositingQuality = CompositingQuality.HighSpeed;
                rg.DrawImage(rawBmp, 0, 0, targetW, Math.Max(1, targetH));
                outputBmp = resized;
            }

            using var ms = new MemoryStream();
            if (JpegEncoder != null)
            {
                using var ep = new EncoderParameters(1);
                ep.Param[0] = new EncoderParameter(Encoder.Quality, Math.Clamp(quality, 15, 95));
                outputBmp.Save(ms, JpegEncoder, ep);
            }
            else
            {
                outputBmp.Save(ms, ImageFormat.Jpeg);
            }
            return ms.ToArray();
        }
        finally
        {
            resized?.Dispose();
        }
    }

    public void MoveMouseNormalized(int displayIndex, double normX, double normY)
    {
        var displays = GetDisplays();
        var d = displayIndex >= 0 && displayIndex < displays.Count
            ? displays[displayIndex]
            : displays.FirstOrDefault(x => x.IsPrimary) ?? displays[0];

        int absPixelX = d.Left + (int)Math.Round(Math.Clamp(normX, 0.0, 1.0) * (d.Width - 1));
        int absPixelY = d.Top + (int)Math.Round(Math.Clamp(normY, 0.0, 1.0) * (d.Height - 1));

        int vLeft = GetSystemMetrics(SM_XVIRTUALSCREEN);
        int vTop = GetSystemMetrics(SM_YVIRTUALSCREEN);
        int vWidth = Math.Max(1, GetSystemMetrics(SM_CXVIRTUALSCREEN));
        int vHeight = Math.Max(1, GetSystemMetrics(SM_CYVIRTUALSCREEN));

        int dx = (int)Math.Round(((absPixelX - vLeft) * 65535.0) / Math.Max(1, vWidth - 1));
        int dy = (int)Math.Round(((absPixelY - vTop) * 65535.0) / Math.Max(1, vHeight - 1));

        SendMouseInput(dx, dy, 0, MOUSEEVENTF_MOVE | MOUSEEVENTF_ABSOLUTE | MOUSEEVENTF_VIRTUALDESK);
    }

    public void MoveMouseRelative(int deltaX, int deltaY)
    {
        SendMouseInput(deltaX, deltaY, 0, MOUSEEVENTF_MOVE);
    }

    public void MouseButton(string button, string action)
    {
        uint downFlag = button.ToLowerInvariant() switch
        {
            "right" => MOUSEEVENTF_RIGHTDOWN,
            "middle" => MOUSEEVENTF_MIDDLEDOWN,
            _ => MOUSEEVENTF_LEFTDOWN
        };
        uint upFlag = button.ToLowerInvariant() switch
        {
            "right" => MOUSEEVENTF_RIGHTUP,
            "middle" => MOUSEEVENTF_MIDDLEUP,
            _ => MOUSEEVENTF_LEFTUP
        };

        switch (action.ToLowerInvariant())
        {
            case "down":
                SendMouseInput(0, 0, 0, downFlag);
                break;
            case "up":
                SendMouseInput(0, 0, 0, upFlag);
                break;
            case "double":
                SendMouseInput(0, 0, 0, downFlag);
                SendMouseInput(0, 0, 0, upFlag);
                Thread.Sleep(35);
                SendMouseInput(0, 0, 0, downFlag);
                SendMouseInput(0, 0, 0, upFlag);
                break;
            default:
                SendMouseInput(0, 0, 0, downFlag);
                SendMouseInput(0, 0, 0, upFlag);
                break;
        }
    }

    public void MouseScroll(int deltaY)
    {
        SendMouseInput(0, 0, deltaY, MOUSEEVENTF_WHEEL);
    }

    public void SendUnicodeText(string text)
    {
        if (string.IsNullOrEmpty(text)) return;
        var inputs = new List<INPUT>(text.Length * 2);
        foreach (char ch in text)
        {
            if (ch == '\r') continue;
            if (ch == '\n')
            {
                inputs.Add(MakeKeyInput(0x0D, 0, 0));
                inputs.Add(MakeKeyInput(0x0D, 0, KEYEVENTF_KEYUP));
                continue;
            }
            inputs.Add(MakeKeyInput(0, ch, KEYEVENTF_UNICODE));
            inputs.Add(MakeKeyInput(0, ch, KEYEVENTF_UNICODE | KEYEVENTF_KEYUP));
        }

        if (inputs.Count > 0)
        {
            var arr = inputs.ToArray();
            SendInput((uint)arr.Length, arr, Marshal.SizeOf<INPUT>());
        }
    }

    public void SendVirtualKey(ushort vk, string action)
    {
        var list = new List<INPUT>();
        uint ext = IsExtendedKey(vk) ? KEYEVENTF_EXTENDEDKEY : 0u;
        switch (action.ToLowerInvariant())
        {
            case "down":
                list.Add(MakeKeyInput(vk, 0, ext));
                break;
            case "up":
                list.Add(MakeKeyInput(vk, 0, ext | KEYEVENTF_KEYUP));
                break;
            default:
                list.Add(MakeKeyInput(vk, 0, ext));
                list.Add(MakeKeyInput(vk, 0, ext | KEYEVENTF_KEYUP));
                break;
        }
        var arr = list.ToArray();
        SendInput((uint)arr.Length, arr, Marshal.SizeOf<INPUT>());
    }

    public void SendKeyCombo(ushort[] vks)
    {
        if (vks.Length == 0) return;
        var list = new List<INPUT>(vks.Length * 2);
        foreach (var vk in vks)
        {
            uint ext = IsExtendedKey(vk) ? KEYEVENTF_EXTENDEDKEY : 0u;
            list.Add(MakeKeyInput(vk, 0, ext));
        }
        for (int i = vks.Length - 1; i >= 0; i--)
        {
            uint ext = IsExtendedKey(vks[i]) ? KEYEVENTF_EXTENDEDKEY : 0u;
            list.Add(MakeKeyInput(vks[i], 0, ext | KEYEVENTF_KEYUP));
        }
        var arr = list.ToArray();
        SendInput((uint)arr.Length, arr, Marshal.SizeOf<INPUT>());
    }

    private static bool IsExtendedKey(ushort vk) => vk is 0x21 or 0x22 or 0x23 or 0x24 or 0x25 or 0x26 or 0x27 or 0x28 or 0x2D or 0x2E or 0x5B or 0x5C;

    private static void DrawCursorIfVisible(Graphics g, int originX, int originY)
    {
        try
        {
            var ci = new CURSORINFO { cbSize = Marshal.SizeOf<CURSORINFO>() };
            if (GetCursorInfo(out ci) && (ci.flags & 1) != 0)
            {
                int cx = ci.ptScreenPos.X - originX;
                int cy = ci.ptScreenPos.Y - originY;
                using var pen = new Pen(Color.White, 2);
                using var brush = new SolidBrush(Color.FromArgb(220, 30, 144, 255));
                var pts = new[]
                {
                    new Point(cx, cy),
                    new Point(cx, cy + 16),
                    new Point(cx + 5, cy + 12),
                    new Point(cx + 12, cy + 12)
                };
                g.FillPolygon(brush, pts);
                g.DrawPolygon(pen, pts);
            }
        }
        catch { /* ignore cursor drawing errors */ }
    }

    private static void SendMouseInput(int dx, int dy, int mouseData, uint flags)
    {
        var input = new INPUT
        {
            type = INPUT_MOUSE,
            u = new InputUnion
            {
                mi = new MOUSEINPUT
                {
                    dx = dx,
                    dy = dy,
                    mouseData = unchecked((uint)mouseData),
                    dwFlags = flags,
                    time = 0,
                    dwExtraInfo = IntPtr.Zero
                }
            }
        };
        var arr = new[] { input };
        SendInput(1, arr, Marshal.SizeOf<INPUT>());
    }

    private static INPUT MakeKeyInput(ushort vk, ushort scan, uint flags) => new()
    {
        type = INPUT_KEYBOARD,
        u = new InputUnion
        {
            ki = new KEYBDINPUT
            {
                wVk = vk,
                wScan = scan,
                dwFlags = flags,
                time = 0,
                dwExtraInfo = IntPtr.Zero
            }
        }
    };

    private const int SM_XVIRTUALSCREEN = 76;
    private const int SM_YVIRTUALSCREEN = 77;
    private const int SM_CXVIRTUALSCREEN = 78;
    private const int SM_CYVIRTUALSCREEN = 79;

    private const uint INPUT_MOUSE = 0;
    private const uint INPUT_KEYBOARD = 1;

    private const uint MOUSEEVENTF_MOVE = 0x0001;
    private const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
    private const uint MOUSEEVENTF_LEFTUP = 0x0004;
    private const uint MOUSEEVENTF_RIGHTDOWN = 0x0008;
    private const uint MOUSEEVENTF_RIGHTUP = 0x0010;
    private const uint MOUSEEVENTF_MIDDLEDOWN = 0x0020;
    private const uint MOUSEEVENTF_MIDDLEUP = 0x0040;
    private const uint MOUSEEVENTF_WHEEL = 0x0800;
    private const uint MOUSEEVENTF_VIRTUALDESK = 0x4000;
    private const uint MOUSEEVENTF_ABSOLUTE = 0x8000;

    private const uint KEYEVENTF_EXTENDEDKEY = 0x0001;
    private const uint KEYEVENTF_KEYUP = 0x0002;
    private const uint KEYEVENTF_UNICODE = 0x0004;

    private delegate bool MonitorEnumProc(IntPtr hMonitor, IntPtr hdcMonitor, ref RECT lprcMonitor, IntPtr dwData);

    [StructLayout(LayoutKind.Sequential)]
    private struct RECT { public int Left, Top, Right, Bottom; }

    [StructLayout(LayoutKind.Sequential)]
    private struct POINT { public int X, Y; }

    [StructLayout(LayoutKind.Sequential)]
    private struct MONITORINFO
    {
        public int cbSize;
        public RECT rcMonitor;
        public RECT rcWork;
        public uint dwFlags;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct CURSORINFO
    {
        public int cbSize;
        public uint flags;
        public IntPtr hCursor;
        public POINT ptScreenPos;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct INPUT
    {
        public uint type;
        public InputUnion u;
    }

    [StructLayout(LayoutKind.Explicit)]
    private struct InputUnion
    {
        [FieldOffset(0)] public MOUSEINPUT mi;
        [FieldOffset(0)] public KEYBDINPUT ki;
        [FieldOffset(0)] public HARDWAREINPUT hi;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MOUSEINPUT
    {
        public int dx;
        public int dy;
        public uint mouseData;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct KEYBDINPUT
    {
        public ushort wVk;
        public ushort wScan;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct HARDWAREINPUT
    {
        public uint uMsg;
        public ushort wParamL;
        public ushort wParamH;
    }

    [DllImport("user32.dll")]
    private static extern bool EnumDisplayMonitors(IntPtr hdc, IntPtr lprcClip, MonitorEnumProc lpfnEnum, IntPtr dwData);

    [DllImport("user32.dll")]
    private static extern bool GetMonitorInfo(IntPtr hMonitor, ref MONITORINFO lpmi);

    [DllImport("user32.dll")]
    private static extern int GetSystemMetrics(int nIndex);

    [DllImport("user32.dll")]
    private static extern bool GetCursorInfo(out CURSORINFO pci);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [DllImport("user32.dll")]
    private static extern bool SetProcessDpiAwarenessContext(IntPtr value);
}
