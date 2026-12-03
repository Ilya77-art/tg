#!/usr/bin/env python3
"""Embed the background music into index.html, so the game stays one self-contained file.

Each track in music/ becomes a <script type="audio/mpeg" id="mus-NAME"> block (base64) at the end of <body>,
between the <!-- music:begin --> and <!-- music:end --> markers. The browser doesn't run these blocks; the game
turns one into a blob URL the first time it plays. Run it again after changing a track: it replaces the old blocks.

Usage: python3 tools/embed-music.py [path/to/index.html]

How the tracks in music/ were made from the uploaded MP3s (same loudness, trailing silence cut so the loop doesn't
pause, cover art and tags dropped, 96 kbps stereo):
  ffmpeg -i IN.mp3 -map 0:a [-t END] -af volume=GAINdB -ar 44100 -ac 2 -c:a libmp3lame -b:a 96k -map_metadata -1 OUT.mp3
  berries  Sunny Afternoon Berries    -1.1 dB, -t 163.1
  clouds   Drifting Above the Clouds  -1.6 dB
  candy    Candy Shop Fun             -2.1 dB   ("Candy Shop Fun 1" was the same file)
  moon     Moonlit Garden Lullaby     -1.6 dB, -t 197.0
  (all four come out at about -16.5 LUFS)
"""
import base64, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
HTML = os.path.abspath(sys.argv[1]) if len(sys.argv) > 1 else os.path.join(ROOT, 'index.html')
TRACKS = [   # id (used by CONFIG.music.byArea), file, title
    ('berries', 'berries.mp3', 'Sunny Afternoon Berries'),
    ('clouds',  'clouds.mp3',  'Drifting Above the Clouds'),
    ('candy',   'candy.mp3',   'Candy Shop Fun'),
    ('moon',    'moon.mp3',    'Moonlit Garden Lullaby'),
]
BEGIN, END = '<!-- music:begin -->', '<!-- music:end -->'

blocks = []
for tid, fname, title in TRACKS:
    with open(os.path.join(ROOT, 'music', fname), 'rb') as f:
        data = base64.b64encode(f.read()).decode('ascii')
    blocks.append(f'<script type="audio/mpeg" id="mus-{tid}" data-title="{title}">{data}</script>')
section = BEGIN + '\n' + '\n'.join(blocks) + '\n' + END

with open(HTML, encoding='utf-8') as f:
    html = f.read()
if BEGIN in html:
    html = re.sub(re.escape(BEGIN) + r'.*?' + re.escape(END), lambda m: section, html, count=1, flags=re.S)
else:
    assert html.count('</body>') == 1, 'expected exactly one </body>'
    html = html.replace('</body>', section + '\n</body>')
with open(HTML, 'w', encoding='utf-8') as f:
    f.write(html)
print(f'embedded {len(TRACKS)} tracks into {HTML} ({os.path.getsize(HTML) / 1e6:.1f} MB)')
