"""Reference-mapped Midnight v3. Artwork authoring only (Pillow); not an APK build.
Maps the user's front/side/back character sheet to the standard SLIM 64x64 UV atlas.
Original lighting/glow cannot be geometry in a standard Minecraft skin.
The approved cape PNG is deliberately never modified.
"""
from PIL import Image,ImageEnhance
from pathlib import Path
import hashlib
R=Path(__file__).resolve().parents[1];out=R/'core/src/main/resources/skins'
ref=Image.open(R/'tools/artwork/midnight-reference.png').convert('RGB')
cape=out/'csx-default-cape.png';digest=hashlib.sha256(cape.read_bytes()).hexdigest()
skin=Image.new('RGBA',(64,64),(0,0,0,0))
def texture(rect,w,h):
    # Area sampling preserves the reference design instead of inventing new pixel lettering.
    tile=ref.crop(rect).resize((w,h),Image.Resampling.BOX).convert('RGBA')
    # Restore bright white detail attenuated by antialiasing in the rendered reference.
    pixels=list(tile.get_flattened_data()) if hasattr(tile, "get_flattened_data") else list(tile.getdata()); tile.putdata([tuple(min(255,round(c*1.22)) for c in px[:3])+(255,) if max(px[:3]) > 75 else px for px in pixels])
    return tile
def put(x,y,w,h,rect,flip=False):
    tile=texture(rect,w,h)
    if flip:tile=tile.transpose(Image.Transpose.FLIP_LEFT_RIGHT)
    skin.paste(tile,(x,y))
def solid(x,y,w,h,c):skin.paste(c,(x,y,x+w,y+h))
def cube(u,v,w,h,d,front,back,side,top):
    put(u+d,v,w,d,top)
    solid(u+d+w,v,w,d,(12,12,16,255))
    put(u,v+d,d,h,side)
    put(u+d,v+d,w,h,front)
    put(u+d+w,v+d,d,h,side,True)
    put(u+2*d+w,v+d,w,h,back)
# Coordinates are the orthographic Front, Side and Back views on the supplied character sheet.
cube(0,0,8,8,8,(552,49,693,191),(1034,51,1169,190),(796,49,929,191),(573,53,671,103))
cube(16,16,8,12,4,(558,194,687,398),(1034,195,1168,399),(820,193,892,399),(565,193,681,215))
# Three-pixel arms match the narrower reference sleeves.
for u,v,front,back in [(40,16,(505,194,556,399),(987,194,1035,399)),(32,48,(691,194,741,399),(1170,194,1216,399))]:
    cube(u,v,3,12,4,front,back,(820,195,890,397),(515,194,548,221))
# Front ankles/boots are black with a narrow white sole, not silver knee armour.
cube(0,16,4,12,4,(556,401,620,581),(1036,401,1100,581),(822,401,884,581),(558,402,616,419))
cube(16,48,4,12,4,(624,401,687,581),(1102,401,1165,581),(822,401,884,581),(627,402,683,419))
# Refine key features at 1-pixel resolution after downsampling: keep icy eyes and the face-covering mask.
# These do not change the silhouette or replace the chest emblem with block letters.
for x in [10,13]:skin.putpixel((x,13),(217,226,248,255))
for x in [10,13]:skin.putpixel((x,12),(245,248,255,255))
# Raised black hair: only upper bands + staggered fringe are opaque. No helmet-like full gray overlay.
for x,y,w,h,rect in [(40,0,8,8,(571,53,677,124)),(40,8,8,4,(554,54,691,124)),(32,8,8,5,(793,53,923,137)),(48,8,8,5,(793,53,923,137)),(56,8,8,5,(1035,53,1167,138))]:
    put(x,y,w,h,rect)
# One row of black tufts, never painting across the eyes.
for x in [40,43,44,47]:skin.putpixel((x,12),(12,12,17,255))
for y in [14,15]:
    for x in range(8,16):skin.putpixel((x,y),(17,17,22,255))
# Restore the two narrow sleeve bands with a distinct black gap at standard skin resolution.
for u,v in [(40,16),(32,48)]:
    for x in range(u,u+14):
        for dy,c in [(4,(211,211,223,255)),(5,(19,19,25,255)),(6,(199,199,213,255))]:skin.putpixel((x,v+4+dy),c)
# Very restrained jacket hem/collar shell; almost all garment detail remains sampled from reference.
for x in range(20,28):skin.putpixel((x,47),(19,19,25,255))
# Preserve the source sheet for reproducible authoring, but ship only the tiny UV texture.
skin.save(out/'csx-default-skin.png');skin.save(R/'app/src/main/res/drawable-nodpi/free_player.png')
assert hashlib.sha256(cape.read_bytes()).hexdigest()==digest
print('Reference-mapped slim skin created; approved cape unchanged:',digest)
