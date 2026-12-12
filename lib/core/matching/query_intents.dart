/// A criterion extracted from the user's natural-language query by simple
/// rules. Used by the deterministic ranker (fallback / grounding) and shown
/// in the UI as "how the query was understood".
class QueryIntent {
  const QueryIntent(this.id, {this.weight = 1.0, this.negated = false, this.arg});

  final String id;
  final double weight;
  final bool negated;

  /// Extra argument, e.g. the file letter for [Intents.openFile].
  final String? arg;

  String get label {
    final base = Intents.labels[id] ?? id;
    final withArg = arg == null ? base : '$base $arg';
    return negated ? 'избегать: $withArg' : withArg;
  }

  @override
  bool operator ==(Object other) =>
      other is QueryIntent && other.id == id && other.negated == negated && other.arg == arg;

  @override
  int get hashCode => Object.hash(id, negated, arg);

  @override
  String toString() => 'QueryIntent($id${arg != null ? ':$arg' : ''}${negated ? ', negated' : ''}, w=$weight)';
}

abstract final class Intents {
  static const sacrifice = 'sacrifice';
  static const pawnSacrifice = 'pawn_sacrifice';
  static const exchangeSacrifice = 'exchange_sacrifice';
  static const pieceSacrifice = 'piece_sacrifice';
  static const queenSacrifice = 'queen_sacrifice';
  static const kingAttack = 'king_attack';
  static const mate = 'mate';
  static const initiative = 'initiative';
  static const queensTraded = 'queens_traded';
  static const queensKept = 'queens_kept';
  static const simplification = 'simplification';
  static const endgame = 'endgame';
  static const extraPawn = 'extra_pawn';
  static const materialAdvantage = 'material_advantage';
  static const quiet = 'quiet';

  /// A quiet move inside a combination (no check, no capture), as puzzle
  /// collections call it.
  static const quietMove = 'quiet_move';
  static const sharp = 'sharp';
  static const centerOpened = 'center_opened';
  static const openFile = 'open_file';
  static const fileOpened = 'file_opened';
  static const pawnStorm = 'pawn_storm';
  static const passedPawn = 'passed_pawn';
  static const isolatedPawn = 'isolated_pawn';
  static const doubledPawns = 'doubled_pawns';
  static const pin = 'pin';
  static const fork = 'fork';
  static const checks = 'checks';
  static const castles = 'castles';
  static const promotion = 'promotion';
  static const best = 'best';
  static const winning = 'winning';
  static const equal = 'equal';
  static const ownKingSafe = 'own_king_safe';
  static const bishopPair = 'bishop_pair';
  static const outpost = 'outpost';
  static const weakSquares = 'weak_squares';
  static const badBishop = 'bad_bishop';
  static const oppositeBishops = 'opposite_bishops';
  static const minorityAttack = 'minority_attack';
  static const kingWalk = 'king_walk';
  static const fortress = 'fortress';
  static const perpetual = 'perpetual';
  static const prophylaxis = 'prophylaxis';

  static const labels = <String, String>{
    sacrifice: 'жертва',
    pawnSacrifice: 'жертва пешки',
    exchangeSacrifice: 'жертва качества',
    pieceSacrifice: 'жертва фигуры',
    queenSacrifice: 'жертва ферзя',
    kingAttack: 'атака на короля',
    mate: 'мат',
    initiative: 'инициатива',
    queensTraded: 'размен ферзей',
    queensKept: 'сохранить ферзей',
    simplification: 'размены/упрощение',
    endgame: 'эндшпиль',
    extraPawn: 'лишняя пешка',
    materialAdvantage: 'выигрыш материала',
    quiet: 'спокойная игра',
    quietMove: 'тихий ход',
    sharp: 'острая игра',
    centerOpened: 'вскрытие центра',
    openFile: 'вскрытие вертикали',
    fileOpened: 'вскрытие линий',
    pawnStorm: 'пешечный штурм',
    passedPawn: 'проходная пешка',
    isolatedPawn: 'изолированная пешка',
    doubledPawns: 'сдвоенные пешки',
    pin: 'связка',
    fork: 'вилка',
    checks: 'шахи',
    castles: 'рокировка',
    promotion: 'превращение пешки',
    best: 'сильнейший вариант',
    winning: 'выигрыш',
    equal: 'равенство',
    ownKingSafe: 'безопасность своего короля',
    bishopPair: 'два слона',
    outpost: 'форпост',
    weakSquares: 'слабые поля',
    badBishop: 'плохой слон',
    oppositeBishops: 'разноцветные слоны',
    minorityAttack: 'атака меньшинства',
    kingWalk: 'поход короля',
    fortress: 'крепость',
    perpetual: 'вечный шах',
    prophylaxis: 'профилактика',
  };
}

class _Rule {
  const _Rule(this.id, this.pattern, {this.weight = 1.0, this.negatable = true});
  final String id;

  /// Regex source; `{L}` / `{R}` are replaced by Cyrillic-aware word
  /// boundaries (JS-style `\b` only knows ASCII letters).
  final String pattern;
  final double weight;
  final bool negatable;
}

/// Rule-based query understanding for Russian and English.
abstract final class QueryIntentParser {
  static const _l = r'(?<![а-яёa-z])';
  static const _r = r'(?![а-яёa-z])';

  /// Word characters including Cyrillic (`\w` is ASCII-only in Dart).
  static const _w = '[а-яёa-z0-9_]';

  static RegExp _re(String p) =>
      RegExp(p.replaceAll('{L}', _l).replaceAll('{R}', _r).replaceAll(r'\w', _w));

  static const _rules = <_Rule>[
    // queens — specific phrases first
    _Rule(Intents.queensTraded, r'без\s+ферз|queenless', negatable: false),
    _Rule(Intents.queensKept,
        r'сохран\w*\s+ферз|ферз\w*\s+на\s+доске|не\s+меня\w*\s+ферз|keep\w*\s+(the\s+)?queens|queens\s+on',
        negatable: false),
    _Rule(Intents.queensTraded,
        r'разме\w*\s+ферз|ферз\w*\s+разме|меня\w*\s+ферз|trad\w*\s+(of\s+)?(the\s+)?queens|queen\s*trade|exchang\w*\s+(of\s+)?(the\s+)?queens'),
    // king attack / mate
    _Rule(Intents.kingAttack,
        r'атак\w*(\s+\S+){0,3}?\s+корол|штурм\w*(\s+\S+){0,2}?\s+корол|охот\w*\s+на\s+корол|king\s*-?\s*(side\s+)?attack|attack\w*(\s+\S+){0,3}?\s+king|матов\w*\s+атак'),
    _Rule(Intents.kingAttack, r'{L}атак\w*|{L}attack\w*', weight: 0.7),
    _Rule(Intents.kingAttack, r'{L}(против|на)\s+(\S+\s+)?корол|against\s+(the\s+)?(\S+\s+)?king', weight: 0.8),
    _Rule(Intents.mate, r'{L}мат(ов\w*|у|ом|а|е)?{R}|checkmat|{L}mate{R}'),
    _Rule(Intents.initiative, r'инициатив|давлен|активн\w*\s+игр|initiative|pressure', weight: 0.7),
    // endgame & material
    _Rule(Intents.endgame, r'эндшпил|окончани|endgame|{L}ending'),
    _Rule(Intents.extraPawn,
        r'лишн\w*\s+пешк|пешк\w*\s+больше|на\s+пешку\s+больше|выигр\w*\s+пешк|extra\s+pawn|pawn\s+up|up\s+a\s+pawn|win\w*\s+a\s+pawn'),
    _Rule(Intents.materialAdvantage,
        r'выигр\w*\s+материал|лишн\w*\s+(фигур|качеств|ладь|кон|слон)|выигр\w*\s+(фигур|качеств)|материальн\w*\s+перевес|win\w*\s+material|material\s+advantage|win\w*\s+(a\s+)?piece'),
    // style
    _Rule(Intents.quietMove, r'{L}тих\w*\s+ход|quiet\s+moves?'),
    _Rule(Intents.quiet,
        r'{L}сух\w*|спокойн|{L}тих\w*\s+(игр|позиц)|позиционн|без\s+риска|надежн|солидн|quiet(?!\s+move)|{L}dry{R}|solid|risk\s*-?\s*free|positional|low\s*-?\s*risk',
        weight: 0.6,
        negatable: false),
    _Rule(Intents.sharp,
        r'{L}остр\w*|тактич|комбинац|осложн|агрессивн|sharp|tactic|complicat|combination|aggressive',
        weight: 0.6),
    // structure
    _Rule(Intents.centerOpened,
        r'(вскр\w*|откр\w*|ломать|взорв\w*|прорыв\w*)(\s+\S+){0,2}?\s+центр|центр\w*\s+(прорыв|вскры|открыт)|центральн\w*\s+прорыв|open\w*\s+(up\s+)?(the\s+)?cent|central\s+break|break\s+in\s+the\s+cent'),
    _Rule(Intents.pawnStorm, r'штурм|пешечн\w*\s+наступлен|pawn\s*storm|{L}storm'),
    _Rule(Intents.passedPawn, r'проходн|passed\s+pawn|passer'),
    _Rule(Intents.isolatedPawn, r'изолир|изолятор|isolated|{L}iqp{R}'),
    _Rule(Intents.doubledPawns, r'сдвоен|doubled'),
    // tactics
    _Rule(Intents.pin, r'связк|связыва|{L}pins?{R}|{L}pinn'),
    _Rule(Intents.fork, r'вилк|двойн\w*\s+удар|fork|double\s+attack'),
    _Rule(Intents.checks, r'{L}шах(и|ов|ом|ами)?{R}|{L}checks?{R}', weight: 0.7),
    _Rule(Intents.castles, r'рокир|castl'),
    _Rule(Intents.promotion, r'превращ|провест\w*\s+(пешк|ферз)|в\s+(ферзи|дамки)|promot|queening'),
    _Rule(Intents.bishopPair, r'дв(а|ух)\s+слон|пар\w*\s+слон|bishop\s+pair|two\s+bishops'),
    // positional plans
    _Rule(Intents.outpost, r'форпост|опорн\w*\s+пункт|outpost'),
    _Rule(Intents.weakSquares,
        r'слаб\w*\s+(пол|клет)|{L}дыр\w*|ослаб\w*\s+(пол|клет)|weak\s+squares?|{L}holes?{R}'),
    _Rule(Intents.badBishop,
        r'плох\w*\s+слон|запер\w*(\s+\S+){0,2}?\s+слон|слон\w*,?(\s+\S+){0,2}?\s+запер|слон\w*\s+за\s+(сво\w*\s+)?пешк|bad\s+bishop'),
    _Rule(Intents.oppositeBishops, r'разноцветн|opposite[\s-]+colou?r\w*(\s+bishops)?|opposite\s+bishops'),
    _Rule(Intents.minorityAttack, r'атак\w*\s+меньшинств|minority\s+attack', negatable: false),
    _Rule(Intents.kingWalk,
        r'поход\w*\s+корол|марш\w*\s+корол|активн\w*\s+корол|корол\w*\s+(идет|пойдет|вперед|в\s+центр)|king\s+(walk|march)|active\s+king'),
    _Rule(Intents.fortress,
        r'крепост|fortress|удерж\w*(\s+\S+){0,2}?\s+без\s+(пешк|материал|фигур)|без\s+(пешки|материала)\s+удерж'),
    _Rule(Intents.perpetual, r'вечн\w*\s+шах|perpetual'),
    _Rule(Intents.prophylaxis,
        r'профилакт|prophyla|предотвра\w*\s+(угроз|контригр|план|прорыв)|prevent\w*\s+(the\s+)?(threat|counterplay)',
        negatable: false),
    // evaluation wishes
    _Rule(Intents.best,
        r'лучш|сильнейш|сильн\w*\s+(ход|вариант|продолжен)|{L}best{R}|strongest|top\s+(engine\s+)?(move|line)',
        weight: 0.6,
        negatable: false),
    _Rule(Intents.equal, r'ничь|уравн|равенств|равн\w*\s+позиц|удерж|{L}draw|equaliz|{L}equal|hold\s+(the\s+)?position',
        weight: 0.6),
    _Rule(Intents.ownKingSafe,
        r'безопасн\w*\s+(сво\w*\s+)?корол|укрыт\w*\s+корол|king\s+safety|safe\s+king|защит\w*\s+(сво\w*\s+)?корол',
        negatable: false),
  ];

  static final _negation = _re(
    r'{L}(без|не|ни|избеж\w*|избег\w*|кроме|avoid\w*|without|no|not|never|prevent\w*|предотврат\w*){R}',
  );

  static final _sacrifice = _re(
    r'жертв|гамбит|sacrific|{L}sac{R}|gambit|'
    r'(отда\w*|подстав\w*|бросит\w*|бросая|сунуть|ставит\w*\s+под\s+бой)\s+(\S+\s+)?(пешк|фигур|качеств|ферз|слон|кон[яь]|ладь)|'
    r'give\s+up\s+(a\s+|the\s+)?(pawn|piece|bishop|knight|rook|queen|exchange)',
  );

  static final _sacKind = <String, RegExp>{
    Intents.pawnSacrifice: RegExp(r'пешк|пешечн|pawn|гамбит|gambit'),
    Intents.exchangeSacrifice: RegExp(r'качеств|exchange'),
    Intents.queenSacrifice: RegExp(r'ферз|queen'),
    Intents.pieceSacrifice: RegExp(r'фигур|кон[яьем]|слон|ладь|piece|knight|bishop|rook'),
  };

  static final _winning = _re(r'выигр\w*|побед\w*|решающ\w*|{L}win(s|ning)?{R}|crush\w*|decisive');
  static final _materialWords = RegExp(r'^\s*(пешк|материал|фигур|качеств|a\s+pawn|material|a\s+piece|pawn|piece)');
  static final _trades = _re(r'упрощ\w*|разме\w*|{L}меня(ть|ться|ет|ют|емся)|simplif\w*|{L}trad\w*|exchanges');
  static final _queenWords = RegExp(r'^\s*(ферз|of\s+the\s+queens|of\s+queens|queens)');

  static final _openFile = [
    _re(r'(?:вертикал\w*|лини\w*|file)\s+[«"' "'" r']?([a-h]){R}'),
    _re(r'{L}([a-h])\s*[-‑]?\s*(?:вертикал|file|лини)'),
  ];
  static final _openWord = RegExp(r'вскр|откр|open|ломать|прорыв');
  static final _genericFile = _re(r'вскр\w*\s+(лини|вертикал)|open\w*\s+(a\s+|the\s+)?(file|line)');

  static List<QueryIntent> parse(String query) {
    final q = query.toLowerCase().replaceAll('ё', 'е').replaceAll(RegExp(r'\s+'), ' ');
    final found = <QueryIntent>[];

    void add(QueryIntent i) {
      final existing = found.indexWhere((e) => e.id == i.id && e.arg == i.arg);
      if (existing == -1) {
        found.add(i);
      } else if (i.weight > found[existing].weight) {
        found[existing] = i;
      }
    }

    // Sacrifices: the kind is the first piece word that follows.
    // "жертва пешки", "пешечная жертва", "pawn sacrifice": take the piece
    // word closest to the sacrifice word (within the same clause).
    for (final m in _sacrifice.allMatches(q)) {
      final from = (m.start - 16).clamp(0, q.length);
      final to = (m.end + 30).clamp(0, q.length);
      final window = q.substring(from, to);
      final anchor = m.start - from;
      var id = Intents.sacrifice;
      var bestDist = 1 << 30;
      for (final e in _sacKind.entries) {
        for (final k in e.value.allMatches(window)) {
          if (m.group(0)!.contains(k.group(0)!)) {
            // "гамбит" is itself a pawn word
            id = e.key;
            bestDist = 0;
            continue;
          }
          final between = k.start < anchor
              ? window.substring(k.end, anchor)
              : window.substring((anchor + m.group(0)!.length).clamp(0, k.start), k.start);
          if (RegExp(r'[,.;]|\s(и|а|но|and|but)\s').hasMatch(between)) continue;
          final d = (k.start - anchor).abs();
          if (d < bestDist) {
            bestDist = d;
            id = e.key;
          }
        }
      }
      add(QueryIntent(id, negated: _isNegated(q, m.start)));
    }

    for (final rule in _rules) {
      for (final m in _re(rule.pattern).allMatches(q)) {
        add(QueryIntent(
          rule.id,
          weight: rule.weight,
          negated: rule.negatable && _isNegated(q, m.start),
        ));
      }
    }

    // "выиграть" — but "выиграть пешку/материал" is a material intent.
    for (final m in _winning.allMatches(q)) {
      if (_materialWords.hasMatch(q.substring(m.end))) continue;
      add(QueryIntent(Intents.winning, weight: 0.6, negated: _isNegated(q, m.start)));
    }

    // Trades / simplification — unless the trade is about queens.
    for (final m in _trades.allMatches(q)) {
      if (_queenWords.hasMatch(q.substring(m.end))) continue;
      add(QueryIntent(Intents.simplification, weight: 0.8, negated: _isNegated(q, m.start)));
    }

    // Opening a specific file: "вскрыть линию f", "f-file".
    var fileFound = false;
    for (var r = 0; r < _openFile.length; r++) {
      for (final m in _openFile[r].allMatches(q)) {
        final file = m.group(1)!;
        final ctx = q.substring((m.start - 25).clamp(0, q.length), (m.end + 10).clamp(0, q.length));
        if (r == 0 || _openWord.hasMatch(ctx)) {
          add(QueryIntent(Intents.openFile, arg: file, negated: _isNegated(q, m.start)));
          fileFound = true;
        }
      }
    }
    if (!fileFound) {
      final m = _genericFile.firstMatch(q);
      if (m != null) add(QueryIntent(Intents.fileOpened, negated: _isNegated(q, m.start)));
    }

    // "атака меньшинства" is a pawn plan, not an attack on the king; a
    // fortress "без пешки" is not a negated pawn wish.
    if (found.any((i) => i.id == Intents.minorityAttack)) {
      found.removeWhere((i) => i.id == Intents.kingAttack && i.weight < 0.8);
    }
    if (found.any((i) => i.id == Intents.perpetual)) {
      found.removeWhere((i) => i.id == Intents.checks);
    }

    // "избежать размена ферзей" => keep the queens.
    final negTrade = found.indexWhere((i) => i.id == Intents.queensTraded && i.negated);
    if (negTrade != -1) found[negTrade] = const QueryIntent(Intents.queensKept);

    return _dedupe(found);
  }

  static List<QueryIntent> _dedupe(List<QueryIntent> list) {
    final out = <QueryIntent>[];
    for (final i in list) {
      if (out.any((o) => o.id == i.id && o.arg == i.arg)) continue;
      out.add(i);
    }
    if (out.any((i) => i.id != Intents.sacrifice && i.id.endsWith('_sacrifice') && !i.negated)) {
      out.removeWhere((i) => i.id == Intents.sacrifice && !i.negated);
    }
    return out;
  }

  /// Negation if a negative word precedes the match within the same clause.
  static bool _isNegated(String q, int start) {
    final from = (start - 28).clamp(0, q.length);
    var window = q.substring(from, start);
    final clause = RegExp(r'[,.;:!?]|\s(и|а|но|and|but|or|или)\s').allMatches(window);
    if (clause.isNotEmpty) window = window.substring(clause.last.end);
    return _negation.hasMatch(window);
  }
}
