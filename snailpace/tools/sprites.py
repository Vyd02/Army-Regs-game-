"""Draws the snail sprites and launcher icon. Run from the snailpace folder: python3 tools/sprites.py"""
import math
from PIL import Image
INK=(35,20,50); OUT="app/src/main/res/"
SHELL=[(122,18,72),(178,30,88),(232,62,104),(255,112,120),(255,176,150)]
BODY=[(196,128,72),(236,176,92),(255,214,124),(255,240,176)]
W,H=60,42
def ramp(c,v): return c[max(0,min(len(c)-1,int(v*len(c))))]
def draw(mood,frame):
    px={}
    def disc(cx,cy,rx,ry,col,test=None):
        for y in range(H):
            for x in range(W):
                dx,dy=(x+.5-cx)/rx,(y+.5-cy)/ry
                if dx*dx+dy*dy<=1 and (test is None or test(x,y)):
                    v=.62-.38*dy-.22*dx; v+=.07*((x+y)%2-.5)
                    px[x,y]=ramp(col,v) if isinstance(col,list) else col
    hid=mood=="hiding"; bob=frame
    # foot: ripples between the two frames
    if hid: disc(25,38,16,3.4,BODY)
    else:
        disc(27+frame,37.5,23,3.8,BODY,lambda x,y:y<40)
        disc(6+frame,38.4,5,1.8,BODY)
        droop={"happy":0,"weary":2,"dizzy":4}[mood]
        for i in range(15):                       # neck rises to the head
            t=i/14; disc(37+t*9,36-t*(13-droop),5.2-t*.6,4.6,BODY)
        hx,hy=47,22+droop+bob
        disc(hx,hy,6.6,5.8,BODY)
        for s,(ex,lean) in enumerate(((44,-1),(50,2))):   # eye stalks
            top={"happy":10,"weary":14,"dizzy":17}[mood]+bob
            l=lean*{"happy":1,"weary":1.4,"dizzy":2}[mood]
            for i in range(24):
                t=i/23; x=int(ex+l*t); y=int(hy-3+(top-hy+3)*t)
                px[x,y]=BODY[2]; px[x+1,y]=BODY[1]
            x0,y0=int(ex+l),int(top)
            disc(x0+1,y0,3.1,3.1,(255,255,255))
            if mood=="happy":
                for d in ((1,-1),(2,-1),(1,0),(2,0),(1,1),(2,1)): px[x0+d[0],y0+d[1]]=INK
                px[x0+2,y0-1]=(255,255,255)
            elif mood=="weary":
                for a in range(-2,4):
                    for b in (-3,-2,-1): 
                        if (x0+a,y0+b) in px and px[x0+a,y0+b]==(255,255,255): px[x0+a,y0+b]=BODY[1]
                for a in (1,2): px[x0+a,y0]=px[x0+a,y0+1]=INK
            else:
                for d in ((-1,-2),(0,-1),(1,0),(2,1),(3,-2),(2,-1),(0,1),(-1,2) if frame else (3,2)): px[x0+d[0],y0+d[1]]=INK
        mx=48
        if mood=="happy":
            for d in ((-1,2),(0,3),(1,3),(2,3),(3,2)): px[mx+d[0],hy+d[1]]=INK
            for d in ((-4,2),(-3,2),(4,1)): px[mx+d[0],hy+d[1]]=(255,140,120)
        elif mood=="weary":
            for a in range(0,4): px[mx+a,hy+3]=INK
        else:
            for a in range(-1,4): px[mx+a,hy+2+(a%2)]=INK
            for b in range(3,6): px[mx+1,hy+b]=px[mx+2,hy+b]=(255,112,120)
    # shell with a spiral groove
    cx,cy,r=22,21.5+(3 if hid else 0),15.4
    for y in range(H):
        for x in range(W):
            dx,dy=x+.5-cx,y+.5-cy; d=math.hypot(dx,dy*1.04)
            if d<=r:
                a=math.atan2(dy,dx); turn=(d/r)*2.35-(a/(2*math.pi))
                g=turn%1; v=.60-.42*dy/r-.26*dx/r-.22*(g-.5)
                if (x+y)%2: v+=.05
                px[x,y]=(88,12,60) if g<.17 and d>1.5 else ramp(SHELL,v)
    for d in ((-8,-9),(-7,-10),(-6,-10),(-9,-8),(-9,-7),(-4,-11)): px[int(cx+d[0]),int(cy+d[1])]=(255,232,214)
    if hid:                                       # eyes peeking out of the opening
        disc(33,35,6.2,4.6,(60,10,46))
        for ex in (31,35):
            for a in (0,1):
                for b in ((0,1) if frame==0 else (1,)): px[ex+a,34+b]=(255,255,255)
    im=Image.new("RGBA",(W,H))
    for (x,y),c in px.items():
        if 0<=x<W and 0<=y<H: im.putpixel((x,y),c+(255,))
    out=im.copy()                                 # one-pixel ink outline
    for y in range(H):
        for x in range(W):
            if (x,y) not in px and any((x+a,y+b) in px for a,b in ((1,0),(-1,0),(0,1),(0,-1))): out.putpixel((x,y),INK+(255,))
    return out
sheet=Image.new("RGBA",(W*4,H*2),(174,224,92,255))
for i,m in enumerate(("happy","weary","dizzy","hiding")):
    for f in (0,1):
        s=draw(m,f); s.save(f"{OUT}drawable-nodpi/snail_{m}_{f}.png"); sheet.alpha_composite(s,(i*W,f*H))
ic=Image.new("RGBA",(108,108)); ic.alpha_composite(draw("happy",0),(24,33)); ic.resize((432,432),0).save(OUT+"mipmap-xxxhdpi/ic_fg.png")
import sys
if len(sys.argv)>1: sheet.resize((W*16,H*8),0).save(sys.argv[1])
