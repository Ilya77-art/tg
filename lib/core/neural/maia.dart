import 'dart:async';
import 'dart:io';
import 'dart:isolate';
import 'dart:typed_data';

import 'package:crypto/crypto.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:http/http.dart' as http;

import '../cancel_token.dart';
import '../engine/engine_models.dart';
import 'lc0_network.dart';
import 'lc0_weights.dart';

/// Maia: Leela networks trained by the CSSLab (University of Toronto) to
/// predict the move a Lichess player of one rating band makes. The weights
/// are GPL-3.0, so the app downloads them from the authors' repository on
/// demand instead of shipping them.
enum MaiaLevel {
  r1100(1100, 1313193, 'e1cf1cd0c96b8a4fa6a275f4b9fd54ed1ffebf9fe44641b9fceded310e9619c4'),
  r1200(1200, 1249692, 'ead4ba953f233ae732999ebc1e2b675378148527ebcfad2f0acbc5e4c224d98e'),
  r1300(1300, 1244431, '36195f87bf4761834baa0bf87472b18509a7261a9d7d6f1a8443261369a733f2'),
  r1400(1400, 1328977, 'd5353ea6766356dad2d28920c6692f37a5f30963767f1a3105d33b4d0af011e8'),
  r1500(1500, 1258199, '35ab6f20421d59e1df3b17c5a5016947af4c6761368ef84044a9a9c7619a9a00'),
  r1600(1600, 1313870, 'd2c9e5948581acf4b9fc0b1e720c5dc0fe64ce80cfc4a239d3f8a42e1176c876'),
  r1700(1700, 1313415, 'd277eacd792d340a30abb464dc65127254e65cac57abca17facc469889b96478'),
  r1800(1800, 1289431, '0031ad7c4256b1fd09fbebd28418d644d68b26cd2a45df4967ccf5c7ec9c4965'),
  r1900(1900, 1262607, 'e2f565f42d7cd9f122557e6dc4eb84e5bbaedceda1d404dc485d3611c7c97a12');

  const MaiaLevel(this.rating, this.sizeBytes, this.sha256);

  final int rating;
  final int sizeBytes;
  final String sha256;

  String get fileName => 'maia-$rating.pb.gz';

  Uri get downloadUri => Uri.parse('https://raw.githubusercontent.com/CSSLab/maia-chess/master/maia_weights/$fileName');

  static const source = 'Maia (CSSLab, University of Toronto), GPL-3.0';

  /// The level closest to [rating].
  static MaiaLevel nearest(int rating) =>
      values.reduce((a, b) => (a.rating - rating).abs() <= (b.rating - rating).abs() ? a : b);
}

/// «12 %» with a narrow no-break space; «<1 %» for the long tail.
String humanPercent(double p) {
  final v = p * 100;
  if (v > 0 && v < 1) return '<1 %';
  return '${v.round()} %';
}

/// What a player of [level] would play in [fen], most likely first.
class HumanMoves {
  const HumanMoves({required this.level, required this.fen, required this.moves, this.wdl});

  final MaiaLevel level;
  final String fen;

  /// (UCI, SAN, probability), sorted by probability.
  final List<(String uci, String san, double p)> moves;

  /// The network's own outcome estimate, White's point of view.
  final Wdl? wdl;

  factory HumanMoves.fromPrediction(MaiaLevel level, String fen, Lc0Prediction p) {
    final pos = Chess.fromSetup(Setup.parseFen(fen));
    return HumanMoves(
      level: level,
      fen: fen,
      wdl: p.wdl,
      moves: [for (final (uci, prob) in p.policy) (uci, _san(pos, uci), prob)],
    );
  }

  static String _san(Position pos, String uci) {
    final m = Move.parse(uci);
    return m == null || !pos.isLegal(m) ? uci : pos.makeSan(m).$2;
  }

  /// Probability of [uci] (castling may be king→rook or king two squares).
  double probabilityOf(String uci) {
    for (final m in moves) {
      if (m.$1 == uci || _castleAlias(m.$1) == uci) return m.$3;
    }
    return 0;
  }

  /// 1-based place of [uci] among the moves, or null when it is not legal.
  int? rankOf(String uci) {
    for (var i = 0; i < moves.length; i++) {
      if (moves[i].$1 == uci || _castleAlias(moves[i].$1) == uci) return i + 1;
    }
    return null;
  }

  static String? _castleAlias(String uci) => switch (uci) {
    'e1h1' => 'e1g1',
    'e1a1' => 'e1c1',
    'e8h8' => 'e8g8',
    'e8a8' => 'e8c8',
    _ => null,
  };

  (String uci, String san, double p)? get top => moves.firstOrNull;

  Map<String, Object?> toJson() => {
    'rating': level.rating,
    'moves': [
      for (final m in moves.take(5)) {'san': m.$2, 'p': double.parse(m.$3.toStringAsFixed(3))},
    ],
  };
}

/// Predicts human moves; the app's [MaiaWorker], or a fake in tests.
abstract interface class HumanMovePredictor {
  MaiaLevel get level;

  /// [fens]: the game from its first position to the one to predict (the
  /// network reads the last eight and looks for repetitions).
  Future<HumanMoves> predict(List<String> fens);

  Future<void> dispose();
}

class MaiaException implements Exception {
  const MaiaException(this.message);
  final String message;
  @override
  String toString() => message;
}

/// Runs one Maia network in its own isolate, so the board never stutters.
class MaiaWorker implements HumanMovePredictor {
  MaiaWorker._(this.level, this._isolate, this._inbox, this._replies, this.shape);

  @override
  final MaiaLevel level;
  final Isolate _isolate;
  final SendPort _inbox;
  final ReceivePort _replies;

  /// «6×64, SE».
  final String shape;

  final Map<int, Completer<Lc0Prediction>> _pending = {};
  var _next = 0;
  var _closed = false;

  static Future<MaiaWorker> spawn(MaiaLevel level, String path) async {
    final replies = ReceivePort();
    final isolate = await Isolate.spawn(_main, (replies.sendPort, path), debugName: 'maia-${level.rating}');
    final first = Completer<Object?>();
    late MaiaWorker worker;
    replies.listen((msg) {
      if (!first.isCompleted) {
        first.complete(msg);
        return;
      }
      final (int id, Lc0Prediction? p, String? error) = msg as (int, Lc0Prediction?, String?);
      final c = worker._pending.remove(id);
      if (c == null) return;
      if (p != null) {
        c.complete(p);
      } else {
        c.completeError(MaiaException(error ?? 'Maia не ответила'));
      }
    });
    final hello = await first.future;
    if (hello case (SendPort inbox, String shape)) {
      return worker = MaiaWorker._(level, isolate, inbox, replies, shape);
    }
    replies.close();
    isolate.kill();
    throw MaiaException('Не удалось загрузить Maia ${level.rating}: $hello');
  }

  static void _main((SendPort, String) args) {
    final (reply, path) = args;
    final Lc0Network net;
    try {
      net = Lc0Network(Lc0Weights.parse(File(path).readAsBytesSync()));
    } catch (e) {
      reply.send('$e');
      return;
    }
    final inbox = ReceivePort();
    reply.send((inbox.sendPort, net.weights.shape));
    inbox.listen((msg) {
      if (msg == null) {
        inbox.close();
        return;
      }
      final (int id, List<String> fens) = msg as (int, List<String>);
      try {
        final history = [for (final f in fens) Chess.fromSetup(Setup.parseFen(f), ignoreImpossibleCheck: true)];
        reply.send((id, net.evaluate(history), null));
      } catch (e) {
        reply.send((id, null, '$e'));
      }
    });
  }

  @override
  Future<HumanMoves> predict(List<String> fens) async {
    if (_closed) throw const MaiaException('Maia остановлена');
    if (fens.isEmpty) throw const MaiaException('Нет позиции');
    final id = _next++;
    final c = Completer<Lc0Prediction>();
    _pending[id] = c;
    _inbox.send((id, fens));
    final p = await c.future;
    return HumanMoves.fromPrediction(level, fens.last, p);
  }

  @override
  Future<void> dispose() async {
    if (_closed) return;
    _closed = true;
    _inbox.send(null);
    _replies.close();
    _isolate.kill(priority: Isolate.beforeNextEvent);
    for (final c in _pending.values) {
      c.completeError(const MaiaException('Maia остановлена'));
    }
    _pending.clear();
  }
}

/// Downloads Maia weights into the app's private storage and checks them.
class MaiaStore {
  MaiaStore({required this.directory, http.Client Function()? clientFactory})
    : _clientFactory = clientFactory ?? http.Client.new;

  final Future<Directory> Function() directory;
  final http.Client Function() _clientFactory;

  Future<File> _file(MaiaLevel level) async {
    final dir = Directory('${(await directory()).path}/maia');
    if (!dir.existsSync()) dir.createSync(recursive: true);
    return File('${dir.path}/${level.fileName}');
  }

  /// Path of downloaded weights of the right size, or null.
  Future<String?> installedPath(MaiaLevel level) async {
    final f = await _file(level);
    return f.existsSync() && f.lengthSync() == level.sizeBytes ? f.path : null;
  }

  Future<void> delete(MaiaLevel level) async {
    final f = await _file(level);
    if (f.existsSync()) f.deleteSync();
  }

  /// Downloads [level] (about 1.3 MB); returns the path.
  Future<String> download(MaiaLevel level, {void Function(double)? onProgress, CancelToken? cancel}) async {
    final have = await installedPath(level);
    if (have != null) return have;
    final client = _clientFactory();
    try {
      final res = await client.send(http.Request('GET', level.downloadUri)).timeout(const Duration(seconds: 30));
      if (res.statusCode != 200) throw MaiaException('Сервер вернул код ${res.statusCode}');
      if (cancel?.isCancelled ?? false) throw const MaiaException('Загрузка отменена');
      final bytes = BytesBuilder(copy: false);
      final done = Completer<void>();
      final sub = res.stream.listen(
        (chunk) {
          bytes.add(chunk);
          onProgress?.call((bytes.length / level.sizeBytes).clamp(0.0, 1.0));
        },
        onDone: () => done.isCompleted ? null : done.complete(),
        onError: (Object e) => done.isCompleted ? null : done.completeError(MaiaException('Обрыв загрузки: $e')),
        cancelOnError: true,
      );
      cancel?.onCancel(() {
        sub.cancel();
        if (!done.isCompleted) done.completeError(const MaiaException('Загрузка отменена'));
      });
      await done.future;
      final data = bytes.takeBytes();
      if (data.length != level.sizeBytes || sha256.convert(data).toString() != level.sha256) {
        throw MaiaException('Файл Maia ${level.rating} повреждён (не сходится контрольная сумма)');
      }
      final f = await _file(level);
      final part = File('${f.path}.part');
      await part.writeAsBytes(data, flush: true);
      await part.rename(f.path);
      return f.path;
    } on TimeoutException {
      throw const MaiaException('Сервер не отвечает');
    } on SocketException {
      throw const MaiaException('Нет сети');
    } finally {
      client.close();
    }
  }
}
