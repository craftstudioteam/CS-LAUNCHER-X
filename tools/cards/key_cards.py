#!/usr/bin/env python3
"""Key the flat dark field out of the Home picture cards and trim them to the artwork.

The pictures arrive as banners painted on a near-black field. Simply making "dark" transparent would also punch
holes in the characters, because their suits are the same black. So per card a pixel may be removed only when it is
neutral (no hue) and inside that card's luminance band, and only when it is connected to the image border through
such pixels - the artwork's own shading then never qualifies. "Mods & Packs" is the hard case: its field is a dead
flat black with exactly the value of the suit, and the only thing that tells them apart is that the artwork is
shaded, i.e. its luminance spread inside a 15x15 window is larger than one level.

After keying, the empty margin is trimmed away, so the card is exactly as big as the picture and the launcher can
paint nothing behind it.

Re-runnable and deterministic: the untouched pictures live in original/ next to this file.

    python3 tools/cards/key_cards.py [--proof]

--proof also writes build/card-proof.png, the five cards pasted over magenta, to be checked by eye.
"""
from PIL import Image, ImageFilter
import numpy as np
import os
import sys

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SRC = os.path.join(REPO, "tools", "cards", "original")
DST = os.path.join(REPO, "app", "src", "main", "res", "drawable-nodpi")

BAND = {  # per card: luminance window of the artwork's flat field, or "FLAT" (see above)
    "card_friends.webp": (4, 20),
    "card_mods.webp": "FLAT",
    "card_shop.webp": (4, 20),
    "card_skin.webp": (12, 31),
    "card_worlds.webp": (4, 20),
}
MARGIN = 2  # pixels of the field left around the trimmed box, so the soft edge is not cut off


def flood(cand, dark, h, w):
    """Border-connected part of `cand`, plus one pixel of the compressed halo (`dark`) eaten around the art."""
    reg = np.zeros((h, w), bool)
    reg[0] = cand[0]; reg[-1] = cand[-1]; reg[:, 0] = cand[:, 0]; reg[:, -1] = cand[:, -1]
    for _ in range(h + w):
        g = np.zeros_like(reg)
        g[1:] |= reg[:-1]; g[:-1] |= reg[1:]; g[:, 1:] |= reg[:, :-1]; g[:, :-1] |= reg[:, 1:]
        add = cand & ~reg & g
        if not add.any():
            break
        reg |= add
    g = np.zeros_like(reg)
    g[1:] |= reg[:-1]; g[:-1] |= reg[1:]; g[:, 1:] |= reg[:, :-1]; g[:, :-1] |= reg[:, 1:]
    return reg | (g & dark)


def build(name):
    lo_hi = BAND[name]
    a = np.asarray(Image.open(os.path.join(SRC, name)).convert("RGB")).astype(int)
    h, w = a.shape[:2]
    lum = a.max(axis=2)
    if lo_hi == "FLAT":
        pad = np.pad(lum, 7, mode="edge")
        spread = np.ptp(np.lib.stride_tricks.sliding_window_view(pad, (15, 15)), axis=(2, 3))
        cand = (lum <= 12) & (spread <= 1.0)
    else:
        lo, hi = lo_hi
        cand = (lum >= lo) & (lum <= hi) & ((lum - a.min(axis=2)) <= 8)
    bg = flood(cand, lum < 45, h, w)
    alpha = np.asarray(Image.fromarray(np.where(bg, 0, 255).astype(np.uint8), "L").filter(ImageFilter.GaussianBlur(0.5)))
    keep = alpha > 0
    rows, cols = np.where(keep.any(axis=1))[0], np.where(keep.any(axis=0))[0]
    y0, y1 = max(0, rows[0] - MARGIN), min(h, rows[-1] + 1 + MARGIN)
    x0, x1 = max(0, cols[0] - MARGIN), min(w, cols[-1] + 1 + MARGIN)
    rgba = np.dstack([a.astype(np.uint8), alpha])[y0:y1, x0:x1]
    out = os.path.join(DST, name)
    Image.fromarray(rgba, "RGBA").save(out, "WEBP", lossless=True, quality=100)
    print(f"{name}: keyed {bg.mean():.1%}, trimmed to {x1 - x0}x{y1 - y0} (was {w}x{h}), {os.path.getsize(out) // 1024} KiB")
    return out


def proof(files):
    W, H = 430, 330
    sheet = Image.new("RGB", (W * 3 + 40, H * 2 + 30), (255, 0, 255))
    for i, f in enumerate(files):
        im = Image.open(f).convert("RGBA")
        r = min(W / im.width, H / im.height)
        im = im.resize((int(im.width * r), int(im.height * r)), Image.LANCZOS)
        cell = Image.new("RGB", (W, H), (255, 0, 255))
        cell.paste(im, ((W - im.width) // 2, (H - im.height) // 2), im)
        sheet.paste(cell, (10 + (i % 3) * (W + 10), 10 + (i // 3) * (H + 10)))
    os.makedirs(os.path.join(REPO, "build"), exist_ok=True)
    sheet.save(os.path.join(REPO, "build", "card-proof.png"))
    print("wrote build/card-proof.png")


if __name__ == "__main__":
    files = [build(n) for n in sorted(BAND)]
    if "--proof" in sys.argv:
        proof(files)
