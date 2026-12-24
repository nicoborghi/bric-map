#!/usr/bin/env python3
"""QR stampabile (docs/qr.png e docs/qr.pdf, A6). Punta alla pagina, quindi vale anche per le versioni future."""
from pathlib import Path
import qrcode
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent.parent
URL = "https://nicoborghi.github.io/bric-map/"
W, H = 1240, 1748
q = qrcode.QRCode(error_correction=qrcode.constants.ERROR_CORRECT_Q, box_size=20, border=4)
q.add_data(URL)
img = q.make_image(fill_color="#0B4A4D", back_color="white").convert("RGB").resize((820, 820), Image.NEAREST)
page = Image.new("RGB", (W, H), "#F6F3EC")
d = ImageDraw.Draw(page)


def font(size, w):
    f = ImageFont.truetype(str(ROOT / "app/src/main/res/font/bricolage.ttf"), size)
    val = {"weight": w, "width": 100, "optical size": min(96, size)}
    f.set_variation_by_axes([next(v for k, v in val.items() if k in (a["name"].decode() if isinstance(a["name"], bytes) else a["name"]).lower()) for a in f.get_variation_axes()])
    return f


d.rectangle((0, 0, W, 400), fill="#0F6466")
logo = Image.open(ROOT / "docs/icona-512.png").convert("RGBA").resize((200, 200), Image.LANCZOS)
page.paste(logo, (W // 2 - 330, 85), logo)
d.text((W / 2 + 105, 185), "Bric", font=font(190, 700), fill="#F6F3EC", anchor="mm")
d.text((W / 2, 330), "I tuoi sentieri in tasca", font=font(50, 400), fill="#F6F3EC", anchor="mm")
for x in range(0, W, 66):
    d.rectangle((x, 400, x + 54, 412), fill="#B8492A")
page.paste(img, ((W - 820) // 2, 510))
d.text((W / 2, 1440), "Inquadrami con il telefono", font=font(62, 600), fill="#22393B", anchor="mm")
d.text((W / 2, 1530), URL.removeprefix("https://").rstrip("/"), font=font(40, 400), fill="#4A5E5F", anchor="mm")
page.save(ROOT / "docs/qr.png", dpi=(300, 300))
page.save(ROOT / "docs/qr.pdf", resolution=300)
