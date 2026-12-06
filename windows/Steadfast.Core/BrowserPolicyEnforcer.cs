using System.Runtime.Versioning;
using Microsoft.Win32;

namespace Steadfast.Core;

/// <summary>
/// Enforces Chrome & Edge browser policies to block DoH bypass and Incognito/InPrivate modes.
/// Must be executed from an elevated/SYSTEM Windows service.
/// </summary>
[SupportedOSPlatform("windows")]
public static class BrowserPolicyEnforcer
{
    public static void ApplyStrictPolicies()
    {
        // Google Chrome
        using (RegistryKey? chrome = Registry.LocalMachine.CreateSubKey(@"SOFTWARE\Policies\Google\Chrome"))
        {
            chrome?.SetValue("DnsOverHttpsMode", "off", RegistryValueKind.String);
            chrome?.SetValue("IncognitoModeAvailability", 1, RegistryValueKind.DWord);
        }

        // Microsoft Edge
        using (RegistryKey? edge = Registry.LocalMachine.CreateSubKey(@"SOFTWARE\Policies\Microsoft\Edge"))
        {
            edge?.SetValue("DnsOverHttpsMode", "off", RegistryValueKind.String);
            edge?.SetValue("InPrivateModeAvailability", 1, RegistryValueKind.DWord);
        }
    }
}
