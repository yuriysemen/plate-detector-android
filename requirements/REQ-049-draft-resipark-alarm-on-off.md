---
id: REQ-049
title: ResiPark — Alarm (Siren) On/Off Setting
status: draft
priority: medium
depends_on: REQ-047 (ESP32 gate driver, SIREN relay), REQ-048 (Gate Monitor siren off), android-resident-park-app
---

## Summary

> **Implementation status (2026-12-28):** built and unit-tested (124 ResiPark tests pass, 4 new
> in `GateControllerTest`); both apps build. Checked on the SM-A266B (ResiPark) + emulator
> (monitor): §5 steps 2, 3 (siren sounded while the board was offline, then the switch turned off:
> border and bell gone, log "Alarm turned off — siren stopped"), 4, 6, the setting kept after a
> force-stop, and the bell back after switching it on (left **on**). Not checked: relay 2 actually
> clicking (steps 1/3 with the board online) and step 5 while a siren sounds, so this stays `draft`. The open questions weren't answered; the proposed answers are implemented
> (default on, siren only, switch in the Gate controller dialog).
> Code: `GateController.setAlarmEnabled` / `alarmEnabled`, `GateViewModel.setAlarmEnabled`
> (pref `alarm_enabled`), `GateUiState.alarmEnabled`, `GatePanel`, `GateControllerDialog`,
> `MonitoringScreen`, and the monitor's `LiveScreen`.

Today ResiPark always offers the alarm: the panel has a siren button (bell icon), the board's
relay 2 (GPIO 27) is switched by `SIREN ON/OFF`, the panel border flashes red while it sounds, and
a Gate Monitor can turn it off. Not every gate has a siren wired. On the AN-Motors ASG600
installation (one step-by-step input on relay 3) there may be none at all, and a bell button that
does nothing is misleading. A neighbourhood may also not want a siren at night.

This requirement adds one setting, **Alarm**, that turns the alarm feature on or off for this gate.
When it is off, ResiPark never sounds the siren, doesn't show the siren button, and never sends
`SIREN ON` to the board. Alerts themselves (held open, controller offline, did not close, not
opened) still appear on the panel and in the log: only the siren is switched off.

## 1. The setting

- Where: **☰ → Gate controller…** dialog (REQ-050 menu), a new section **"Alarm"** after "Gate input", with a
  switch **"Siren (alarm)"** and a one-line hint: *"Off: no siren button, the siren never
  sounds. Alerts still show on the panel."*
- Stored on the phone (`SharedPreferences`, same file as "Every car allowed", key `alarm_enabled`).
  It is an app setting, not a board setting: the firmware is unchanged (see §4).
- **Default: on**, so an existing installation keeps working as before after the update
  (open question 1).
- The setting works whether or not the board is connected.

## 2. Behaviour when the alarm is OFF

- **Panel:** the siren (bell) button is hidden; the Open button takes the full row. The red
  flashing border can't appear (the siren can't be on).
- **GateController:** `setSiren(true, …)` is refused: nothing is sent, and the log gets
  *"Siren not sounded: alarm is off"* (INFO), so a press from an old screen or a future automatic
  trigger is visible. `setSiren(false)`, `sirenOff()` and `acknowledgeAlerts()` still work.
- **BleGateDevice:** never sends `SIREN ON`, and stops the 30 s `SIREN ON` refresh.
- **Switching it off while the siren sounds:** the siren is turned off at once (`SIREN OFF` to the
  board), the `MANUAL_ALARM` alert is cleared, and the log gets *"Alarm turned off — siren
  stopped"*.
- **Alerts** are raised, shown and acknowledged as now. Future automatic siren-on-alert logic
  (REQ-047 §8 "siren according to the alert settings") must check this setting first.
- **Gate Monitor (REQ-048):** the status JSON gets a new field `"alarm": false`. The monitor hides
  "Siren off" and the "SIREN ON" label when `alarm` is false. An old monitor without this change
  keeps working: `siren` is always false then, so it shows nothing. A `C_SIREN_OFF` that still
  arrives is answered "The siren is already off".
- **Monitoring… screen (ResiPark):** each paired monitor's control line reads *"May control the
  gate (open, close)"* while the alarm is off, and *"May control the gate (open, close, siren
  off)"* while it is on. The "May control the gate" switch itself is unchanged.
- **Event log:** turning the setting on or off is logged: *"Alarm on"* / *"Alarm off"*.

## 3. Behaviour when the alarm is ON

Exactly as today: siren button on the panel, `SIREN ON/OFF` with the 30 s refresh against the
board's 60 s `SIREN_MAX_MS`, red flashing border, siren off from a monitor.

## 4. Firmware

No change. The board keeps accepting `SIREN ON/OFF` and its 60 s hard limit; ResiPark just
doesn't send `SIREN ON` while the alarm is off. Relay 2 can stay unwired. (A board-side lock is
not needed: only ResiPark holds the signing secret.)

## 5. Tests

What the implementation adds: `alarmOffNeverSoundsTheSiren`,
`alarmTurnedOffWhileSoundingStopsTheSiren`, `alertsAreStillRaisedWithTheAlarmOff`,
`alarmBackOnSoundsAgainAndRestoringDoesNotLog`.

**Unit (app):**
- `GateController`: alarm off → `setSiren(true)` sends nothing, the siren stays off, an INFO log
  line is written; alarm turned off while on → `SIREN OFF` sent, `MANUAL_ALARM` cleared;
  alerts are still raised with the alarm off; alarm on → unchanged behaviour (existing tests).
- `BleGateDevice`: no `SIREN ON` refresh after the siren is turned off by the setting (already
  covered by `sirenIsRefreshedWhileWanted`: the setting turns it off through `setSiren(false)`).
- Status JSON for the monitor contains `alarm`.
- The setting survives an app restart (view model reads it on start).

**On the device:**
1. Alarm on (default after update): bell button present, siren relay clicks on and off.
2. Switch the alarm off in Gate controller…: the bell button disappears; nothing on relay 2.
3. Siren on, then switch the alarm off: relay 2 releases at once, the red border stops.
4. Make an alert (e.g. power off the board → "Gate controller offline"): the banner appears, no
   siren.
5. Monitor connected: "Siren off" never shows while the alarm is off.
6. Monitoring…: the paired monitor's line reads "May control the gate (open, close)" with the
   alarm off, "(open, close, siren off)" with it on.

## Out of scope

- Automatic siren on alerts (not built yet; when it is, it respects this setting).
- Per-alert siren choices, quiet hours, a siren schedule.
- Changing the setting from the Gate Monitor.
- Firmware changes.

## Open questions

1. **Default** for a new install and after the update: **on** (keep today's behaviour, proposed)
   or **off** (the ASG600 gate has no siren yet)?
2. **What exactly is "alarm"** here: only the siren (this draft), or should "off" also silence
   the alert banners (keep them only in the event log)?
3. ~~**Placement:**~~ Gate controller dialog (implemented 2026-12-28; the ⋮ menu is gone since
   REQ-050, so there's no quicker place).
4. Is the siren wired at the ASG600 installation at all (12 V or 24 V, REQ-047 open question 3)?
