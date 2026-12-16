"""Build the portable Windows x64 edition. Run from a Windows checkout."""
from pathlib import Path
import hashlib
import os
import shutil
import subprocess
import tempfile
import urllib.request
import zipfile

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / 'build' / 'portable'
APP = OUT / 'ChessLens'
ENGINE = APP / 'engine'
SF_URL = 'https://github.com/official-stockfish/Stockfish/releases/download/sf_19/stockfish-windows-x86-64-universal.zip'
SF_SHA = '3c8bf1f9ea66a09350a40df4f632288285ac206d99f33ab5842c408fc30b48a7'


def flutter(*args):
    subprocess.run([shutil.which('flutter'), *args], cwd=ROOT, check=True)


def runner():
    # Generate only the native wrapper, outside the existing mobile project.
    win = ROOT / 'windows'
    if not win.exists():
        with tempfile.TemporaryDirectory() as tmp:
            host = Path(tmp) / 'chess_lens'
            flutter('create', '--platforms=windows', '--org=com.chesslens',
                    '--project-name=chess_lens', '--no-pub', str(host))
            shutil.copytree(host / 'windows', win)
    for name in ['CMakeLists.txt', 'runner/main.cpp', 'runner/Runner.rc']:
        path = win / name
        text = path.read_text(encoding='utf-8')
        text = text.replace('"chess_lens"', '"ChessLens"').replace('"chess_lens.exe"', '"ChessLens.exe"')
        text = text.replace('size(1280, 720)', 'size(1120, 680)')
        path.write_text(text, encoding='utf-8')
    frame = win / 'runner/win32_window.cpp'
    text = frame.read_text(encoding='utf-8')
    frame.write_text(text.replace('ShowWindow(window_handle_, SW_SHOWNORMAL)',
                                  'ShowWindow(window_handle_, SW_SHOWMAXIMIZED)'), encoding='utf-8')
    path = win / 'runner/flutter_window.cpp'
    text = path.read_text(encoding='utf-8')
    if 'WM_GETMINMAXINFO' not in text:
        text = text.replace('switch (message) {', '''switch (message) {
    case WM_GETMINMAXINFO: {
      auto limits = reinterpret_cast<MINMAXINFO*>(lparam);
      const UINT dpi = GetDpiForWindow(hwnd);
      limits->ptMinTrackSize.x = MulDiv(760, dpi, 96);
      limits->ptMinTrackSize.y = MulDiv(560, dpi, 96);
      return 0;
    }''', 1)
        path.write_text(text, encoding='utf-8')
    subprocess.run(['powershell.exe', '-NoProfile', '-File', str(ROOT / 'tool/windows_icon.ps1')],
                   cwd=ROOT, check=True)


def engine():
    archive = OUT / 'sf19.zip'
    if not archive.exists() or hashlib.sha256(archive.read_bytes()).hexdigest() != SF_SHA:
        urllib.request.urlretrieve(SF_URL, archive)
    if hashlib.sha256(archive.read_bytes()).hexdigest() != SF_SHA:
        raise RuntimeError('Stockfish download checksum mismatch')
    # Preserve the source tree, authors and GPL included by the Stockfish team.
    with tempfile.TemporaryDirectory() as tmp:
        with zipfile.ZipFile(archive) as release:
            release.extractall(tmp)
        binary, = Path(tmp).rglob('stockfish*.exe')
        shutil.copytree(binary.parent, ENGINE)
        (ENGINE / binary.name).rename(ENGINE / 'stockfish.exe')
    if not (ENGINE / 'Copying.txt').exists() or not (ENGINE / 'src/Makefile').exists():
        raise RuntimeError('Missing Stockfish source or license')


def crt():
    base = Path(os.environ['ProgramFiles(x86)']) / 'Microsoft Visual Studio/Installer/vswhere.exe'
    where = subprocess.check_output([base, '-latest', '-products', '*',
                                     '-requires', 'Microsoft.VisualStudio.Component.VC.Tools.x86.x64',
                                     '-property', 'installationPath'], text=True).strip()
    dirs = sorted((Path(where) / 'VC/Redist/MSVC').glob('*/x64/Microsoft.VC*.CRT'))
    for dll in dirs[-1].glob('*.dll'):
        shutil.copy2(dll, APP / dll.name)
    for name in ['msvcp140.dll', 'vcruntime140.dll', 'vcruntime140_1.dll']:
        if not (APP / name).exists():
            raise RuntimeError(f'Missing {name}')


if __name__ == '__main__':
    if os.name != 'nt':
        raise SystemExit('Build on Windows with Flutter and Visual Studio C++ installed.')
    runner()
    flutter('pub', 'get')
    flutter('build', 'windows', '--release', '--build-name=3.2.0', '--build-number=10')
    if APP.exists():
        shutil.rmtree(APP)
    shutil.copytree(ROOT / 'build/windows/x64/runner/Release', APP)
    crt()
    engine()
    shutil.copy2(ROOT / 'WINDOWS.md', APP / 'Readme.txt')
    for item in ['ChessLens.exe', 'data/app.so', 'flutter_windows.dll', 'engine/stockfish.exe']:
        if not (APP / item).is_file():
            raise RuntimeError(f'Missing {item}')
    print('Portable app ready:', APP)
