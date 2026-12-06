using System.IO.Compression;

namespace Steadfast.Core;

public sealed class DomainMatcher
{
    public const string CloudflareFamilyPrimary = "1.1.1.3";
    public const string CloudflareFamilySecondary = "1.0.0.3";
    public const string GoogleSafeSearchIp = "216.239.38.120";
    public const string BingStrictIp = "204.79.197.220";
    public const string DuckDuckGoSafeIp = "52.142.124.215";
    public const string YoutubeRestrictIp = "216.239.38.120";

    private static readonly HashSet<string> YoutubeHosts = new(StringComparer.Ordinal)
    {
        "www.youtube.com",
        "m.youtube.com",
        "youtubei.googleapis.com",
        "youtube.googleapis.com",
        "www.youtube-nocookie.com"
    };

    private readonly HashSet<string> _blocked = new(StringComparer.Ordinal);

    public DomainMatcher(IEnumerable<string>? domains = null)
    {
        if (domains is null) return;
        foreach (string d in domains) AddDomain(d);
    }

    public int Count => _blocked.Count;

    public void AddDomain(string domain)
    {
        string norm = Normalize(domain);
        if (norm.Length > 0) _blocked.Add(norm);
    }

    public bool IsBlocked(string host)
    {
        string norm = Normalize(host);
        if (norm.Length == 0) return false;
        if (_blocked.Contains(norm)) return true;

        int idx = norm.IndexOf('.');
        while (idx != -1)
        {
            string suffix = norm[(idx + 1)..];
            if (_blocked.Contains(suffix)) return true;
            idx = norm.IndexOf('.', idx + 1);
        }
        return false;
    }

    public string? SafeSearchIpv4Override(string host, bool enforceYoutubeRestricted)
    {
        string norm = Normalize(host);
        return norm switch
        {
            "www.google.com" or "google.com" => GoogleSafeSearchIp,
            "www.bing.com" or "bing.com" => BingStrictIp,
            "duckduckgo.com" or "www.duckduckgo.com" => DuckDuckGoSafeIp,
            _ when enforceYoutubeRestricted && YoutubeHosts.Contains(norm) => YoutubeRestrictIp,
            _ => null
        };
    }

    public static string Normalize(string host) => host.Trim().TrimEnd('.').ToLowerInvariant();

    public static DomainMatcher FromGzipFile(string path)
    {
        using FileStream fs = File.OpenRead(path);
        using GZipStream gz = new(fs, CompressionMode.Decompress);
        using StreamReader reader = new(gz);
        List<string> domains = [];
        while (reader.ReadLine() is { } line)
        {
            string trimmed = line.Trim();
            if (trimmed.Length > 0 && !trimmed.StartsWith('#'))
            {
                domains.Add(trimmed);
            }
        }
        return new DomainMatcher(domains);
    }
}
