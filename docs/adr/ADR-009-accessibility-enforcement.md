# ADR-009: Accessibility-service enforcement on student-owned phones

- **Status:** Proposed. Needs approval per PRD §20 before pilot.
- **Date:** 2026-12-12
- **Supersedes (in part):** ADR-006 and PRD §2.2 bullet 2, §11.1 release blocker, §20 bullet 3.

## Context

PRD v1.1 assumes institution-owned phones provisioned as **Device Owner**,
with apps blocked through `DevicePolicyManager.setPackagesSuspended()`. The
institution's decision is that students use **their own phones**, with the
FocusTag app made mandatory by institutional policy. Students grant the
Accessibility permission, and FocusTag blocks restricted apps through it.

## Decision

1. The student app's **primary enforcement mode is `ACCESSIBILITY`**. An
   `AccessibilityService` watches `TYPE_WINDOW_STATE_CHANGED` events. When the
   foreground package is in the current zone's block set, it sends the user
   home and shows a calm "paused in <zone>" screen. It never reads window
   content (`canRetrieveWindowContent=false`).
2. **`DEVICE_OWNER` mode stays supported.** If the app holds Device Owner, it
   uses package suspension as the PRD specifies.
3. **The Pi, the zone state machine, policy versioning and the command/ACK
   contract don't change.** The ACK, heartbeat and HELLO messages add
   `enforcement_mode`, `enforcement_active` and `enforcement_issue`.
   `device_owner` is kept for compatibility.
4. **Enforcement truth.** The Pi records `enforcement_capable` per device. If
   blocking isn't active (Accessibility off, service not running, Device Owner
   lost), the dashboard shows **UNAVAILABLE** with the reason and lists the
   student under exceptions. It never shows APPLIED unless the phone reports an
   active capability *and* ACKs the latest sequence.
5. **Hosting.** While bound, the Accessibility service also hosts the WSS
   command channel. The system keeps an enabled Accessibility service alive
   more reliably than a background service. WorkManager runs an HTTPS
   reconcile every 15 minutes, so the Pi still learns when blocking was
   switched off.

## Consequences / accepted risks

- **This is cooperative, not tamper-proof.** A student can turn Accessibility
  off, force-stop the app, boot into safe mode or uninstall it. Mitigation:
  each of these is visible to staff as UNAVAILABLE or a disconnected phone.
  The mandate is enforced by institutional process.
- **Android 13+ restricted settings.** Sideloaded apps need "Allow restricted
  settings" in App info before Accessibility can be enabled. The app's Setup
  screen guides students through this.
- **OEM background killers.** Some vendors stop services aggressively. The
  Setup screen asks for the battery-optimisation exemption. Per-OEM guides and
  a soak test on each phone model (PRD §11.5, AT-34) are still required.
- **Notifications from blocked apps are not hidden** (package suspension did
  this; Accessibility mode does not).
- **Play distribution.** Google Play reviews Accessibility API use and
  requires a prominent disclosure and consent, which the app's consent screen
  provides. Direct (sideloaded) distribution avoids store review but triggers
  restricted settings.
- **Acceptance tests to revise:** AT-15 (now: phone reports mode and
  capability; blocking off shows UNAVAILABLE), AT-16 and AT-17 (Accessibility
  mode reports NOT_INSTALLED or PROTECTED rather than OS refusal).
- **Privacy notice (PRD §15.3)** must mention the Accessibility permission and
  what it does and does not observe.
