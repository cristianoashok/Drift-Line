namespace Steadfast.Core;

public enum UnlockState
{
    LOCKED,
    COUNTDOWN,
    UNLOCK_WINDOW_OPEN
}

public readonly record struct ClockSample(long WallMs, long MonoMs, long? NetMs = null);

/// <summary>
/// Tamper-resistant 48h delayed unlock state machine matching shared/SPEC.md.
/// </summary>
public sealed class UnlockStateMachine
{
    public const long DefaultDelayMs = 48L * 3600L * 1000L;
    public const long DefaultWindowMs = 15L * 60L * 1000L;

    public UnlockState State { get; private set; } = UnlockState.LOCKED;
    public long DelayMs { get; private set; }
    public long WindowMs { get; }
    public bool PauseCountdownOnHighRisk { get; }
    public long RemainingMs { get; private set; }
    public ClockSample? LastSample { get; private set; }

    public UnlockStateMachine(
        long delayMs = DefaultDelayMs,
        long windowMs = DefaultWindowMs,
        bool pauseCountdownOnHighRisk = true)
    {
        DelayMs = delayMs;
        WindowMs = windowMs;
        PauseCountdownOnHighRisk = pauseCountdownOnHighRisk;
    }

    private long ComputeTrustedDelta(ClockSample sample)
    {
        if (LastSample is not { } prev) return 0L;
        if (sample.MonoMs >= prev.MonoMs)
        {
            return sample.MonoMs - prev.MonoMs;
        }
        if (prev.NetMs is { } prevNet && sample.NetMs is { } currNet && currNet > prevNet)
        {
            return currNet - prevNet;
        }
        return 0L;
    }

    public void Tick(ClockSample sample, bool highRiskActive = false)
    {
        long delta = ComputeTrustedDelta(sample);
        LastSample = sample;
        if (delta <= 0L) return;

        switch (State)
        {
            case UnlockState.LOCKED:
                break;
            case UnlockState.COUNTDOWN:
                if (highRiskActive && PauseCountdownOnHighRisk) return;
                if (delta < RemainingMs)
                {
                    RemainingMs -= delta;
                }
                else
                {
                    long overflow = delta - RemainingMs;
                    if (overflow >= WindowMs)
                    {
                        State = UnlockState.LOCKED;
                        RemainingMs = 0L;
                    }
                    else
                    {
                        State = UnlockState.UNLOCK_WINDOW_OPEN;
                        RemainingMs = WindowMs - overflow;
                    }
                }
                break;
            case UnlockState.UNLOCK_WINDOW_OPEN:
                if (delta >= RemainingMs)
                {
                    State = UnlockState.LOCKED;
                    RemainingMs = 0L;
                }
                else
                {
                    RemainingMs -= delta;
                }
                break;
        }
    }

    public void RequestUnlock(ClockSample sample, bool highRiskActive = false)
    {
        Tick(sample, highRiskActive);
        if (State == UnlockState.LOCKED)
        {
            State = UnlockState.COUNTDOWN;
            RemainingMs = DelayMs;
            LastSample = sample;
        }
    }

    public void CancelUnlock(ClockSample sample)
    {
        LastSample = sample;
        if (State is UnlockState.COUNTDOWN or UnlockState.UNLOCK_WINDOW_OPEN)
        {
            State = UnlockState.LOCKED;
            RemainingMs = 0L;
        }
    }

    public bool CanLoosen(ClockSample sample, bool highRiskActive = false)
    {
        Tick(sample, highRiskActive);
        return State == UnlockState.UNLOCK_WINDOW_OPEN;
    }

    public bool ApplyStrictDelay(long newDelayMs)
    {
        if (newDelayMs >= DelayMs)
        {
            DelayMs = newDelayMs;
            return true;
        }
        return false;
    }

    public bool ReduceDelay(ClockSample sample, long newDelayMs, bool highRiskActive = false)
    {
        if (newDelayMs >= DelayMs)
        {
            DelayMs = newDelayMs;
            return true;
        }
        if (!CanLoosen(sample, highRiskActive)) return false;
        DelayMs = Math.Max(1000L, newDelayMs);
        return true;
    }
}
