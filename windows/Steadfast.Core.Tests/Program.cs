using System.Text.Json;
using Steadfast.Core;

string? vectorPath = new[]
{
    Path.GetFullPath(Path.Combine(AppContext.BaseDirectory, "..", "..", "..", "..", "..", "shared", "unlock", "unlock_spec_vectors.json")),
    Path.GetFullPath(Path.Combine(Directory.GetCurrentDirectory(), "..", "shared", "unlock", "unlock_spec_vectors.json")),
    Path.GetFullPath(Path.Combine(Directory.GetCurrentDirectory(), "..", "..", "shared", "unlock", "unlock_spec_vectors.json"))
}.FirstOrDefault(File.Exists);

if (vectorPath is null)
{
    throw new FileNotFoundException("Could not locate shared/unlock/unlock_spec_vectors.json");
}

using JsonDocument doc = JsonDocument.Parse(File.ReadAllText(vectorPath));
JsonElement cases = doc.RootElement.GetProperty("cases");
int caseCount = 0;

foreach (JsonElement c in cases.EnumerateArray())
{
    string name = c.GetProperty("name").GetString()!;
    JsonElement cfg = c.GetProperty("initialConfig");
    UnlockStateMachine sm = new(
        delayMs: cfg.GetProperty("delayMs").GetInt64(),
        windowMs: cfg.GetProperty("windowMs").GetInt64(),
        pauseCountdownOnHighRisk: cfg.GetProperty("pauseCountdownOnHighRisk").GetBoolean()
    );

    int stepIdx = 0;
    foreach (JsonElement step in c.GetProperty("steps").EnumerateArray())
    {
        long wallMs = step.GetProperty("wallMs").GetInt64();
        long monoMs = step.GetProperty("monoMs").GetInt64();
        long? netMs = step.TryGetProperty("netMs", out JsonElement netProp) ? netProp.GetInt64() : null;
        bool highRisk = step.TryGetProperty("highRiskActive", out JsonElement hrProp) && hrProp.GetBoolean();
        ClockSample sample = new(wallMs, monoMs, netMs);
        string action = step.GetProperty("action").GetString()!;

        bool? allowed = null;
        switch (action)
        {
            case "CAN_LOOSEN":
                allowed = sm.CanLoosen(sample, highRisk);
                break;
            case "APPLY_STRICT":
                allowed = sm.ApplyStrictDelay(step.GetProperty("newDelayMs").GetInt64());
                break;
            case "REDUCE_DELAY":
                allowed = sm.ReduceDelay(sample, step.GetProperty("newDelayMs").GetInt64(), highRisk);
                break;
            case "REQUEST_UNLOCK":
                sm.RequestUnlock(sample, highRisk);
                break;
            case "CANCEL_UNLOCK":
                sm.CancelUnlock(sample);
                break;
            case "TICK":
                sm.Tick(sample, highRisk);
                break;
            default:
                throw new InvalidOperationException($"Unknown action {action}");
        }

        if (step.TryGetProperty("expectAllowed", out JsonElement expAllowed) && allowed != expAllowed.GetBoolean())
        {
            throw new Exception($"{name} step {stepIdx}: expected allowed={expAllowed.GetBoolean()}, got {allowed}");
        }
        if (step.TryGetProperty("expectState", out JsonElement expState) && sm.State.ToString() != expState.GetString())
        {
            throw new Exception($"{name} step {stepIdx}: expected state={expState.GetString()}, got {sm.State}");
        }
        if (step.TryGetProperty("expectRemainingMs", out JsonElement expRem) && sm.RemainingMs != expRem.GetInt64())
        {
            throw new Exception($"{name} step {stepIdx}: expected remaining={expRem.GetInt64()}, got {sm.RemainingMs}");
        }
        if (step.TryGetProperty("expectDelayMs", out JsonElement expDelay) && sm.DelayMs != expDelay.GetInt64())
        {
            throw new Exception($"{name} step {stepIdx}: expected delay={expDelay.GetInt64()}, got {sm.DelayMs}");
        }
        stepIdx++;
    }
    caseCount++;
}

// Verify DomainMatcher C# implementation
DomainMatcher matcher = new(["xvideos.com", "dns.google"]);
if (!matcher.IsBlocked("cdn.xvideos.com") || matcher.IsBlocked("google.com"))
{
    throw new Exception("DomainMatcher failed subdomain check");
}

Console.WriteLine($"C# Steadfast.Core verified: {caseCount} unlock spec vectors + DomainMatcher tests passed!");
