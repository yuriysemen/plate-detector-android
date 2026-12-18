import sys
G={'A':"M0 40 L11 0 L22 40 M4.5 27 H17.5",
'2':"M1.5 10 Q2.5 2.3 11 2.3 Q19.7 2.3 19.7 10.5 Q19.7 16 14.5 21.5 L2 37.7 H22",
'3':"M2 6 Q5 2.3 11 2.3 Q19.5 2.3 19.5 10.5 Q19.5 18.6 10 18.6 Q21 18.6 21 28.6 Q21 37.7 11 37.7 Q4 37.7 1 33.5",
'4':"M16.5 40 V2.3 L1.5 28.5 H23",
'5':"M19.5 2.3 H4.5 L3.5 16.5 Q7 14.5 11.5 14.5 Q21 14.5 21 26.5 Q21 37.7 11.5 37.7 Q4.5 37.7 1.5 33.5"}
NAVY="#0E1A2B"; GREEN="#00E676"
# shapes: list of (kind, attrs) in 108 space
def shapes(variant):
    s=[]
    s.append(('fill',"#000000",0.35,"M26,47 h56 v18 h-56 z"))  # soft shadow
    s.append(('fill',"#F2F3F0",1,"M30.5,45 H77.5 A2.5,2.5 0 0 1 80,47.5 V60.5 A2.5,2.5 0 0 1 77.5,63 H30.5 A2.5,2.5 0 0 1 28,60.5 V47.5 A2.5,2.5 0 0 1 30.5,45 Z"))
    s.append(('fill',"#1E4FB8",1,"M30.5,45 H36 V63 H30.5 A2.5,2.5 0 0 1 28,60.5 V47.5 A2.5,2.5 0 0 1 30.5,45 Z"))
    s.append(('fill',"#4D8DF5",1,"M29.8,48 h4.4 v2.4 h-4.4 z"))
    s.append(('fill',"#FFD21F",1,"M29.8,50.4 h4.4 v2.4 h-4.4 z"))
    if variant=='bars':
        for x,w in [(39,10),(52,16),(71,6)]:
            s.append(('fill',"#121417",1,f"M{x},50.5 h{w} v7 h-{w} z"))
    else:
        sc=0.29; x=40.2
        for ch in "2345":
            d=G[ch]; s.append(('glyph',d,x,48.2,sc)); x+=9.6
    # green detection corners
    for (cx,cy,dx,dy) in [(24,40,1,1),(84,40,-1,1),(24,68,1,-1),(84,68,-1,-1)]:
        s.append(('stroke',GREEN,f"M{cx},{cy+dy*9} V{cy} H{cx+dx*9}"))
    return s
def svg(variant,size,legacy=False):
    out=[f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="{ "9 9 90 90" if legacy else "0 0 108 108"}">']
    if legacy: out.append(f'<rect x="11" y="11" width="86" height="86" rx="18" fill="{NAVY}"/>')
    else: out.append(f'<rect width="108" height="108" fill="{NAVY}"/>')
    for sh in shapes(variant):
        if sh[0]=='fill': out.append(f'<path d="{sh[3]}" fill="{sh[1]}" fill-opacity="{sh[2]}"{" filter=\"url(#b)\"" if sh[2]<1 else ""}/>')
        elif sh[0]=='stroke': out.append(f'<path d="{sh[2]}" fill="none" stroke="{sh[1]}" stroke-width="3.4" stroke-linecap="round" stroke-linejoin="round"/>')
        else: out.append(f'<path d="{sh[1]}" transform="translate({sh[2]} {sh[3]}) scale({sh[4]})" fill="none" stroke="#121417" stroke-width="6.2" stroke-linejoin="miter" stroke-miterlimit="1.5"/>')
    out.insert(1,'<defs><filter id="b"><feGaussianBlur stdDeviation="1.2"/></filter></defs>')
    out.append('</svg>'); return '\n'.join(out)
if __name__=='__main__':
    v=sys.argv[1]
    open(f'{v}_full.svg','w').write(svg(v,512))
    open(f'{v}_legacy.svg','w').write(svg(v,192,True))
