#!/usr/bin/env python3
"""Generates the gate-controller box drawings (picture + wiring diagram) as standalone SVGs."""
import sys

OUT = sys.argv[1]
FONT = "Archivo, Helvetica, Arial, sans-serif"

# ---------------------------------------------------------------- helpers
def esc(s):
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

def text(x, y, s, size=12, fill="#1a1a1a", anchor="start", weight=400, extra=""):
    return (f'<text x="{x}" y="{y}" font-size="{size}" fill="{fill}" text-anchor="{anchor}" '
            f'font-weight="{weight}" {extra}>{esc(s)}</text>')

def wire(pts, color, w=5, halo="#222", dash=None):
    d = "M" + " L".join(f"{x} {y}" for x, y in pts)
    da = f' stroke-dasharray="{dash}"' if dash else ""
    return (f'<path d="{d}" fill="none" stroke="{halo}" stroke-width="{w + 3}" stroke-linejoin="round" stroke-linecap="round"{da}/>'
            f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{w}" stroke-linejoin="round" stroke-linecap="round"{da}/>')

def dot(x, y, c="#222", r=5):
    return f'<circle cx="{x}" cy="{y}" r="{r}" fill="{c}" stroke="#111" stroke-width="1.5"/>'

def screw(x, y, r=8):
    return (f'<circle cx="{x}" cy="{y}" r="{r}" fill="#c7ccd2" stroke="#6f767e" stroke-width="1.5"/>'
            f'<line x1="{x - r + 3}" y1="{y}" x2="{x + r - 3}" y2="{y}" stroke="#555" stroke-width="2"/>')

def terminal(x, y, n, labels=None, color="#2f9e57", label_fill="#1a1a1a", label_above=True):
    """Screw terminal block, n poles, pitch 30, top-left at x,y; wire entries at bottom."""
    w = n * 30 + 10
    s = f'<rect x="{x}" y="{y}" width="{w}" height="40" rx="3" fill="{color}" stroke="#1d6b3a" stroke-width="1.5"/>'
    for i in range(n):
        cx = x + 20 + i * 30
        s += screw(cx, y + 14)
        s += f'<rect x="{cx - 8}" y="{y + 28}" width="16" height="10" fill="#1b4d2c"/>'
        if labels:
            ly = y - 6 if label_above else y + 56
            s += text(cx, ly, labels[i], 11, label_fill, "middle", 600)
    return s

def resistor(x, y, vertical, bands):
    if vertical:
        s = f'<rect x="{x - 6}" y="{y - 18}" width="12" height="36" rx="5" fill="#dcc690" stroke="#9b8650"/>'
        for i, b in enumerate(bands):
            s += f'<rect x="{x - 6}" y="{y - 11 + i * 6}" width="12" height="3" fill="{b}"/>'
    else:
        s = f'<rect x="{x - 18}" y="{y - 6}" width="36" height="12" rx="5" fill="#dcc690" stroke="#9b8650"/>'
        for i, b in enumerate(bands):
            s += f'<rect x="{x - 11 + i * 6}" y="{y - 6}" width="3" height="12" fill="{b}"/>'
    return s

def cap(x, y):
    return f'<ellipse cx="{x}" cy="{y}" rx="8" ry="7" fill="#e3a33a" stroke="#9c6a17" stroke-width="1.5"/>'

R10K = ["#7a4a1c", "#111", "#e07b1a", "#c9a227"]   # brown black orange gold
R1K = ["#7a4a1c", "#111", "#c0392b", "#c9a227"]    # brown black red gold

RED, BLACK, ORANGE = "#e03131", "#2b2b2b", "#f08c00"
YEL, GRN, BLU, PUR = "#ffd43b", "#37b24d", "#1c7ed6", "#9c36b5"

# ---------------------------------------------------------------- figure 1: picture
def picture():
    W, H = 1400, 1045
    s = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}" font-family="{FONT}" role="img" '
         f'aria-label="Top view of the open gate-controller box: ESP32 on perfboard, three relay modules, XL4015 power module, '
         f'and cables through four glands to the reed switches, the gate controller and the siren">',
         '<defs><pattern id="holes" width="12" height="12" patternUnits="userSpaceOnUse">'
         '<circle cx="6" cy="6" r="1.7" fill="#8f6b36"/></pattern>'
         '<linearGradient id="shield" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#e3e6ea"/>'
         '<stop offset="1" stop-color="#a9afb7"/></linearGradient>'
         '<linearGradient id="relaycube" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#3d8ff0"/>'
         '<stop offset="1" stop-color="#1864c8"/></linearGradient></defs>',
         f'<rect width="{W}" height="{H}" fill="#ffffff"/>']

    # --- box
    s.append('<rect x="120" y="60" width="1060" height="710" rx="30" fill="#d4d8de" stroke="#9aa2ab" stroke-width="3"/>')
    s.append('<rect x="142" y="82" width="1016" height="666" rx="18" fill="#eceff2" stroke="#c0c6cd" stroke-width="2"/>')
    for cx, cy in [(168, 108), (1132, 108), (168, 722), (1132, 722)]:
        s.append(f'<circle cx="{cx}" cy="{cy}" r="15" fill="#cfd4da" stroke="#a3abb4" stroke-width="2"/>'
                 f'<circle cx="{cx}" cy="{cy}" r="6" fill="#8d949c"/>')
    s.append(text(120, 44, "Plastic junction box, lid off (about 120 × 80 × 50 mm)", 15, "#1a1a1a", weight=700))

    # --- glands (bottom wall) and outside cables
    glands = {"reeds": 470, "gate": 760, "siren": 1000, "power": 1110}
    for name, gx in glands.items():
        s.append(f'<rect x="{gx - 22}" y="752" width="44" height="30" rx="4" fill="#3a3f45" stroke="#1f2327" stroke-width="2"/>'
                 f'<rect x="{gx - 16}" y="782" width="32" height="12" rx="3" fill="#4b5158"/>')

    # --- ESP32 screw-terminal board with the DevKit plugged in
    pin_y = lambda i: 200 + 22 * i
    s.append('<rect x="225" y="178" width="270" height="380" rx="8" fill="#2b2d31" stroke="#111" stroke-width="2"/>')
    for hx, hy in [(240, 192), (480, 192), (240, 544), (480, 544)]:
        s.append(f'<circle cx="{hx}" cy="{hy}" r="6" fill="#d9dde2" stroke="#888"/>')
    for i in range(15):
        y = pin_y(i)
        for bx in (232, 458):
            s.append(f'<rect x="{bx}" y="{y - 10}" width="30" height="20" fill="#2e7de0" stroke="#0d3a8a" stroke-width="1"/>')
            s.append(screw(bx + 15, y, 6))
    DX = 40
    s.append(f'<rect x="{250 + DX}" y="140" width="140" height="390" rx="6" fill="#23272f" stroke="#0d0f12" stroke-width="2"/>')
    for i in range(15):
        for px in (262 + DX, 378 + DX):
            s.append(f'<rect x="{px - 4}" y="{pin_y(i) - 4}" width="8" height="8" fill="#d4af37"/>')
    s.append(f'<rect x="{272 + DX}" y="148" width="96" height="44" fill="#15181d"/>')
    s.append(f'<path d="M{282 + DX} 182 h8 v-24 h10 v24 h10 v-24 h10 v24 h10 v-24 h10 v24 h10 v-24 h10 v24 h8" fill="none" stroke="#d4af37" stroke-width="2.5"/>')
    s.append(f'<rect x="{272 + DX}" y="194" width="96" height="100" rx="3" fill="url(#shield)" stroke="#8f959c" stroke-width="1.5"/>')
    s.append(text(320 + DX, 240, "ESP32", 14, "#3a3f45", "middle", 700))
    s.append(text(320 + DX, 258, "WROOM-32", 11, "#3a3f45", "middle", 600))
    s.append(text(320 + DX, 432, "ESP32", 13, "#ffffff", "middle", 700))
    s.append(text(320 + DX, 448, "DevKit V1", 11, "#c9d1db", "middle", 400))
    for bx in (280 + DX, 346 + DX):
        s.append(f'<rect x="{bx}" y="488" width="14" height="12" fill="#c9cdd2"/><circle cx="{bx + 7}" cy="494" r="4" fill="#333"/>')
    s.append(f'<rect x="{302 + DX}" y="522" width="36" height="18" rx="6" fill="#b9bec5" stroke="#7c828a" stroke-width="1.5"/>')
    for lbl, i in [("D25", 7), ("D26", 8), ("D27", 9), ("GND", 13), ("VIN", 14)]:
        s.append(text(314, pin_y(i) + 4, lbl, 11, "#ffffff", "start", 700))
    for lbl, i in [("D19", 5), ("D18", 6), ("GND", 13), ("3V3", 14)]:
        s.append(text(406, pin_y(i) + 4, lbl, 11, "#ffffff", "end", 700))
    s.append(text(360, 578, "ESP32 screw-terminal board", 12, "#1a1a1a", "middle", 700))
    s.append(text(360, 594, "DevKit plugs in · USB-C stays reachable", 11, "#5c636a", "middle", 400))

    # --- relays (left->right: CLOSE, OPEN, SIREN)
    relays = [(675, "CLOSE", "relay 3 · D25"), (825, "OPEN", "relay 1 · D26"), (975, "SIREN", "relay 2 · D27")]
    RY = 400
    for x, name, sub in relays:
        s.append(f'<rect x="{x}" y="{RY}" width="130" height="245" rx="6" fill="#1f5fbf" stroke="#164a96" stroke-width="2"/>')
        for hx, hy in [(x + 10, RY + 10), (x + 120, RY + 10), (x + 10, RY + 235), (x + 120, RY + 235)]:
            s.append(f'<circle cx="{hx}" cy="{hy}" r="4" fill="#e8edf3" stroke="#9fb3cc"/>')
        s.append(f'<rect x="{x + 22}" y="{RY + 12}" width="86" height="16" fill="#111"/>')
        for k, lbl in enumerate(["VCC", "GND", "IN"]):
            px = x + 35 + 30 * k
            s.append(f'<rect x="{px - 3}" y="{RY + 2}" width="6" height="22" fill="#d4af37"/>')
            s.append(text(px, RY + 44, lbl, 11, "#ffffff", "middle", 600))
        s.append(f'<rect x="{x + 22}" y="{RY + 52}" width="86" height="88" rx="4" fill="url(#relaycube)" stroke="#0f4a96" stroke-width="1.5"/>')
        s.append(text(x + 65, RY + 92, name, 16, "#ffffff", "middle", 800))
        s.append(text(x + 65, RY + 112, sub, 11, "#d6e6ff", "middle", 600))
        s.append(f'<rect x="{x + 22}" y="{RY + 148}" width="24" height="13" fill="#111"/>')
        s.append(f'<circle cx="{x + 100}" cy="{RY + 155}" r="5" fill="#ff4d4d" stroke="#8a1c1c"/>')
        s.append(f'<rect x="{x + 58}" y="{RY + 147}" width="22" height="14" fill="#ffd43b" stroke="#8a6d00"/>')
        s.append(text(x + 69, RY + 175, "jumper L", 11, "#ffffff", "middle", 400))
        s.append(terminal(x + 15, RY + 196, 3, ["NO", "COM", "NC"], label_fill="#ffffff"))

    # relay terminal x positions
    def tx(x, k):  # k: 0 NO, 1 COM, 2 NC
        return x + 35 + 30 * k
    TY = RY + 236  # wire exit y

    # --- XL4015
    XL = (680, 110)
    xx, xy = XL
    s.append(f'<rect x="{xx}" y="{xy}" width="230" height="140" rx="6" fill="#1d4fa8" stroke="#153b7e" stroke-width="2"/>')
    s.append(f'<circle cx="{xx + 95}" cy="{xy + 66}" r="34" fill="#2a2a2a"/>'
             f'<circle cx="{xx + 95}" cy="{xy + 66}" r="27" fill="none" stroke="#b87333" stroke-width="10" stroke-dasharray="3 2"/>'
             f'<circle cx="{xx + 95}" cy="{xy + 66}" r="14" fill="#2a2a2a"/>')
    for cx in (xx + 160, xx + 160):
        pass
    s.append(f'<circle cx="{xx + 160}" cy="{xy + 40}" r="15" fill="#111" stroke="#555"/><path d="M{xx + 148} {xy + 33} h24" stroke="#888" stroke-width="3"/>')
    s.append(f'<circle cx="{xx + 160}" cy="{xy + 96}" r="15" fill="#111" stroke="#555"/><path d="M{xx + 148} {xy + 89} h24" stroke="#888" stroke-width="3"/>')
    s.append(f'<rect x="{xx + 50}" y="{xy + 108}" width="22" height="22" fill="#2f6fe0" stroke="#0d3a8a"/><circle cx="{xx + 61}" cy="{xy + 119}" r="5" fill="#d4af37"/>')
    s.append(text(xx + 120, xy + 126, "XL4015 → 5.0 V", 12, "#ffffff", "middle", 700))
    # terminals: OUT on left, IN on right
    for side, lx in (("OUT", xx + 2), ("IN", xx + 206)):
        s.append(f'<rect x="{lx}" y="{xy + 18}" width="22" height="78" rx="2" fill="#2e7de0" stroke="#0d3a8a"/>')
        s.append(screw(lx + 11, xy + 38, 7) + screw(lx + 11, xy + 76, 7))
    s.append(text(xx + 13, xy - 6, "OUT", 11, "#3a3f45", "middle", 700))
    s.append(text(xx + 217, xy - 6, "IN", 11, "#3a3f45", "middle", 700))
    s.append(text(xx + 32, xy + 42, "+", 13, "#ffffff", "middle", 800) + text(xx + 32, xy + 80, "−", 13, "#ffffff", "middle", 800))
    s.append(text(xx + 198, xy + 42, "−", 13, "#ffffff", "middle", 800) + text(xx + 198, xy + 80, "+", 13, "#ffffff", "middle", 800))

    # --- wires
    def offset(pts, d):
        out = []
        for k, (px, py) in enumerate(pts):
            ns = []
            for a_, b_ in ((k - 1, k), (k, k + 1)):
                if 0 <= a_ and b_ < len(pts):
                    dx, dy = pts[b_][0] - pts[a_][0], pts[b_][1] - pts[a_][1]
                    ln = (dx * dx + dy * dy) ** 0.5 or 1
                    ns.append((-dy / ln, dx / ln))
            nx = sum(n[0] for n in ns); ny = sum(n[1] for n in ns)
            if len(ns) == 2 and abs(ns[0][0] - ns[1][0]) + abs(ns[0][1] - ns[1][1]) < 1e-6:
                nx, ny = ns[0]
            out.append((round(px + d * nx, 1), round(py + d * ny, 1)))
        return out
    def ribbon(pts, sig):
        d = "M" + " L".join(f"{x} {y}" for x, y in pts)
        g = f'<path d="{d}" fill="none" stroke="#222" stroke-width="13" stroke-linejoin="miter"/>'
        for off, col in ((-3.6, "#6c757d"), (0, ORANGE), (3.6, sig)):
            q = offset(pts, off)
            g += '<path d="M' + " L".join(f"{x} {y}" for x, y in q) + f'" fill="none" stroke="{col}" stroke-width="3" stroke-linejoin="miter"/>'
        return g
    # signal wires: one per relay, run as a bundle past relay 3, relay 1, relay 2
    sig = [(9, 206, 96, 629, 385, 975, GRN), (8, 214, 104, 622, 375, 825, YEL), (7, 222, 112, 615, 365, 675, BLU)]
    for i, lx, ty, rx, ry, relx, col in sig:
        inx = relx + 95
        s.append(wire([(232, pin_y(i)), (lx, pin_y(i)), (lx, ty), (rx, ty), (rx, ry), (inx, ry), (inx, RY + 4)], col, 4))
    # power: XL4015 OUT -> relay 3 -> relay 1 -> relay 2 (daisy chain on the header pins)
    s.append(wire([(xx + 13, xy + 46), (676, xy + 46), (676, 330), (relays[0][0] + 33, 330), (relays[0][0] + 33, RY + 4)], ORANGE, 4))
    s.append(wire([(xx + 13, xy + 84), (686, xy + 84), (686, 320), (relays[0][0] + 63, 320), (relays[0][0] + 63, RY + 4)], BLACK, 4))
    for (x1, _, _), (x2, _, _) in zip(relays, relays[1:]):
        s.append(wire([(x1 + 37, RY + 4), (x1 + 37, 342), (x2 + 33, 342), (x2 + 33, RY + 4)], ORANGE, 4))
        s.append(wire([(x1 + 67, RY + 4), (x1 + 67, 352), (x2 + 63, 352), (x2 + 63, RY + 4)], BLACK, 4))
    s.append(text(1110, 300, "5 V + GND chained:", 11, "#3a3f45", "end", 700))
    s.append(text(1110, 314, "XL4015 → relay 3 → 1 → 2", 11, "#3a3f45", "end", 400))
    # 5 V / GND from XL4015 OUT to the terminal board (VIN, GND on the left row)
    s.append(wire([(xx + 13, xy + 38), (652, xy + 38), (652, 720), (204, 720), (204, pin_y(14)), (232, pin_y(14))], ORANGE))
    s.append(wire([(xx + 13, xy + 76), (664, xy + 76), (664, 728), (196, 728), (196, pin_y(13)), (232, pin_y(13))], BLACK))
    # 24 V: gland -> fuse -> diode -> siren relay COM; jumper COM -> XL4015 IN+ (two wires in COM)
    sx = relays[2][0]
    s.append(wire([(1100, 760), (1100, 664), (tx(sx, 1) + 4, 664), (tx(sx, 1) + 4, TY)], RED, 5))
    s.append(wire([(tx(sx, 1) - 4, TY), (tx(sx, 1) - 4, 652), (1124, 652), (1124, 186), (xx + 217, 186)], RED, 5))
    # 24V- and siren- share XL4015 IN- (two wires in one screw)
    s.append(wire([(1120, 760), (1120, 690), (1136, 690), (1136, 152), (xx + 217, 152)], BLACK, 5))
    s.append(wire([(tx(sx, 0), TY), (tx(sx, 0), 712), (994, 712), (994, 760)], RED, 4))
    s.append(wire([(1006, 760), (1006, 746), (1148, 746), (1148, 142), (xx + 217, 142)], BLACK, 4))
    # fuse holder + diode on the incoming red wire
    s.append('<rect x="1089" y="696" width="22" height="48" rx="6" fill="#1c1c1c" stroke="#000"/>'
             '<rect x="1093" y="708" width="14" height="24" rx="2" fill="#e8590c"/>')
    s.append('<rect x="1094" y="668" width="12" height="22" rx="5" fill="#1c1c1c"/><rect x="1094" y="670" width="12" height="4" fill="#c9cdd2"/>')
    s.append(text(1082, 724, "fuse 2 A", 11, "#3a3f45", "end", 700))
    s.append(text(1082, 684, "1N5822", 11, "#3a3f45", "end", 700))
    # gate wires: CLOSE relay COM/NO and OPEN relay COM/NO -> gate gland
    cx_ = relays[0][0]; ox = relays[1][0]
    s.append(wire([(tx(cx_, 0), TY), (tx(cx_, 0), 690), (748, 690), (748, 760)], "#f1f3f5", 4))
    s.append(wire([(tx(cx_, 1), TY), (tx(cx_, 1), 682), (754, 682), (754, 760)], "#adb5bd", 4))
    s.append(wire([(tx(ox, 0), TY), (tx(ox, 0), 682), (766, 682), (766, 760)], "#f1f3f5", 4))
    s.append(wire([(tx(ox, 1), TY), (tx(ox, 1), 690), (772, 690), (772, 760)], "#adb5bd", 4))
    # reed wires: D19 / D18 / GND terminals -> reed gland, 10k pull-ups from 3V3, 1k inline
    s.append(wire([(488, pin_y(14)), (498, pin_y(14)), (498, pin_y(5)), (488, pin_y(5))], "#d6336c", 2.5))
    s.append(wire([(488, pin_y(14)), (508, pin_y(14) + 8), (508, pin_y(6)), (488, pin_y(6))], "#d6336c", 2.5))
    s.append(resistor(498, 400, True, R10K) + resistor(508, 450, True, R10K))
    s.append(text(572, 420, "10k", 11, "#3a3f45", "start", 700) + text(572, 434, "pull-ups", 11, "#3a3f45", "start", 400))
    s.append(wire([(488, pin_y(5)), (560, pin_y(5)), (560, 700), (462, 700), (462, 760)], PUR, 3))
    s.append(wire([(488, pin_y(6)), (548, pin_y(6)), (548, 692), (470, 692), (470, 760)], PUR, 3))
    s.append(wire([(488, pin_y(13)), (536, pin_y(13)), (536, 684), (478, 684), (478, 760)], BLACK, 3))
    for hx in (548, 560):
        s.append(f'<rect x="{hx - 6}" y="600" width="12" height="40" rx="5" fill="#212529" opacity="0.85"/>')
    s.append(text(570, 624, "1k inline,", 11, "#3a3f45", "start", 700))
    s.append(text(570, 638, "heat-shrink", 11, "#3a3f45", "start", 400))

    # --- outside
    # reed cable -> two reed switches
    s.append(wire([(470, 794), (470, 830), (330, 830), (330, 880)], "#868e96", 9, "#495057"))
    s.append(wire([(470, 830), (560, 830), (560, 880)], "#868e96", 9, "#495057"))
    for rx_, lbl in [(330, "closed"), (560, "open")]:
        s.append(f'<rect x="{rx_ - 45}" y="880" width="90" height="26" rx="4" fill="#f8f9fa" stroke="#495057" stroke-width="2"/>'
                 f'<rect x="{rx_ - 35}" y="914" width="70" height="16" rx="3" fill="#c92a2a"/>'
                 f'<rect x="{rx_}" y="914" width="35" height="16" rx="3" fill="#1c7ed6"/>')
        s.append(text(rx_, 952, f'Reed "{lbl}"', 13, "#1a1a1a", "middle", 700))
        s.append(text(rx_, 968, "+ magnet on the gate leaf", 11, "#5c636a", "middle", 400))

    # gate controller
    s.append('<rect x="640" y="920" width="520" height="110" rx="10" fill="#495057" stroke="#212529" stroke-width="2"/>')
    s.append(text(900, 1016, "Gate operator controller (existing)", 13, "#ffffff", "middle", 700))
    for lbl, px in [("OPEN", 694), ("OPEN", 742), ("CLOSE", 790), ("CLOSE", 838), ("+24V AUX", 1068), ("0V", 1116)]:
        s.append(f'<rect x="{px - 18}" y="932" width="36" height="34" rx="3" fill="#2f9e57" stroke="#1d6b3a"/>' + screw(px, 949, 9))
        s.append(text(px, 984, lbl, 11, "#ffffff", "middle", 600))
    s.append(wire([(760, 794), (760, 900), (718, 900), (718, 932)], "#868e96", 9, "#495057"))
    s.append(wire([(760, 900), (814, 900), (814, 932)], "#868e96", 9, "#495057"))
    s.append(text(748, 830, "4-core cable:", 11, "#3a3f45", "end", 700))
    s.append(text(748, 846, "OPEN + CLOSE", 11, "#3a3f45", "end", 400))
    s.append(wire([(1110, 794), (1110, 900), (1092, 900), (1092, 932)], "#868e96", 9, "#495057"))
    s.append(text(1124, 830, "2-core cable:", 11, "#3a3f45", "start", 700))
    s.append(text(1124, 846, "24 V in", 11, "#3a3f45", "start", 400))
    s.append(text(482, 820, "4-core cable: 2 reeds", 11, "#3a3f45", "start", 700))
    # siren, hanging between the gate cable and the 24 V cable
    s.append(wire([(1000, 794), (1000, 818)], "#868e96", 9, "#495057"))
    s.append('<path d="M982 818 h36 l9 46 h-54 z" fill="#e03131" stroke="#8a1c1c" stroke-width="2"/>'
             '<rect x="966" y="864" width="68" height="10" rx="3" fill="#343a40"/>')
    s.append(text(1000, 894, "Siren (24 V)", 12, "#1a1a1a", "middle", 700))
    s.append(text(1012, 810, "2-core", 11, "#3a3f45", "start", 600))

    # phone (BLE)
    s.append('<rect x="1236" y="120" width="96" height="180" rx="16" fill="#212529" stroke="#000" stroke-width="2"/>'
             '<rect x="1244" y="138" width="80" height="140" rx="6" fill="#1971c2"/>'
             '<circle cx="1284" cy="290" r="4" fill="#495057"/>')
    s.append(text(1284, 200, "ResiPark", 12, "#ffffff", "middle", 700))
    for rr in (14, 28, 42):
        s.append(f'<path d="M1232 {210 - rr} A {rr} {rr} 0 0 0 1232 {210 + rr}" fill="none" stroke="#1971c2" stroke-width="4" stroke-linecap="round"/>')
    s.append(text(1284, 326, "Phone at the camera", 13, "#1a1a1a", "middle", 700))
    s.append(text(1284, 342, "Bluetooth LE, no cable", 11, "#5c636a", "middle", 400))

    s.append('</svg>')
    open(f"{OUT}/box-picture.svg", "w").write("\n".join(s))


# ---------------------------------------------------------------- figure 2: wiring
def flag(x, y, lbl, color, side="right"):
    """Net label: short stub + tag."""
    w = 12 + 7 * len(lbl)
    if side == "right":
        return (f'<path d="M{x} {y} h14" stroke="{color}" stroke-width="3"/>'
                f'<path d="M{x + 14} {y - 10} h{w} l8 10 l-8 10 h-{w} z" fill="#fff" stroke="{color}" stroke-width="2"/>'
                + text(x + 20, y + 4, lbl, 11, "#1a1a1a", "start", 700))
    return (f'<path d="M{x} {y} h-14" stroke="{color}" stroke-width="3"/>'
            f'<path d="M{x - 14} {y - 10} h-{w} l-8 10 l8 10 h{w} z" fill="#fff" stroke="{color}" stroke-width="2"/>'
            + text(x - 20, y + 4, lbl, 11, "#1a1a1a", "end", 700))

def line(pts, color, w=3):
    d = "M" + " L".join(f"{x} {y}" for x, y in pts)
    return f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{w}" stroke-linejoin="round"/>'

def pin(x, y, c="#1a1a1a"):
    return f'<circle cx="{x}" cy="{y}" r="4" fill="#fff" stroke="{c}" stroke-width="2"/>'

def res_sym(x1, y, x2=None, vertical=False, lbl=""):
    if vertical:
        x = x1
        return (f'<rect x="{x - 8}" y="{y - 20}" width="16" height="40" fill="#fff" stroke="#1a1a1a" stroke-width="2"/>'
                + text(x + 14, y + 4, lbl, 11, "#1a1a1a", "start", 600))
    return (f'<rect x="{x1 - 20}" y="{y - 8}" width="40" height="16" fill="#fff" stroke="#1a1a1a" stroke-width="2"/>'
            + text(x1, y - 14, lbl, 11, "#1a1a1a", "middle", 600))

def gnd(x, y):
    return (f'<path d="M{x} {y} v10 M{x - 12} {y + 10} h24 M{x - 8} {y + 15} h16 M{x - 4} {y + 20} h8" stroke="#1a1a1a" stroke-width="2"/>')

def wiring():
    W, H = 1400, 820
    s = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {W} {H}" font-family="{FONT}" role="img" '
         f'aria-label="Wiring diagram: 24 V in through a 2 A fuse and diode to an XL4015 making 5 V for the ESP32 and three relays; '
         f'GPIO 26, 27 and 25 drive the OPEN, siren and CLOSE relays; GPIO 18 and 19 read the two reed switches through filters">',
         f'<rect width="{W}" height="{H}" fill="#ffffff"/>']
    # box boundary
    s.append('<rect x="250" y="30" width="800" height="690" rx="18" fill="#f4f6f8" stroke="#868e96" stroke-width="2" stroke-dasharray="10 6"/>')
    s.append(text(270, 708, "inside the box", 13, "#5c636a", "start", 700))

    # --- power chain
    s.append('<rect x="20" y="60" width="190" height="90" rx="8" fill="#495057"/>')
    s.append(text(115, 92, "Gate controller", 13, "#fff", "middle", 700))
    s.append(text(115, 110, "24 V AUX output", 11, "#dee2e6", "middle", 400))
    s.append(line([(210, 80), (300, 80)], RED) + line([(210, 130), (520, 130)], BLACK))
    s.append(pin(250, 80, RED) + pin(250, 130, BLACK))
    s.append(text(256, 70, "24V+", 11, "#c92a2a", "start", 700) + text(256, 150, "24V−", 11, "#1a1a1a", "start", 700))
    s.append('<rect x="300" y="68" width="60" height="24" rx="4" fill="#fff" stroke="#1a1a1a" stroke-width="2"/>' + text(330, 85, "2 A", 11, "#1a1a1a", "middle", 700))
    s.append(text(330, 60, "fuse", 11, "#5c636a", "middle", 600))
    s.append(line([(360, 80), (390, 80)], RED))
    s.append('<path d="M390 68 v24 l22 -12 z" fill="#1a1a1a"/><path d="M412 66 v28" stroke="#1a1a1a" stroke-width="3"/>')
    s.append(text(401, 60, "1N5822", 11, "#5c636a", "middle", 600))
    s.append(line([(412, 80), (520, 80)], RED))
    s.append(dot(460, 80, RED, 4))
    s.append(line([(460, 80), (460, 190)], RED) + flag(460, 190, "24V+", RED))
    s.append('<rect x="520" y="55" width="170" height="100" rx="8" fill="#1d4fa8"/>')
    s.append(text(605, 96, "XL4015", 14, "#fff", "middle", 700) + text(605, 114, "24 V → 5.0 V", 11, "#dbe4ff", "middle", 400))
    s.append(line([(690, 80), (740, 80)], ORANGE) + flag(740, 80, "5V", ORANGE))
    s.append(line([(690, 130), (740, 130)], BLACK) + flag(740, 130, "GND", BLACK))

    # --- ESP32
    s.append('<rect x="520" y="230" width="170" height="440" rx="8" fill="#23272f"/>')
    s.append(text(605, 450, "ESP32", 16, "#fff", "middle", 700) + text(605, 470, "DevKit V1", 11, "#c9d1db", "middle", 400))
    left = [("VIN", 270, ORANGE, "5V"), ("GND", 310, BLACK, "GND"), ("3V3", 350, RED, "3V3")]
    for lbl, y, c, net in left:
        s.append(pin(520, y) + text(530, y + 4, lbl, 11, "#fff", "start", 700) + flag(520, y, net, c, "left"))
    right = [("D26", 300, YEL), ("D27", 440, GRN), ("D25", 580, BLU)]
    for lbl, y, c in right:
        s.append(pin(690, y) + text(680, y + 4, lbl, 11, "#fff", "end", 700))
    s.append(pin(520, 500) + text(530, 504, "D19", 11, "#fff", "start", 700))
    s.append(pin(520, 620) + text(530, 624, "D18", 11, "#fff", "start", 700))

    # --- relays
    rel = [(250, "Relay 1 · OPEN", YEL, "Gate controller", "OPEN / PP terminals", "parallel with its own button"),
           (390, "Relay 2 · SIREN", GRN, "Siren 24 V", "+ from relay NO", "− to 24V− (GND)"),
           (530, "Relay 3 · CLOSE", BLU, "Gate controller", "CLOSE terminals", "only if it has a CLOSE input")]
    for y0, name, c, out1, out2, out3 in rel:
        s.append(f'<rect x="800" y="{y0}" width="170" height="110" rx="8" fill="#1f5fbf"/>')
        s.append(text(885, y0 + 22, name, 12, "#fff", "middle", 700))
        for k, lbl in enumerate(["VCC", "GND", "IN"]):
            yy = y0 + 45 + 25 * k
            s.append(pin(800, yy) + text(810, yy + 4, lbl, 11, "#fff", "start", 600))
        s.append(flag(800, y0 + 45, "5V", ORANGE, "left") + flag(800, y0 + 70, "GND", BLACK, "left"))
        # contact symbol
        s.append(pin(970, y0 + 50) + pin(970, y0 + 90))
        s.append(text(960, y0 + 54, "COM", 11, "#fff", "end", 600) + text(960, y0 + 94, "NO", 11, "#fff", "end", 600))
        s.append(f'<path d="M915 {y0 + 50} h15 l20 30" stroke="#fff" stroke-width="2" fill="none"/>'
                 f'<path d="M930 {y0 + 90} h20" stroke="#fff" stroke-width="2"/>')
        # outputs to outside
        if "Siren" in out1:
            s.append(flag(970, y0 + 50, "24V+", RED))
            s.append(line([(970, y0 + 90), (1100, y0 + 90)], "#495057") + pin(1050, y0 + 90, "#495057"))
        else:
            s.append(line([(970, y0 + 50), (1100, y0 + 50)], "#495057") + line([(970, y0 + 90), (1100, y0 + 90)], "#495057"))
            s.append(pin(1050, y0 + 50, "#495057") + pin(1050, y0 + 90, "#495057"))
        fill = "#e03131" if "Siren" in out1 else "#495057"
        s.append(f'<rect x="1100" y="{y0 + 30}" width="280" height="80" rx="8" fill="{fill}"/>')
        s.append(text(1240, y0 + 58, out1, 13, "#fff", "middle", 700) + text(1240, y0 + 76, out2, 11, "#fff", "middle", 400))
        if out3:
            s.append(text(1240, y0 + 94, out3, 11, "#f1f3f5", "middle", 400))
    # signals ESP -> relay IN
    s.append(line([(690, 300), (720, 300), (720, 345), (800, 345)], YEL, 4))
    s.append(line([(690, 440), (720, 440), (720, 485), (800, 485)], GRN, 4))
    s.append(line([(690, 580), (720, 580), (720, 625), (800, 625)], BLU, 4))
    # siren relay COM fed from 24V+

    # --- reed inputs
    for (y, gp, lbl) in [(500, "D19", "open"), (620, "D18", "closed")]:
        node = 470
        s.append(line([(520, y), (250, y)], PUR))
        s.append(res_sym(320, y, lbl="1k inline"))
        s.append(dot(node, y, PUR, 4) + line([(node, y), (node, y - 70)], PUR))
        s.append(res_sym(node, y - 42, vertical=True, lbl="10k"))
        s.append(flag(node, y - 70, "3V3", RED, "left"))
        s.append(pin(250, y, PUR))
        # reed switch outside
        s.append(line([(250, y), (180, y)], PUR))
        s.append(f'<path d="M180 {y} l-40 -14" stroke="#1a1a1a" stroke-width="3"/><circle cx="180" cy="{y}" r="3" fill="#1a1a1a"/>'
                 f'<circle cx="130" cy="{y}" r="3" fill="#1a1a1a"/>')
        s.append(line([(130, y), (60, y), (60, y + 24)], "#1a1a1a") + gnd(60, y + 24))
        s.append(text(150, y - 26, f'Reed "{lbl}"', 13, "#1a1a1a", "middle", 700))
        s.append(text(262, y - 8, f'{gp}', 11, "#5c636a", "start", 600))
    s.append(line([(250, 700), (250, 700)], PUR))
    # reed GND returns: drawn with GND symbol at the box terminal side
    s.append(text(20, 690, "Each reed's other wire goes", 11, "#5c636a", "start", 400))
    s.append(text(20, 705, "to a GND terminal in the box.", 11, "#5c636a", "start", 400))

    # --- BLE
    s.append('<rect x="560" y="745" width="90" height="62" rx="10" fill="#212529"/>' + text(605, 781, "Phone", 12, "#fff", "middle", 700))
    s.append('<path d="M605 735 v-50" stroke="#1971c2" stroke-width="3" stroke-dasharray="6 5"/>')
    s.append(text(620, 712, "Bluetooth LE (signed commands)", 11, "#1971c2", "start", 700))

    s.append('</svg>')
    open(f"{OUT}/box-wiring.svg", "w").write("\n".join(s))


picture()
wiring()
print("ok")
