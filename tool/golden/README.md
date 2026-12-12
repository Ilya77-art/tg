# Golden evaluation set

How well ChessLens understands a request and finds the line for it,
measured instead of guessed.

- `puzzles.csv` — 180 puzzles from the [Lichess puzzle database](https://database.lichess.org/#puzzles)
  (CC0), 20 for each of nine themes: mate in 2–3, fork, pin, sacrifice,
  kingside attack, promotion, quiet move, hanging piece, endgame. Sampled
  by `fetch_puzzles.py` (fixed seed, popular and often played puzzles,
  rating 1000–2300) from the Hugging Face copy `Lichess/chess-puzzles`.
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
- `test/golden/tune_ranker_test.dart` — tunes the ranker's weights on the
  train split (60 %), checks them on the test split with a paired bootstrap
  and writes `REPORT.md`.

```bash
python3 -I tool/golden/fetch_puzzles.py tool/golden/puzzles.csv
```

```bash
STOCKFISH_PATH=/usr/games/stockfish flutter test test/golden/generate_golden_test.dart --tags golden-gen
```

```bash
flutter test test/golden/tune_ranker_test.dart --tags golden-tune
```
