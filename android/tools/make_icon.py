"""Gera o ícone do app (asfalto + gota âmbar + faixa da estrada)."""
import os, sys
from PIL import Image, ImageDraw

def icon(size):
    S = 4 * size
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    d.rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * 0.22), fill="#1d2126")
    # estrada em perspectiva
    d.polygon([(S*0.30, S), (S*0.70, S), (S*0.54, S*0.58), (S*0.46, S*0.58)], fill="#3a4047")
    for y0, y1 in ((0.62, 0.68), (0.73, 0.81), (0.87, 0.97)):
        w = 0.006 + (y0 - 0.58) * 0.06
        d.polygon([(S*(0.5-w), S*y0), (S*(0.5+w), S*y0), (S*(0.5+w*1.3), S*y1), (S*(0.5-w*1.3), S*y1)], fill="#f3f4f2")
    # gota de chuva
    cx, cy, r = S*0.5, S*0.42, S*0.15
    d.ellipse([cx-r, cy-r, cx+r, cy+r], fill="#f2a900")
    d.polygon([(cx-r*0.866, cy-r*0.5), (cx+r*0.866, cy-r*0.5), (cx, cy-r*2.0)], fill="#f2a900")
    d.ellipse([cx-r*0.55, cy-r*0.25, cx-r*0.2, cy+r*0.35], fill="#ffd25e")
    return im.resize((size, size), Image.LANCZOS)

out = sys.argv[1]
for name, px in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    p = os.path.join(out, "mipmap-" + name)
    os.makedirs(p, exist_ok=True)
    icon(px).save(os.path.join(p, "ic_launcher.png"))
icon(512).save(os.path.join(out, "..", "icon-512.png"))
