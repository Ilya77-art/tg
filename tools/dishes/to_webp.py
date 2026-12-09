"""PNG 512×512 → assets/dishes/<id>.webp 384×384: столько хватает и строке списка, и карточке."""
import os, sys
from PIL import Image

src, dst = sys.argv[1:3]
os.makedirs(dst, exist_ok=True)
for name in sorted(os.listdir(src)):
    if not name.endswith(".png"):
        continue
    im = Image.open(os.path.join(src, name)).convert("RGB").resize((384, 384), Image.LANCZOS)
    im.save(os.path.join(dst, name[:-4] + ".webp"), "WEBP", quality=72, method=6)
