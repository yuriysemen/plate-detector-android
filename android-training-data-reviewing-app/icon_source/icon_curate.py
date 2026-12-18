"""Curator (reviewing) app launcher icon: the collection app's icon (end-user artwork + amber data
badge) plus a green accept tick and a red reject cross, so it reads as "review the data".

Loads android-training-data-collection-app/icon_source/icon_collect.py, which in turn loads the
end-user app's play_assets/source/icon4.py. Run from any folder; it writes into its working folder:
  ic_launcher_foreground.xml, ic_launcher_monochrome.xml  -> app/src/main/res/drawable/
  legacy.svg (rendered to the mipmap PNGs), full.svg, sheet.html (preview)
"""
import os
from importlib.machinery import SourceFileLoader

HERE = os.path.dirname(os.path.abspath(__file__))
C = SourceFileLoader('icon_collect', os.path.join(
    HERE, '..', '..', 'android-training-data-collection-app', 'icon_source', 'icon_collect.py')).load_module()
I = C.I

GREEN, RED, WHITE = "#22C55E", "#EF4444", "#FFFFFF"
R = 7.0
# Two small badges left of the data badge, along the top of the map; all inside the 33-unit
# safe circle around (54,54).
TICK = (53.5, 28.5)
CROSS = (38.5, 34.0)


def marks(mono=False):
    (tx, ty), (cx, cy) = TICK, CROSS
    tick = f"M{tx-3.4:.2f},{ty+0.2:.2f} L{tx-1:.2f},{ty+2.7:.2f} L{tx+3.5:.2f},{ty-2.6:.2f}"
    d = 2.6
    cross = f"M{cx-d},{cy-d} L{cx+d},{cy+d} M{cx+d},{cy-d} L{cx-d},{cy+d}"
    if mono:
        return [('stroke', I.circ(tx, ty, R), "#fff", 1.4, False), ('stroke', tick, "#fff", 1.6, True),
                ('stroke', I.circ(cx, cy, R), "#fff", 1.4, False), ('stroke', cross, "#fff", 1.6, True)]
    out = []
    for (x, y), col, path in [(TICK, GREEN, tick), (CROSS, RED, cross)]:
        out += [('fill', I.circ(x, y, R + 1.4), I.NAVY, 1), ('fill', I.circ(x, y, R), col, 1),
                ('stroke', path, WHITE, 2.0, True)]
    return out


def svg(size, vb="0 0 108 108", legacy=False):
    base = C.svg(size, vb, legacy)
    return base[:-len('</svg>')] + I.svg_el(marks()) + '</svg>'


def fg(mono=False):
    base = C.fg(mono)
    return base[:-len('</vector>\n')] + I.xml_el(marks(mono), ind='    ', mono=mono) + '</vector>\n'


if __name__ == '__main__':
    open('ic_launcher_foreground.xml', 'w').write(fg())
    open('ic_launcher_monochrome.xml', 'w').write(fg(True))
    open('full.svg', 'w').write(svg(512))
    open('legacy.svg', 'w').write(svg(192, "9 9 90 90", True))
    vis = lambda f, w, r: f'<svg width="{w}" height="{w}" viewBox="18 18 72 72" style="border-radius:{r}">' + f(0).split('>', 1)[1]
    open('sheet.html', 'w').write(f'''<html><body style="margin:0;padding:20px;background:#E9ECEF;display:flex;gap:24px;align-items:center">
    {vis(svg, 220, "50%")} {vis(svg, 150, "30%")} <img src="legacy.svg" width="72"><img src="legacy.svg" width="48">
    <div style="background:#2B2B2B;padding:14px;border-radius:14px;display:flex;gap:14px">{vis(I.svg, 60, "50%")}{vis(C.svg, 60, "50%")}{vis(svg, 60, "50%")}</div></body></html>''')
