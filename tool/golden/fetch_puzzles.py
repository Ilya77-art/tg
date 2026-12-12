"""Samples puzzles for the golden evaluation set from the Lichess puzzle
database (CC0, https://database.lichess.org/#puzzles), as published on
Hugging Face (Lichess/chess-puzzles). Reads only the row groups it needs
over HTTP ranges.

    python3 -I tool/golden/fetch_puzzles.py tool/golden/puzzles.csv
    python3 -I tool/golden/fetch_puzzles.py tool/golden/puzzles_motifs.csv motifs tool/golden/puzzles.csv

Needs pyarrow and requests (which honours HTTPS_PROXY and
REQUESTS_CA_BUNDLE). Deterministic: the same seed gives the same puzzles.
"""

import csv
import io
import random
import sys

import pyarrow.parquet as pq
import requests

URL = 'https://huggingface.co/datasets/Lichess/chess-puzzles/resolve/main/data/train-00000-of-00003.parquet'
SEED = 20261212
PER_THEME = 20

# Lichess theme -> bucket. A puzzle goes to the first bucket it fits.
BUCKETS = [
    ('mate', {'mateIn2', 'mateIn3'}),
    ('fork', {'fork'}),
    ('pin', {'pin'}),
    ('sacrifice', {'sacrifice'}),
    ('kingside_attack', {'kingsideAttack'}),
    ('promotion', {'promotion'}),
    ('quiet', {'quietMove'}),
    ('hanging', {'hangingPiece'}),
    ('endgame', {'endgame'}),
]

# A second, separate sample (its own seed, so the first one stays as it
# is): motifs the app learned to recognise later. The rarest first.
MOTIF_SEED = SEED + 1
MOTIF_BUCKETS = [
    ('smothered_mate', {'smotheredMate'}),
    ('back_rank_mate', {'backRankMate'}),
    ('double_check', {'doubleCheck'}),
    ('skewer', {'skewer'}),
    ('discovered_attack', {'discoveredAttack'}),
    ('trapped_piece', {'trappedPiece'}),
]


class RangeFile(io.RawIOBase):
    """A read-only, seekable remote file: HTTP range requests in 1 MiB blocks."""

    BLOCK = 2 ** 20

    def __init__(self, url):
        self.session = requests.Session()
        r = self.session.get(url, headers={'Range': 'bytes=0-0'}, allow_redirects=True, timeout=60)
        r.raise_for_status()
        self.url = r.url
        self.size = int(r.headers['Content-Range'].split('/')[1])
        self.pos = 0
        self.blocks = {}

    def readable(self):
        return True

    def seekable(self):
        return True

    def tell(self):
        return self.pos

    def seek(self, offset, whence=0):
        self.pos = {0: offset, 1: self.pos + offset, 2: self.size + offset}[whence]
        return self.pos

    def _block(self, i):
        if i not in self.blocks:
            start = i * self.BLOCK
            end = min(self.size, start + self.BLOCK) - 1
            r = self.session.get(self.url, headers={'Range': f'bytes={start}-{end}'}, timeout=120)
            r.raise_for_status()
            self.blocks[i] = r.content
        return self.blocks[i]

    def readinto(self, b):
        n = min(len(b), self.size - self.pos)
        out = bytearray()
        while len(out) < n:
            i, off = divmod(self.pos + len(out), self.BLOCK)
            out += self._block(i)[off:off + n - len(out)]
        b[:n] = out
        self.pos += n
        return n


def main(out, buckets=BUCKETS, seed=SEED, exclude=frozenset()):
    rng = random.Random(seed)
    with io.BufferedReader(RangeFile(URL), buffer_size=2 ** 20) as f:
        pf = pq.ParquetFile(f)
        groups = list(range(pf.num_row_groups))
        rng.shuffle(groups)
        picked = {name: [] for name, _ in buckets}
        for g in groups:
            if all(len(v) >= PER_THEME for v in picked.values()):
                break
            t = pf.read_row_group(
                g, columns=['PuzzleId', 'FEN', 'Moves', 'Rating', 'Popularity', 'NbPlays', 'Themes']
            ).to_pylist()
            rng.shuffle(t)
            for row in t:
                if row['Popularity'] < 85 or row['NbPlays'] < 1000 or not 1000 <= row['Rating'] <= 2300:
                    continue
                if row['PuzzleId'] in exclude:
                    continue
                themes = set(row['Themes'])
                for name, wanted in buckets:
                    if themes & wanted:
                        if len(picked[name]) < PER_THEME:
                            picked[name].append((name, row))
                        break
    rows = [r for v in picked.values() for r in v]
    with open(out, 'w', newline='') as f:
        w = csv.writer(f)
        w.writerow(['bucket', 'id', 'fen', 'moves', 'rating', 'themes'])
        for name, r in rows:
            w.writerow([name, r['PuzzleId'], r['FEN'], r['Moves'], r['Rating'], ' '.join(r['Themes'])])
    print({k: len(v) for k, v in picked.items()})


if __name__ == '__main__':
    if len(sys.argv) > 2 and sys.argv[2] == 'motifs':
        with open(sys.argv[3]) as f:
            taken = frozenset(row['id'] for row in csv.DictReader(f))
        main(sys.argv[1], MOTIF_BUCKETS, MOTIF_SEED, taken)
    else:
        main(sys.argv[1])
