"""Collection app launcher icon: the end-user app's icon plus an amber "data" badge.

Reuses android-end-user-app/play_assets/source/icon4.py for the artwork, so the two apps keep
the same look; only the badge (an amber circle with a database glyph, top right) marks this one
as the data-collection app. Run from any folder; it writes into its working folder:
  ic_launcher_foreground.xml, ic_launcher_monochrome.xml  -> app/src/main/res/drawable/
  legacy.svg (rendered to the mipmap PNGs), full.svg, sheet.html (preview)
"""
import os
from importlib.machinery import SourceFileLoader

HERE = os.path.dirname(os.path.abspath(__file__))
I = SourceFileLoader('icon4', os.path.join(
    HERE, '..', '..', 'android-end-user-app', 'play_assets', 'source', 'icon4.py')).load_module()

AMBER = "#FFB300"
# Badge in final 108-unit coordinates (outside the artwork's scale group), kept inside the
# adaptive icon's 66 dp safe circle: centre (71,37), r 9.5 -> reaches 33.5 from the centre.
BX, BY, BR = 71.0, 37.0, 9.5


def db_glyph(cx, cy, w):
    """Database cylinder: top ellipse, body sides, two band lines (stroke paths)."""
    rx, ry, h = w / 2, w * 0.17, w * 0.95
    top = cy - h / 2
    ell = (f"M{cx-rx:.2f},{top:.2f} A{rx:.2f},{ry:.2f} 0 1 0 {cx+rx:.2f},{top:.2f} "
           f"A{rx:.2f},{ry:.2f} 0 1 0 {cx-rx:.2f},{top:.2f} Z")
    band = lambda y: f"M{cx-rx:.2f},{y:.2f} A{rx:.2f},{ry:.2f} 0 0 0 {cx+rx:.2f},{y:.2f}"
    sides = f"M{cx-rx:.2f},{top:.2f} V{top+h:.2f} M{cx+rx:.2f},{top:.2f} V{top+h:.2f}"
    return [ell, band(top + h / 2), band(top + h), sides]


def badge(mono=False):
    ring = I.circ(BX, BY, BR + 1.6)
    disc = I.circ(BX, BY, BR)
    glyph = [('stroke', d, I.NAVY, 1.9, True) for d in db_glyph(BX, BY, BR * 1.05)]
    if mono:  # themed icons tint everything one colour: outline badge + glyph
        return [('stroke', disc, "#fff", 1.6, False)] + [('stroke', e[1], "#fff", 1.6, True) for e in glyph]
    return [('fill', ring, I.NAVY, 1), ('fill', disc, AMBER, 1)] + glyph


def svg(size, vb="0 0 108 108", legacy=False):
    base = I.svg(size, vb, legacy)
    return base[:-len('</svg>')] + I.svg_el(badge()) + '</svg>'


def fg(mono=False):
    base = I.fg(mono)
    return base[:-len('</vector>\n')] + I.xml_el(badge(mono), ind='    ', mono=mono) + '</vector>\n'


if __name__ == '__main__':
    open('ic_launcher_foreground.xml', 'w').write(fg())
    open('ic_launcher_monochrome.xml', 'w').write(fg(True))
    open('full.svg', 'w').write(svg(512))
    open('legacy.svg', 'w').write(svg(192, "9 9 90 90", True))
    vis = lambda w, r: f'<svg width="{w}" height="{w}" viewBox="18 18 72 72" style="border-radius:{r}">' + svg(0).split('>', 1)[1]
    end = lambda w, r: f'<svg width="{w}" height="{w}" viewBox="18 18 72 72" style="border-radius:{r}">' + I.svg(0).split('>', 1)[1]
    open('sheet.html', 'w').write(f'''<html><body style="margin:0;padding:20px;background:#E9ECEF;font-family:Arial;display:flex;gap:24px;align-items:center">
    {vis(220, "50%")} {vis(150, "30%")} <img src="legacy.svg" width="72"><img src="legacy.svg" width="48">
    <div style="background:#2B2B2B;padding:14px;border-radius:14px;display:flex;gap:14px">{end(60, "50%")}{vis(60, "50%")}</div></body></html>''')
