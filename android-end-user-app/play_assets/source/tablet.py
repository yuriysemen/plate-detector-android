"""Tablet Play screenshots (7-inch and 10-inch) in the same staged demo style as the phone ones.

Writes tablet_<size>_<scene>.html next to this script; render each with headless Chrome at its
pixel size (see the printed commands). UI elements (top bar, box label) are sized in dp times the
tablet's density, so they look the size the app draws them on that screen, not scaled with the photo.
"""
import os
HERE = os.path.dirname(os.path.abspath(__file__))
SLIDE = os.path.join(HERE, '..', '..', '..', 'docs', 'presentation', 'slides', 'working.html')
src = open(SLIDE).read()
start = src.index('<g transform="translate(20 20) scale(0.575)">') + len('<g transform="translate(20 20) scale(0.575)">')
PLATE = src[start:src.index('<rect x="605" y="513"')]  # vector UA plate, in photo pixel coords (photo 1600x731)

SIZES = {'7in': (1920, 1080, 1.5), '10in': (2560, 1440, 2.0)}       # width, height, density
SCENES = {'detection': (150, 0, 1300, 731.25), 'zoom': (367, 214, 866, 487.1)}  # 16:9 crops of the photo

def page(W, H, d, vb):
    vx, vy, vw, vh = vb
    s = W / vw                                # photo px -> screen px
    lab_font = 14 * d / s                     # app label: 14dp text, 4dp padding
    pad = 4 * d / s
    tw = lab_font * 8.9                       # approx width of "96% | AA 2345 BC"
    lab_h = lab_font * 1.35 + 2 * pad
    bar_h = 64 * d
    return f'''<!DOCTYPE html><html><head><meta charset="utf-8"><style>html,body{{margin:0;width:{W}px;height:{H}px;overflow:hidden;background:#000}}</style></head><body>
<div style="position:relative;width:{W}px;height:{H}px">
<svg viewBox="{vx} {vy} {vw} {vh}" preserveAspectRatio="xMidYMid slice" style="position:absolute;inset:0;width:100%;height:100%">
<image href="car-front.jpg" x="0" y="0" width="1600" height="731"/>{PLATE}
<rect x="605" y="513" width="390" height="120" fill="none" stroke="#00E676" stroke-width="{3 * d / s:.2f}"/>
<rect x="605" y="{513 - lab_h:.2f}" width="{tw + 2 * pad:.2f}" height="{lab_h:.2f}" fill="#000" fill-opacity=".63"/>
<text x="{605 + pad:.2f}" y="{513 - pad - lab_font * 0.3:.2f}" font-family="Roboto,Arial,sans-serif" font-size="{lab_font:.2f}" fill="#fff">96% | AA 2345 BC</text></svg>
<div style="position:absolute;left:0;top:0;right:0;height:{bar_h * 1.6:.0f}px;background:linear-gradient(#0000008c,#0000)"></div>
<svg width="{W}" height="{H}" style="position:absolute;inset:0">
<path d="M{16*d} {26*d} H{36*d} M{16*d} {32*d} H{36*d} M{16*d} {38*d} H{36*d}" stroke="#fff" stroke-width="{2.2*d}" stroke-linecap="round"/>
<text x="{W/2}" y="{38*d}" text-anchor="middle" font-family="Roboto,Arial,sans-serif" font-size="{18*d}" font-weight="600" fill="#fff">DETECTED</text>
<circle cx="{W - 26*d}" cy="{32*d}" r="{6*d}" fill="#FF5252"/></svg></div></body></html>'''

if __name__ == '__main__':
    for size, (W, H, d) in SIZES.items():
        for scene, vb in SCENES.items():
            name = f'tablet_{size}_{scene}'
            open(os.path.join(HERE, name + '.html'), 'w').write(page(W, H, d, vb))
            print(f'chrome --headless=new --hide-scrollbars --window-size={W},{H} --screenshot={name}.png {name}.html')
