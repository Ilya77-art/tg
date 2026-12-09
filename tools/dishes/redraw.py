"""Перерисовывает слабые картинки по уточнённым описаниям: два варианта на блюдо."""
import sys, os, hashlib
import torch
from diffusers import StableDiffusionPipeline, AutoencoderTiny
model, taesd, overrides, out = sys.argv[1:5]
os.makedirs(out, exist_ok=True)
torch.set_num_threads(4)
pipe = StableDiffusionPipeline.from_pretrained(model, variant="fp16", torch_dtype=torch.float32,
                                               safety_checker=None, requires_safety_checker=False,
                                               vae=AutoencoderTiny.from_pretrained(taesd, torch_dtype=torch.float32))
pipe.set_progress_bar_config(disable=True)
TAIL = "45 degree angle, soft natural daylight, warm beige linen tablecloth, shallow depth of field, appetizing, high detail, centered"
for line in open(overrides, encoding="utf-8"):
    if not line.strip(): continue
    pid, prompt = line.rstrip("\n").split("\t")
    for k in range(3):
        path = os.path.join(out, f"{pid}_{k}.png")
        if os.path.exists(path): continue
        seed = int(hashlib.md5(f"{pid}/{k}".encode()).hexdigest()[:8], 16)
        img = pipe(f"{prompt}, {TAIL}", num_inference_steps=1, guidance_scale=0.0, width=512, height=512,
                   generator=torch.Generator("cpu").manual_seed(seed)).images[0]
        img.save(path)
        print(pid, k, flush=True)
print("DONE", flush=True)
