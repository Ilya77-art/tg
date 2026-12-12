import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:math' as math;

import 'package:dartchess/dartchess.dart' hide File;

import 'engine_models.dart';
import 'zobrist.dart';

/// Finished Stockfish searches remembered by the Zobrist key of their
/// position (and the `searchmoves`, if restricted): a position seen again —
/// by another move order, in another mode, after a restart — is not
/// searched again when a remembered search is deep and wide enough.
///
/// Least recently used positions go first; the cache is kept in a JSON file
/// on the device.
class PositionCache {
  PositionCache({this.capacity = 3000, this.file, this.saveDelay = const Duration(seconds: 3)});

  final int capacity;

  /// Near the fifty-move rule the evaluation depends on the move counter,
  /// which the hash leaves out: such positions are searched afresh.
  static const nearFiftyMoves = 60;

  /// Where the cache is kept; `null`: in memory only.
  final Future<File> Function()? file;
  final Duration saveDelay;

  /// In order of use, the least recent first.
  final _entries = <String, _Entry>{};
  Timer? _saveTimer;

  int hits = 0;
  int misses = 0;

  int get length => _entries.length;

  static String _key(int hash, List<String> searchMoves) =>
      searchMoves.isEmpty ? Zobrist.hex(hash) : '${Zobrist.hex(hash)}|${([...searchMoves]..sort()).join(' ')}';

  /// A remembered search of [fen] that answers [config]: at least as deep,
  /// with at least as many lines (or every legal move). Its lines are for
  /// [fen]; the result is marked [AnalysisResult.fromCache].
  AnalysisResult? lookup(String fen, EngineConfig config) {
    final depth = config.depth;
    if (depth == null) return null;
    final Position pos;
    try {
      pos = Chess.fromSetup(Setup.parseFen(fen));
    } catch (_) {
      return null;
    }
    if (pos.halfmoves >= nearFiftyMoves) return null;
    final k = _key(Zobrist.hash(pos), config.searchMoves);
    final e = _entries[k];
    if (e == null ||
        e.identity != Zobrist.identity(pos.fen) ||
        e.depth < depth ||
        (e.lines.length < config.multiPv && !e.complete)) {
      misses++;
      return null;
    }
    _entries
      ..remove(k)
      ..[k] = e;
    hits++;
    final lines = e.lines.take(config.multiPv).toList();
    return AnalysisResult(
      fen: fen,
      lines: lines,
      config: config,
      bestMove: lines.first.pvUci.first,
      fromCache: true,
      bestSince: e.bestSince,
    );
  }

  /// Remembers a finished search, unless a remembered one is already as deep
  /// and as wide.
  void store(AnalysisResult r) {
    final depth = r.config.depth;
    if (r.cancelled || r.fromCache || r.terminal != null || r.lines.isEmpty || depth == null) return;
    if (r.lines.any((l) => l.pvUci.isEmpty)) return;
    final Position pos;
    try {
      pos = Chess.fromSetup(Setup.parseFen(r.fen));
    } catch (_) {
      return;
    }
    if (pos.halfmoves >= nearFiftyMoves) return;
    final legal = r.config.searchMoves.isNotEmpty ? r.config.searchMoves.length : _legalCount(pos);
    final entry = _Entry(
      identity: Zobrist.identity(pos.fen),
      depth: math.min(depth, r.lines.map((l) => l.depth).reduce(math.min)),
      complete: r.lines.length >= legal,
      lines: r.lines,
      bestSince: r.bestSince,
    );
    final k = _key(Zobrist.hash(pos), r.config.searchMoves);
    final old = _entries[k];
    if (old != null &&
        old.identity == entry.identity &&
        old.depth >= entry.depth &&
        old.lines.length >= entry.lines.length) {
      return;
    }
    _entries
      ..remove(k)
      ..[k] = entry;
    while (_entries.length > capacity) {
      _entries.remove(_entries.keys.first);
    }
    _scheduleSave();
  }

  /// Legal moves as an engine counts them: a promotion is four moves,
  /// castling one.
  static int _legalCount(Position pos) {
    var n = 0;
    for (final MapEntry(key: from, value: to) in pos.legalMoves.entries) {
      final role = pos.board.roleAt(from);
      for (final t in to.squares) {
        if (role == Role.king && pos.board.pieceAt(t) == Piece(color: pos.turn, role: Role.rook)) {
          n++; // castling, king takes rook
        } else if (role == Role.king && (t.file - from.file).abs() == 2) {
          continue; // the same castling, written as the king's two steps
        } else {
          n += role == Role.pawn && (t.rank == Rank.first || t.rank == Rank.eighth) ? 4 : 1;
        }
      }
    }
    return n;
  }

  void clear() {
    _entries.clear();
    _scheduleSave();
  }

  // ------------------------------------------------------------ the file

  /// Reads the file kept on the device (a broken file is ignored).
  Future<void> load() async {
    final f = await file?.call();
    if (f == null || !f.existsSync()) return;
    try {
      final json = jsonDecode(await f.readAsString()) as Map<String, Object?>;
      if (json['v'] != 1) return;
      for (final e in (json['entries']! as List).cast<Map<String, Object?>>()) {
        final k = e['k']! as String;
        if (!_entries.containsKey(k)) _entries[k] = _Entry.fromJson(e);
      }
      while (_entries.length > capacity) {
        _entries.remove(_entries.keys.first);
      }
    } catch (_) {
      // A cache: start empty.
    }
  }

  /// Writes the cache now (also when the app goes to the background).
  Future<void> flush() async {
    _saveTimer?.cancel();
    _saveTimer = null;
    final f = await file?.call();
    if (f == null) return;
    final tmp = File('${f.path}.part');
    await tmp.writeAsString(
      jsonEncode({
        'v': 1,
        'entries': [for (final MapEntry(:key, :value) in _entries.entries) value.toJson(key)],
      }),
      flush: true,
    );
    await tmp.rename(f.path);
  }

  void _scheduleSave() {
    if (file == null) return;
    _saveTimer?.cancel();
    _saveTimer = Timer(saveDelay, () => unawaited(flush().catchError((_) {})));
  }

  void dispose() {
    _saveTimer?.cancel();
  }
}

class _Entry {
  _Entry({required this.identity, required this.depth, required this.complete, required this.lines, this.bestSince});

  /// The FEN without move counters, against hash collisions.
  final String identity;

  /// The depth every line reached.
  final int depth;

  /// The lines cover every legal (or allowed) move.
  final bool complete;
  final List<EngineLine> lines;

  /// [AnalysisResult.bestSince] of the search.
  final int? bestSince;

  Map<String, Object?> toJson(String key) => {
    'k': key,
    'p': identity,
    'd': depth,
    if (complete) 'c': true,
    'bs': ?bestSince,
    'l': [
      for (final l in lines)
        {
          'm': l.multipv,
          'd': l.depth,
          if (l.score.mate != null) 'mate': l.score.mate else 'cp': l.score.cp,
          if (l.wdl != null) 'w': [l.wdl!.win, l.wdl!.draw, l.wdl!.loss],
          'pv': l.pvUci.join(' '),
        },
    ],
  };

  factory _Entry.fromJson(Map<String, Object?> j) => _Entry(
    identity: j['p']! as String,
    depth: j['d']! as int,
    complete: j['c'] == true,
    bestSince: j['bs'] as int?,
    lines: [
      for (final l in (j['l']! as List).cast<Map<String, Object?>>())
        EngineLine(
          multipv: l['m']! as int,
          depth: l['d']! as int,
          score: l['mate'] != null ? EngineScore.mate(l['mate']! as int) : EngineScore.cp(l['cp']! as int),
          wdl: switch (l['w']) {
            [final int w, final int d, final int x] => Wdl(w, d, x),
            _ => null,
          },
          pvUci: (l['pv']! as String).split(' '),
        ),
    ],
  );
}
