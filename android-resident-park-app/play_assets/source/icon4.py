import math
from importlib.machinery import SourceFileLoader
G=SourceFileLoader('gen',''+__import__('os').path.join(__import__('os').path.dirname(__file__),'gen.py')+'').load_module().G
NAVY="#0E1A2B"; GREEN="#00E676"
UA=[(23.6,51.5),(24.4,51.9),(25.2,51.95),(26.1,51.9),(27.2,51.75),(27.8,51.6),(28.6,51.55),(29.3,51.4),(30.0,51.5),(30.6,51.3),(30.9,52.05),(31.8,52.1),(32.2,52.1),(32.9,52.25),(33.2,52.35),(33.8,52.35),(34.4,51.75),(34.1,51.65),(34.4,51.25),(35.4,50.8),(35.6,50.35),(36.6,50.25),(37.4,50.4),(38.2,50.0),(39.2,49.9),(40.15,49.6),(39.7,49.05),(40.1,48.8),(39.8,48.4),(39.7,47.85),(38.3,47.6),(38.25,47.1),(37.5,47.05),(36.3,46.7),(35.4,46.45),(34.8,46.2),(35.0,45.7),(35.9,45.45),(36.6,45.4),(36.4,45.1),(35.5,45.1),(35.0,44.8),(34.0,44.4),(33.4,44.55),(33.5,44.95),(32.5,45.4),(33.0,45.75),(33.6,45.9),(33.6,46.15),(32.6,46.05),(31.6,46.3),(32.0,46.5),(31.2,46.6),(30.75,46.4),(30.2,45.85),(29.65,45.6),(29.7,45.2),(28.2,45.45),(28.9,46.45),(29.6,46.4),(30.1,46.45),(29.6,47.3),(29.2,47.45),(29.1,47.95),(28.2,48.15),(27.6,48.45),(26.6,48.25),(24.9,47.75),(24.0,47.95),(23.2,48.0),(22.6,48.1),(22.15,48.4),(22.6,49.1),(22.7,49.6),(23.5,50.4),(24.1,50.9)]
def ua(cx,cy,w):
    pts=[(lo*0.656,-la) for lo,la in UA]; xs=[p[0] for p in pts]; ys=[p[1] for p in pts]
    s=w/(max(xs)-min(xs)); h=(max(ys)-min(ys))*s; ox=cx-w/2-min(xs)*s; oy=cy-h/2-min(ys)*s
    return "M"+" L".join(f"{x*s+ox:.2f},{y*s+oy:.2f}" for x,y in pts)+" Z"
def rr(x,y,w,h,r):  # rounded rect path
    return f"M{x+r:.2f},{y:.2f} H{x+w-r:.2f} A{r},{r} 0 0 1 {x+w:.2f},{y+r:.2f} V{y+h-r:.2f} A{r},{r} 0 0 1 {x+w-r:.2f},{y+h:.2f} H{x+r:.2f} A{r},{r} 0 0 1 {x:.2f},{y+h-r:.2f} V{y+r:.2f} A{r},{r} 0 0 1 {x+r:.2f},{y:.2f} Z"
def circ(cx,cy,r): return f"M{cx-r},{cy} A{r},{r} 0 1 0 {cx+r},{cy} A{r},{r} 0 1 0 {cx-r},{cy} Z"
# element model: ('fill',d,color,alpha) ('stroke',d,color,width,round) ('glyph',ch,x,y,scale) ('rot',deg,px,py,[elements])
def plate(x,y,w,digits="2345"):
    h=w*0.35; r=w*0.055; b=w*0.12; k=w/52
    E=[('fill',rr(x-1,y+2.5*k,w+2,h,r),"#000000",0.35),('fill',rr(x,y,w,h,r),"#F2F3F0",1),
       ('fill',f"M{x+r:.2f},{y} H{x+b:.2f} V{y+h:.2f} H{x+r:.2f} A{r:.2f},{r:.2f} 0 0 1 {x},{y+h-r:.2f} V{y+r:.2f} A{r:.2f},{r:.2f} 0 0 1 {x+r:.2f},{y} Z","#1E4FB8",1),
       ('fill',rr(x+1.9*k,y+3.7*k,4.7*k,2.6*k,0.01),"#4D8DF5",1),('fill',rr(x+1.9*k,y+6.3*k,4.7*k,2.6*k,0.01),"#FFD21F",1)]
    for i,ch in enumerate(digits): E.append(('glyph',ch,x+11.6*k+i*9.9*k,y+3.5*k,0.3*k))
    return E
def corners(x1,y1,x2,y2,a,w):
    return [('stroke',f"M{cx},{cy+dy*a} V{cy} H{cx+dx*a}",GREEN,w,True) for cx,cy,dx,dy in [(x1,y1,1,1),(x2,y1,-1,1),(x1,y2,1,-1),(x2,y2,-1,-1)]]
def barrier(px,py,ang,L,ph):
    top=py-ph
    arm=[('fill',rr(px,top+0.5,L,5,2.5),"#F2F3F0",1)]+[('fill',f"M{px+i*7},{top+0.5} h7 v5 h-7 z","#E53935",1) for i in range(1,int(L//7),2)]
    return [('fill',rr(px-3,top,6,ph,1.5),"#C9D3E0",1),('fill',rr(px-5.5,py-2.5,11,3,1.2),"#8A97A8",1),
            ('rot',-ang,px,top+3,arm),('fill',circ(px,top+3,4),"#C9D3E0",1),('stroke',circ(px,top+3,4),"#8A97A8",1,False)]
APPROVED="#00C853"
def approved(cx,cy,r):  # "approved" badge: green disc with a white tick, ringed in navy so it lifts off the plate
    tick=f"M{cx-0.48*r:.2f},{cy+0.03*r:.2f} L{cx-0.14*r:.2f},{cy+0.38*r:.2f} L{cx+0.5*r:.2f},{cy-0.34*r:.2f}"
    return [('fill',circ(cx,cy,r+1.6),NAVY,1),('fill',circ(cx,cy,r),APPROVED,1),('stroke',tick,"#FFFFFF",0.32*r,True)]
BADGE=approved(81,62,8.5)
BODY=[('fill',ua(54,40,76),"#1C3354",1),('stroke',ua(54,40,76),"#4D8DF5",1.4,True)]+barrier(25,80,20,46,20)+plate(33,66,44)+corners(28,61,82,86,7,3)+BADGE
# fit into the adaptive icon's visible circle: scale about the content centre
SCALE=0.76; CX,CY=54,51  # content centre -> moved to (54,54)
TX=54-CX*SCALE; TY=54-CY*SCALE
def svg_el(E):
    o=''
    for e in E:
        if e[0]=='fill': o+=f'<path d="{e[1]}" fill="{e[2]}" fill-opacity="{e[3]}"/>'
        elif e[0]=='stroke': o+=f'<path d="{e[1]}" fill="none" stroke="{e[2]}" stroke-width="{e[3]}"'+(' stroke-linecap="round" stroke-linejoin="round"' if e[4] else '')+'/>'
        elif e[0]=='glyph': o+=f'<path d="{G[e[1]]}" transform="translate({e[2]:.2f} {e[3]:.2f}) scale({e[4]:.4f})" fill="none" stroke="#121417" stroke-width="6.2" stroke-miterlimit="1.5"/>'
        else: o+=f'<g transform="rotate({e[1]} {e[2]} {e[3]})">'+svg_el(e[4])+'</g>'
    return o
def svg(size,vb="0 0 108 108",legacy=False):
    bg=f'<rect x="11" y="11" width="86" height="86" rx="19" fill="{NAVY}"/>' if legacy else f'<rect x="-20" y="-20" width="148" height="148" fill="{NAVY}"/>'
    return f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="{vb}">{bg}<g transform="translate({TX:.2f} {TY:.2f}) scale({SCALE})">{svg_el(BODY)}</g></svg>'
def xml_el(E,ind='        ',mono=False):
    o=''
    for e in E:
        if e[0]=='fill':
            if mono and e[2] in ("#000000",): continue
            col="#FFFFFFFF" if mono else e[2]
            o+=f'{ind}<path android:pathData="{e[1]}" android:fillColor="{col}"'+(f' android:fillAlpha="{e[3]}"' if e[3]!=1 and not mono else '')+' />\n'
        elif e[0]=='stroke':
            o+=f'{ind}<path android:pathData="{e[1]}" android:strokeColor="{"#FFFFFFFF" if mono else e[2]}" android:strokeWidth="{e[3]}"'+(' android:strokeLineCap="round" android:strokeLineJoin="round"' if e[4] else '')+' />\n'
        elif e[0]=='glyph':
            o+=f'{ind}<group android:translateX="{e[2]:.2f}" android:translateY="{e[3]:.2f}" android:scaleX="{e[4]:.4f}" android:scaleY="{e[4]:.4f}">\n{ind}    <path android:pathData="{G[e[1]]}" android:strokeColor="{"#FF000000" if mono else "#121417"}" android:strokeWidth="6.2" android:strokeMiterLimit="1.5" />\n{ind}</group>\n'
        else:
            o+=f'{ind}<group android:rotation="{e[1]}" android:pivotX="{e[2]}" android:pivotY="{e[3]}">\n'+xml_el(e[4],ind+'    ',mono)+f'{ind}</group>\n'
    return o
HDR='<?xml version="1.0" encoding="utf-8"?>\n<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="108dp"\n    android:height="108dp"\n    android:viewportWidth="108"\n    android:viewportHeight="108">\n'
def fg(mono=False):
    body=BODY
    if mono:  # monochrome: map outline, barrier post+arm, plate outline, digits cut-out look, corners
        # Themed icons tint every drawn pixel one colour, so the plate must be an outline (a filled
        # plate would hide its digits). Map: outline; barrier: solid; plate: outline + digits.
        body=[('stroke',BODY[1][1],"#fff",1.8,True)]
        for e in BODY[2:]:
            if e[0]=='fill' and e[2] in ("#000000","#1E4FB8","#4D8DF5","#FFD21F","#E53935"): continue
            if e[0]=='fill' and e[2]=="#F2F3F0": e=('stroke',e[1],"#fff",1.8,True)
            body.append(e)
        # badge: the corner it covers is dropped, the disc becomes an outline so the tick stays visible
        body=[e for e in body if not (e[0]=='stroke' and e[1].startswith("M82,68"))]
        body=[e for e in body if e not in BADGE]+[('stroke',BADGE[1][1],"#fff",1.8,True),BADGE[2]]
    return HDR+f'    <group android:translateX="{TX:.2f}" android:translateY="{TY:.2f}" android:scaleX="{SCALE}" android:scaleY="{SCALE}">\n'+xml_el(body,mono=mono)+'    </group>\n</vector>\n'
if __name__=='__main__':
    open('ic_launcher_foreground.xml','w').write('<!-- Gate barrier + Ukraine outline + detected plate. Generated by play_assets/source/icon4.py -->\n'.join(['',fg()]) if False else fg())
    open('ic_launcher_monochrome.xml','w').write(fg(True))
    open('full.svg','w').write(svg(512)); open('legacy.svg','w').write(svg(192,"9 9 90 90",True))
    open('store.svg','w').write(svg(512,"13 13 82 82"))
    vis=lambda w,r: f'<svg width="{w}" height="{w}" viewBox="18 18 72 72" style="border-radius:{r}">'+svg(0).split('>',1)[1]
    open('sheet.html','w').write(f'''<html><body style="margin:0;padding:20px;background:#E9ECEF;font-family:Arial;display:flex;gap:24px;align-items:center">
    <img src="store.svg" width="220"> {vis(150,"50%")} {vis(150,"30%")} <img src="legacy.svg" width="72"><img src="legacy.svg" width="48">
    <div style="background:#2B2B2B;padding:14px;border-radius:14px">{vis(60,"50%")}</div></body></html>''')
