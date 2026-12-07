# On-device test checklist

Run this after each pull + install. Each test says what to do, what you should
see, and which log line proves it. Logs: phone app → **Logs** tab (tap
**Refresh**; **Pull Watch Logs** for the watch side).

Report back with: test number, PASS / FAIL, and any surprising log lines.

## A. Shield (phone porn blocker)

| # | Do this | Expected | Proof in Logs |
|---|---|---|---|
| A1 | Shield tab → turn shield on | Key icon in status bar; "Steadfast Shield Active" notification | `VPN: Loaded 128697 blocked domains` (about 128k, not 23) and `VPN interface established` |
| A2 | Open pornhub.com in Chrome | Page fails to load | — |
| A3 | Open reddit.com, google.com, youtube.com | All load normally | — |
| A4 | Google image search for something adult | Results filtered (SafeSearch) | — |
| A5 | Swipe down → quick settings → disconnect the VPN | **Known gap:** shield turns off and stays off | Note how it was turned off |
| A6 | Reboot the phone, don't open the app | **Known gap:** shield doesn't come back | Key icon missing after reboot |
| A7 | On Wi-Fi at home, open google.com and search | SafeSearch still on? (may fail on IPv6 networks) | — |

## B. Unlock (after this update)

| # | Do this | Expected |
|---|---|---|
| B1 | Shield on, try to switch "DNS Content Shield" off | It refuses and stays on (State: LOCKED) |
| B2 | Tap "Request Unlock (Starts 48h Countdown)" | State: COUNTDOWN, Remaining ~48h |
| B3 | Tap "Cancel Unlock & Re-Lock Immediately" | State: LOCKED |

(We can't wait 48h in a test. The fix is covered by automated tests; see
`shared/unlock/unlock_spec_vectors.json`.)

## C. Watch → phone sync

| # | Do this | Expected | Proof in Logs |
|---|---|---|---|
| C1 | Open watch app, tap craving button | Craving appears on phone within ~10s | `WEAR_RX: Received CRAVING_TAP` |
| C2 | Close watch app, screen off, wait 30 min, then Refresh phone Logs | Background heart-rate signals arrived | `WEAR_RX: Received WATCH_SIGNAL: hr=…` with timestamps **while the watch app was closed**. Count how many in 30 min. |
| C3 | Same as C2 | Do background signals include HRV? | Watch logs: look for HRV values while app closed. Expected today: **no** (known gap) |
| C4 | Sit still 10 min with the watch app open, then do 20 pushups/stairs | Phone sees the HR change | `WATCH_SIGNAL` hr values rise |

## D. Risk alert

| # | Do this | Expected |
|---|---|---|
| D1 | After 10pm, log a craving on the phone | A "High Craving Risk" notification may appear. Note the score and whether it came at all. |
| D2 | During the day, normal use | No alert. If one fires, note the time and reason text. |

## E. Health Connect + AI

| # | Do this | Expected | Proof in Logs |
|---|---|---|---|
| E1 | Dashboard → Refresh | Steps / sleep / HR roughly match Samsung Health | `HC_STEPS: Aggregated=…`; no `HC: No Health Connect permissions` |
| E2 | AI Coach → generate with your Gemini key | Coaching text appears | `GEMINI: Coaching response received (HTTP 200)` |
| E3 | AI Coach → Send to free AI | Share sheet opens with your summary text | — |
