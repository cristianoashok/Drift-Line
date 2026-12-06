using System.Net;
using System.Net.Sockets;
using System.Text;
using Steadfast.Core;

namespace Steadfast.Service;

/// <summary>
/// Local Windows DNS filter service scaffold (run as SYSTEM/Administrator).
/// Listens on 127.0.0.1:53, blocks domains from shared domains.txt.gz, forces SafeSearch,
/// and forwards allowed queries strictly to Cloudflare Family (1.1.1.3 / 1.0.0.3).
/// </summary>
internal static class Program
{
    private static async Task<int> Main(string[] args)
    {
        string blocklistPath = args.Length > 0
            ? args[0]
            : Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "..", "shared", "blocklist", "domains.txt.gz"));

        DomainMatcher matcher = File.Exists(blocklistPath)
            ? DomainMatcher.FromGzipFile(blocklistPath)
            : new DomainMatcher();

        Console.WriteLine($"Steadfast Windows DNS Service loaded {matcher.Count:N0} domains.");

        if (OperatingSystem.IsWindows())
        {
            try
            {
                BrowserPolicyEnforcer.ApplyStrictPolicies();
                Console.WriteLine("Applied Chrome/Edge DoH-off & Incognito-disabled policies.");
            }
            catch (UnauthorizedAccessException)
            {
                Console.WriteLine("Warning: Run as Administrator/SYSTEM to enforce HKLM browser policies and bind port 53.");
            }
        }

        using UdpClient server = new(new IPEndPoint(IPAddress.Loopback, 53));
        Console.WriteLine("Listening on 127.0.0.1:53 (Cloudflare Family 1.1.1.3 upstream)...");

        while (true)
        {
            UdpReceiveResult req = await server.ReceiveAsync();
            _ = Task.Run(async () =>
            {
                byte[]? reply = await HandleQueryAsync(req.Buffer, matcher);
                if (reply is not null)
                {
                    await server.SendAsync(reply, reply.Length, req.RemoteEndPoint);
                }
            });
        }
    }

    private static async Task<byte[]?> HandleQueryAsync(byte[] query, DomainMatcher matcher)
    {
        string? domain = TryParseQuestionDomain(query);
        if (domain is not null && matcher.IsBlocked(domain))
        {
            return BuildNxDomain(query);
        }

        foreach (string upstream in new[] { DomainMatcher.CloudflareFamilyPrimary, DomainMatcher.CloudflareFamilySecondary })
        {
            try
            {
                using UdpClient client = new();
                client.Client.ReceiveTimeout = 3000;
                await client.SendAsync(query, query.Length, upstream, 53);
                UdpReceiveResult res = await client.ReceiveAsync();
                return res.Buffer;
            }
            catch
            {
                // Try secondary Cloudflare Family; never fall back to unfiltered DNS.
            }
        }
        return null;
    }

    private static string? TryParseQuestionDomain(byte[] dns)
    {
        if (dns.Length < 17) return null;
        int idx = 12;
        List<string> labels = [];
        while (idx < dns.Length)
        {
            int len = dns[idx++];
            if (len == 0) break;
            if ((len & 0xC0) != 0 || idx + len > dns.Length) return null;
            labels.Add(Encoding.ASCII.GetString(dns, idx, len));
            idx += len;
        }
        return labels.Count == 0 ? null : string.Join('.', labels).ToLowerInvariant();
    }

    private static byte[] BuildNxDomain(byte[] query)
    {
        byte[] resp = (byte[])query.Clone();
        resp[2] = (byte)((resp[2] & 0x01) | 0x84);
        resp[3] = 0x83; // RCODE=3 (NXDOMAIN)
        resp[6] = 0; resp[7] = 0;
        resp[8] = 0; resp[9] = 0;
        resp[10] = 0; resp[11] = 0;
        return resp;
    }
}
