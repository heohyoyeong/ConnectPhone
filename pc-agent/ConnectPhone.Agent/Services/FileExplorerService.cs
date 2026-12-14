namespace ConnectPhone.Agent.Services;

public record DriveEntry(string Path, string Label, long TotalBytes, long FreeBytes);

public record FileEntry(
    string Name,
    string FullPath,
    bool IsDirectory,
    long SizeBytes,
    DateTime LastModifiedUtc
);

public record DirectoryListing(
    string CurrentPath,
    string? ParentPath,
    List<FileEntry> Entries
);

public class FileExplorerService
{
    public List<DriveEntry> GetDrives()
    {
        var drives = new List<DriveEntry>();
        foreach (var d in DriveInfo.GetDrives())
        {
            try
            {
                if (!d.IsReady) continue;
                drives.Add(new DriveEntry(
                    d.RootDirectory.FullName,
                    string.IsNullOrWhiteSpace(d.VolumeLabel) ? d.DriveType.ToString() : d.VolumeLabel,
                    d.TotalSize,
                    d.AvailableFreeSpace
                ));
            }
            catch { /* skip inaccessible */ }
        }
        return drives;
    }

    public DirectoryListing ListDirectory(string? path)
    {
        var target = string.IsNullOrWhiteSpace(path)
            ? Environment.GetFolderPath(Environment.SpecialFolder.UserProfile)
            : Path.GetFullPath(path);

        if (!Directory.Exists(target))
            throw new DirectoryNotFoundException($"Directory not found: {target}");

        var dirInfo = new DirectoryInfo(target);
        var entries = new List<FileEntry>();

        try
        {
            foreach (var sub in dirInfo.EnumerateDirectories())
            {
                try
                {
                    if ((sub.Attributes & FileAttributes.System) != 0 && (sub.Attributes & FileAttributes.Hidden) != 0)
                        continue;
                    entries.Add(new FileEntry(
                        sub.Name,
                        sub.FullName,
                        true,
                        0,
                        sub.LastWriteTimeUtc
                    ));
                }
                catch { /* skip restricted folders */ }
            }
        }
        catch (UnauthorizedAccessException)
        {
            throw new UnauthorizedAccessException($"Access denied to {target}");
        }

        foreach (var file in dirInfo.EnumerateFiles())
        {
            try
            {
                if ((file.Attributes & FileAttributes.System) != 0 && (file.Attributes & FileAttributes.Hidden) != 0)
                    continue;
                entries.Add(new FileEntry(
                    file.Name,
                    file.FullName,
                    false,
                    file.Length,
                    file.LastWriteTimeUtc
                ));
            }
            catch { /* skip restricted files */ }
        }

        var sorted = entries
            .OrderByDescending(e => e.IsDirectory)
            .ThenBy(e => e.Name, StringComparer.OrdinalIgnoreCase)
            .ToList();

        return new DirectoryListing(
            CurrentPath: dirInfo.FullName,
            ParentPath: dirInfo.Parent?.FullName,
            Entries: sorted
        );
    }

    public string ResolveExistingFile(string path)
    {
        var full = Path.GetFullPath(path);
        if (!File.Exists(full))
            throw new FileNotFoundException($"File not found: {full}");
        return full;
    }

    public string CreateDirectory(string parentDir, string folderName)
    {
        var safeName = Path.GetFileName(folderName.Trim());
        if (string.IsNullOrWhiteSpace(safeName))
            throw new ArgumentException("Invalid folder name");
        var dest = Path.Combine(Path.GetFullPath(parentDir), safeName);
        Directory.CreateDirectory(dest);
        return dest;
    }

    public void DeleteEntry(string path)
    {
        var full = Path.GetFullPath(path);
        if (File.Exists(full))
        {
            File.Delete(full);
        }
        else if (Directory.Exists(full))
        {
            Directory.Delete(full, recursive: false);
        }
        else
        {
            throw new FileNotFoundException($"Path not found: {full}");
        }
    }
}
