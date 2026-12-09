#!/usr/bin/env python3
"""Create EliteSMP launcher artwork from the two images supplied by the server owner.

Usage: python3 tools/create_elitesmp_art.py LOGO.jpg BANNER.png [RESOURCE_DIR]
Creates a cropped still and a looping, launcher-made highlight animation. No network needed.
Requires Pillow. The uploaded original artwork is not fetched by this script.
"""
import math
import random
import sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter

logo_path, banner_path = map(Path, sys.argv[1:3])
out = Path(sys.argv[3]) if len(sys.argv) > 3 else Path('app/src/main/res/drawable-nodpi')
out.mkdir(parents=True, exist_ok=True)
resample = Image.Resampling.LANCZOS
# Keep the supplied logo intact; crop excess empty black, then fit it to a square.
logo = Image.open(logo_path).convert('RGB').crop((75, 170, 860, 790))
logo.thumbnail((238, 238), resample)
icon = Image.new('RGB', (256, 256), (0, 0, 0))
icon.paste(logo, ((256-logo.width)//2, (256-logo.height)//2))
icon.save(out / 'elitesmp_server_icon.png', optimize=True)

# The supplied collaboration artwork has large empty margins. Crop those while
# retaining both whole logos and the multiplication sign: no invented art/text.
base = Image.open(banner_path).convert('RGB').crop((45, 190, 1335, 680))
base = base.resize((645, 245), resample)
base.save(out / 'elitesmp_server_banner_still.jpg', quality=93, optimize=True)

# Create a looping highlight from the supplied image, not a claimed official
# EliteSMP animation. Periodic glows and sparkles loop without a jump.
rng = random.Random(906414)
stars = [(rng.randrange(12, 633), rng.randrange(12, 235), rng.randrange(2, 5), rng.random() * math.tau)
         for _ in range(16)]
frames = []
for i in range(48):
    phase = math.tau * i / 48
    glow = Image.new('RGBA', base.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(glow)
    # Background-only sweeping light: never obscure the brands or address.
    for x, colour in [(120, (0, 220, 225)), (515, (160, 215, 255))]:
        x += int(18 * math.sin(phase + x))
        d.ellipse((x-95, 78, x+95, 220), fill=(*colour, 12 + int(4 * (1+math.sin(phase)))))
    glow = glow.filter(ImageFilter.GaussianBlur(25))
    frame = Image.alpha_composite(base.convert('RGBA'), glow)
    sparkle = Image.new('RGBA', base.size, (0, 0, 0, 0))
    sd = ImageDraw.Draw(sparkle)
    for x, y, size, offset in stars:
        wave = max(0.0, math.sin(phase + offset)) ** 10
        alpha = int(135 * wave)
        if alpha:
            sd.line((x-size*2, y, x+size*2, y), fill=(185, 255, 255, alpha), width=1)
            sd.line((x, y-size*2, x, y+size*2), fill=(255, 255, 255, alpha), width=1)
    frame = Image.alpha_composite(frame, sparkle).convert('RGB')
    frames.append(frame.quantize(colors=128, method=Image.Quantize.MEDIANCUT, dither=Image.Dither.NONE))
frames[0].save(out / 'elitesmp_server_banner.gif', save_all=True, append_images=frames[1:],
               duration=100, loop=0, optimize=True, disposal=2)
print('Created EliteSMP icon, still and 48-frame looping banner in', out)
