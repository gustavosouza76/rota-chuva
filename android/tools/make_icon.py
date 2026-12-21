"""Gera o ícone do GS Moto (4.3): placa amarela de atenção com "GS" e gota de chuva, fundo asfalto.

Uso: python3 tools/make_icon.py res
Gera res/mipmap-*/ic_launcher.png, android/icon-512.png e os ícones do site em ../icons/
(icon-192, icon-512, maskable-512, apple-touch-icon) e o ícone da Play Store (play-512, sem cantos).
"""
import os, sys
from PIL import Image, ImageDraw, ImageFont

ASPHALT, AMBER, INK = "#1d2126", "#f2a900", "#111111"
FONTS = ["/usr/share/fonts/opentype/inter/InterDisplay-Black.otf",
         "/usr/share/fonts/opentype/inter/InterDisplay-ExtraBold.otf",
         "/usr/share/fonts/opentype/inter/Inter-ExtraBold.otf",
         "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"]

def font(px):
    for f in FONTS:
        if os.path.exists(f):
            return ImageFont.truetype(f, px)
    return ImageFont.load_default()

def icon(size, corner=0.22, scale=1.0):
    """corner: raio dos cantos (0 = quadrado, para Play Store e ícone adaptável);
    scale: tamanho da placa (menor no maskable, para caber na área segura)."""
    S = 4 * size
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    if corner: d.rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * corner), fill=ASPHALT)
    else: d.rectangle([0, 0, S, S], fill=ASPHALT)
    c, h = S / 2, S * 0.40 * scale            # centro e meia-diagonal da placa
    out = [(c, c - h), (c + h, c), (c, c + h), (c - h, c)]
    d.polygon(out, fill=INK)
    k = h * 0.90
    d.polygon([(c, c - k), (c + k, c), (c, c + k), (c - k, c)], fill=AMBER)
    # "GS" em preto, um pouco acima do centro
    f = font(int(h * 0.62))
    bb = d.textbbox((0, 0), "GS", font=f)
    tw, th = bb[2] - bb[0], bb[3] - bb[1]
    ty = c - th / 2 - bb[1] - h * 0.10
    d.text((c - tw / 2 - bb[0], ty), "GS", font=f, fill=INK)
    # três traços de chuva abaixo do texto
    y0, L, w = c + h * 0.30, h * 0.20, h * 0.075
    for dx in (-0.24, 0, 0.24):
        x = c + dx * h
        d.line([(x + L * 0.25, y0), (x - L * 0.25, y0 + L)], fill=INK, width=int(w))
    return im.resize((size, size), Image.LANCZOS)

res = sys.argv[1]
root = os.path.abspath(os.path.join(res, "..", ".."))
for name, px in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    p = os.path.join(res, "mipmap-" + name)
    os.makedirs(p, exist_ok=True)
    icon(px).save(os.path.join(p, "ic_launcher.png"))
icon(512).save(os.path.join(res, "..", "icon-512.png"))
ic = os.path.join(root, "icons")
icon(192).save(os.path.join(ic, "icon-192.png"))
icon(512).save(os.path.join(ic, "icon-512.png"))
icon(512, corner=0, scale=0.80).save(os.path.join(ic, "maskable-512.png"))
icon(180, corner=0).convert("RGB").save(os.path.join(ic, "apple-touch-icon.png"))
icon(512, corner=0).convert("RGB").save(os.path.join(root, "android", "play-512.png"))
