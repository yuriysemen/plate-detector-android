---
id: REQ-050
title: ResiPark — One Main Menu (Top Left), "Every car allowed" in the Access List
status: done
priority: medium
depends_on: REQ-047 (ResiPark gate control), REQ-048 (Monitoring screen), android-resident-park-app
---

## Summary

> **Implementation status (2026-12-28):** built, unit tests pass, checked on the SM-A266B: the
> top-left menu opens with four items and each opens its screen; the gate panel has no ⋮ any
> more; the "Every car allowed" switch in the Access list turns on and off with the matching
> text (left off). Code: `gate/MainMenu.kt` (`MainMenuButton`), `LivePlateDetectionScreen`
> (top bar), `GatePanel` (⋮ removed), `AccessListScreen` (switch row).

ResiPark had two menus: the ☰ button top left (it opened Settings straight away) and a ⋮ button on
the gate panel (Access list, Every car allowed, Gate controller, Monitoring). Two menus for one
small app is confusing. Now there is **one menu, top left**, with two levels: the menu lists the
screens (first level), and each item opens its screen (second level).

## 1. The main menu (top left)

- The ☰ button top left on the camera screen opens a drop-down menu (content description
  "Menu"). It no longer opens Settings directly.
- Items, in this order:
  1. **Access list…**
  2. *(divider)*
  3. **Gate controller…**
  4. **Monitoring…**
  5. *(divider)*
  6. **Settings…** (stops detection and opens the Settings screen, as the ☰ button did before)
- Picking an item closes the menu and opens the screen. Back or the screen's own Back / Done returns
  to the camera.

## 2. Gate panel

- The ⋮ button is removed from the gate panel. The panel keeps the gate picture and state, the
  event-log button, alerts, the "not allowed" banner, Open and the siren button (REQ-049).
- The panel still shows **"Every car allowed"** in amber while that mode is on.

## 3. "Every car allowed" in the Access list

- No longer a menu item. It is a **switch at the top of the Access list screen**, above the
  plates, shown also when the list is empty. Tapping the row or the switch toggles it.
- Text under it:
  - off: *"Only the plates below open the gate."*
  - on: *"Every car opens the gate, read or not. The list below is ignored."*
- Empty list: *"No plates yet. Nobody opens the gate automatically."* while off, *"No plates yet."*
  while on.
- Behaviour unchanged (REQ-047 §8): stored on the phone, logged as "Every car allowed: on / off".

## 4. Tests

On the device (done 2026-12-28 on the SM-A266B):
1. ☰ opens the menu with Access list, Gate controller, Monitoring, Settings; no ⋮ on the panel.
2. Each item opens its screen; Back returns to the camera.
3. Access list: the switch on top; on → the "ignored" text; off → "Only the plates below…".

No new unit tests: the change is layout only; the view model calls are the ones used before.

## Out of scope

- A nested ("Gate ▸") submenu.
- Moving Settings items into the menu.
