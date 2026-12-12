# Golden evaluation set

How well ChessLens understands a request and finds the line for it,
measured instead of guessed.

- `puzzles.csv` — 180 puzzles from the [Lichess puzzle database](https://database.lichess.org/#puzzles)
  (CC0), 20 for each of nine themes: mate in 2–3, fork, pin, sacrifice,
  kingside attack, promotion, quiet move, hanging piece, endgame. Sampled
  by `fetch_puzzles.py` (fixed seed, popular and often played puzzles,
  rating 1000–2300) from the Hugging Face copy `Lichess/chess-puzzles`.
- `puzzles_motifs.csv` — 120 more, 20 for each of six motifs the first
  set lacked: smothered mate, back-rank mate, double check, skewer,
  discovered attack, trapped piece (`fetch_puzzles.py … motifs`, another
  seed, none of the first 180).
- `test/golden/golden_set.json` — for each puzzle the position after the
  opponent's move and Stockfish's three best lines there (depth 14), built
  by `test/golden/generate_golden_test.dart`.
- `test/golden/golden_eval.dart` — the measures:
  - **ranking**: for a request («вилка», «связка», «тихий ход»…) a pool of
    the solution line, the other lines of its position and six sound
    solutions of puzzles on other themes; P@1, P@3, MRR of the solution;
  - **theme detection**: precision and recall of each intent against the
    Lichess themes;
  - **app scenarios**: what must keep working whatever the weights (an
    asked-for sacrifice that loses 2.5 pawns is still found);
  - **routing**: 30 requests and where the offline router must send them.
- `test/golden/golden_eval_test.dart` — runs with the other tests: the
  measures must not fall under the floor.
- `test/golden/query_set.dart`, `query_holdout.dart`,
  `query_recognition_test.dart` — how requests are read: 185 wordings
  (paraphrases, typos, negations, «X без Y», English) with the intents
  each must and must not give, split dev/test by a hash of the wording,
  and 60 held-out wordings written after the parser was tuned and
  measured once. The rules were written while the failures of both dev
  and test were in view, so only the held-out set is an honest measure:
  43 of 60 before, 54 of 60 after.

With 300 puzzles the pools of the first eight requests hold other
distractors than with 180, so their numbers moved (all eight: P@1
56.1 % → 54.6 %; «тихий ход» 40.9 % → 18.5 %, the motif puzzles bring
many sound quiet-looking solutions) without any change in the code.
- `test/golden/tune_ranker_test.dart` — tunes the ranker's weights on the
  train split (60 %), checks them on the test split with a paired bootstrap
  and writes `REPORT.md`.

```bash
python3 -I tool/golden/fetch_puzzles.py tool/golden/puzzles.csv
```

```bash
python3 -I tool/golden/fetch_puzzles.py tool/golden/puzzles_motifs.csv motifs tool/golden/puzzles.csv
```

```bash
STOCKFISH_PATH=/usr/games/stockfish flutter test test/golden/generate_golden_test.dart --tags golden-gen
```

```bash
flutter test test/golden/tune_ranker_test.dart --tags golden-tune
```
