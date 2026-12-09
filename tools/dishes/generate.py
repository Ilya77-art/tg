"""Генерирует картинки блюд справочника: sd-turbo (1–2 шага) + TAESD-декодер, CPU."""
import sys, os, time, hashlib
import torch
from diffusers import StableDiffusionPipeline, AutoencoderTiny, EulerAncestralDiscreteScheduler

model, taesd, prompts, out = sys.argv[1:5]
only = set(sys.argv[5].split(",")) if len(sys.argv) > 5 and sys.argv[5] else None
steps = int(os.environ.get("STEPS", "1"))
os.makedirs(out, exist_ok=True)
torch.set_num_threads(4)

pipe = StableDiffusionPipeline.from_pretrained(model, variant="fp16", torch_dtype=torch.float32,
                                               safety_checker=None, requires_safety_checker=False,
                                               vae=AutoencoderTiny.from_pretrained(taesd, torch_dtype=torch.float32))
pipe.set_progress_bar_config(disable=True)

TAIL = ("45 degree angle, soft natural daylight, warm beige linen tablecloth, shallow depth of field, "
        "appetizing, high detail, centered")
SERVE = {
    "Супы": "served in a white ceramic bowl",
    "Фрукты и овощи": "fresh, whole and one cut in half, on a light wooden board",
    "Напитки": "on a table, cafe style",
    "Продукты": "food product shot, on a light wooden kitchen table",
}
def style(section, d):
    for k, v in SERVE.items():
        if section.startswith(k):
            return f"professional food photography, {d}, {v}, {TAIL}"
    return f"professional food photography, {d}, served on a plain white ceramic plate, {TAIL}"

rows = []
section = ""
for line in open(prompts, encoding="utf-8"):
    if line.startswith("# ---"):
        section = line[5:].strip()
        continue
    if not line.strip() or line.startswith("#") or section.startswith("Не еда"):
        continue
    pid, descs = line.rstrip("\n").split("\t", 1)
    rows.append((pid, style(section, descs.split("|")[0].strip())))

done = 0
t0 = time.time()
for pid, d in rows:
    if only and pid not in only:
        continue
    path = os.path.join(out, pid + ".png")
    if os.path.exists(path):
        continue
    seed = int(hashlib.md5(pid.encode()).hexdigest()[:8], 16)
    g = torch.Generator("cpu").manual_seed(seed)
    img = pipe(d, num_inference_steps=steps, guidance_scale=0.0,
               width=512, height=512, generator=g).images[0]
    img.save(path)
    done += 1
    print(f"{done} {pid} {time.time()-t0:.0f}s", flush=True)
print("DONE", done, flush=True)
