# Картинки блюд справочника

Иллюстрации в `app/src/main/assets/dishes/<id>.webp` — по одной на блюдо из `assets/foods.tsv`.
Их рисует заранее, на компьютере, модель [SD-Turbo](https://huggingface.co/stabilityai/sd-turbo)
(Stability AI Community License) с декодером [TAESD](https://huggingface.co/madebyollin/taesd) (MIT):
один шаг, без guidance, на CPU — около 5 секунд на картинку. В приложение модель не входит.

1. `generate.py <sd-turbo> <taesd> tools/vision/photo_prompts.tsv out/` — картинка на каждое блюдо по
   первому английскому описанию из `photo_prompts.tsv` и общему стилю (белая тарелка, льняная скатерть,
   дневной свет). Seed — от id блюда, так что повторный запуск рисует то же самое; готовые файлы пропускаются.
2. `redraw.py <sd-turbo> <taesd> redraw.tsv redraw/` — блюда, которые с первого раза вышли непохожими,
   по уточнённым описаниям, по три варианта; лучший копируется поверх `out/<id>.png`.
3. `to_webp.py out/ app/src/main/assets/dishes/` — WebP 384×384, качество 72.

Зависимости: `torch`, `diffusers`, `transformers`, `accelerate`, `pillow`.
