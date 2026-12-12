import 'dart:math' as math;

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

  // Tactical motifs, as puzzle collections name them.
  static const skewer = 'skewer';
  static const discoveredAttack = 'discovered_attack';
  static const doubleCheck = 'double_check';
  static const backRankMate = 'back_rank_mate';
  static const smotheredMate = 'smothered_mate';
  static const hangingPiece = 'hanging_piece';
  static const trappedPiece = 'trapped_piece';

  // Plans and structures the extractor measures along the line.
  static const kingInCenter = 'king_in_center';
  static const pawnMajority = 'pawn_majority';
  static const backwardPawn = 'backward_pawn';
  static const diagonalOpened = 'diagonal_opened';
  static const minorTrade = 'minor_trade';
  static const rookTrade = 'rook_trade';
  static const temporarySacrifice = 'temporary_sacrifice';
  static const halfOpenFile = 'half_open_file';
  static const development = 'development';
  static const centralization = 'centralization';
  static const space = 'space';
  static const stalemate = 'stalemate';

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
    skewer: 'линейный удар',
    discoveredAttack: 'вскрытое нападение',
    doubleCheck: 'двойной шах',
    backRankMate: 'мат по последней горизонтали',
    smotheredMate: 'спёртый мат',
    hangingPiece: 'незащищённая фигура',
    trappedPiece: 'ловля фигуры',
    kingInCenter: 'король соперника в центре',
    pawnMajority: 'пешечное большинство',
    backwardPawn: 'отсталая пешка',
    diagonalOpened: 'вскрытие диагонали',
    minorTrade: 'размен лёгких фигур',
    rookTrade: 'размен ладей',
    temporarySacrifice: 'временная жертва',
    halfOpenFile: 'полуоткрытая линия',
    development: 'развитие',
    centralization: 'централизация',
    space: 'пространство',
    stalemate: 'пат',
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

  static RegExp _re(String p) => RegExp(p.replaceAll('{L}', _l).replaceAll('{R}', _r).replaceAll(r'\w', _w));

  /// Keeping the opponent from castling: «не дать сопернику рокироваться»,
  /// «лишить короля рокировки», «нерокированный король». Not a negated wish
  /// to castle oneself.
  static const _castleDenial =
      r'не\s+да(ть|вать|вая|м)(\s+\S+){0,2}?\s+рокир\w*|(помеша\w*|меша\w*|лиши\w*|запрети\w*)(\s+\S+){0,2}?\s+рокир\w*|'
      r'{L}нерокир\w*|пока\s+(\S+\s+)?не\s+рокир\w*|(prevent\w*|stop\w*|deny\w*)(\s+\S+){0,2}?\s+castl\w*';

  static const _rules = <_Rule>[
    // queens — specific phrases first
    _Rule(Intents.queensTraded, r'без\s+ферз|queenless', negatable: false),
    _Rule(
      Intents.queensKept,
      r'сохран\w*\s+ферз|ферз\w*\s+на\s+доске|не\s+меня\w*\s+ферз|keep\w*\s+(the\s+)?queens|queens\s+on',
      negatable: false,
    ),
    _Rule(
      Intents.queensTraded,
      r'разме\w*\s+ферз|ферз\w*\s+разме|меня\w*\s+ферз|(разме|помен|обмен|меня)\w*\s+королев(?!ск)|trad\w*\s+(of\s+)?(the\s+)?queens|queen\s*trade|exchang\w*\s+(of\s+)?(the\s+)?queens',
    ),
    // king attack / mate
    _Rule(
      Intents.kingAttack,
      r'атак\w*(\s+\S+){0,3}?\s+корол|штурм\w*(\s+\S+){0,2}?\s+корол|охот\w*\s+на\s+корол|king\s*-?\s*(side\s+)?attack|king\s+hunt|hunt\w*\s+(down\s+)?(the\s+)?king|attack\w*(\s+\S+){0,3}?\s+king|матов\w*\s+атак',
    ),
    _Rule(Intents.kingAttack, r'{L}атак\w*|{L}attack\w*', weight: 0.7),
    _Rule(
      Intents.kingAttack,
      r'(вскр\w*|разруш\w*|разбит\w*|разбив\w*|взлом\w*|ослаб\w*)(\s+\S+){0,2}?\s+(позици\w*\s+)?(корол|рокировк|прикрыти)|'
      r'прикрыти\w*\s+корол|наступлен\w*\s+на\s+королевск|королевск\w*\s+фланг\w*\s+(атак|наступ|штурм)',
    ),
    _Rule(Intents.kingAttack, r'{L}(против|на)\s+(\S+\s+)?корол|against\s+(the\s+)?(\S+\s+)?king', weight: 0.8),
    // the opponent's king caught in the centre (not one's own: «оставить
    // своего короля в центре» is not a wish to attack it)
    _Rule(
      Intents.kingInCenter,
      r'(?<!(сво|мо)\w*\s)корол\w*(\s+\S+){0,3}?\s+в\s+центре|застр\w*\s+в\s+центре|'
      r'(?<!(my|own)\s)king\w*(\s+\S+){0,3}?\s+in\s+the\s+cent(er|re)|uncastled',
    ),
    _Rule(Intents.kingInCenter, _castleDenial, negatable: false),
    _Rule(Intents.mate, r'{L}(за)?мат(ов\w*|у|ом|а|е)?{R}|checkmat|{L}mat(e|es|ing){R}'),
    _Rule(
      Intents.backRankMate,
      r'(мат\w*|слабост\w*|слаб\w*)\s+(по|на)?\s*(последн|первой|восьм|задн)\w*\s+(горизонтал|лини|ряд)|'
      r'(последн|задн)\w*\s+(горизонтал|ряд)\w*|back\s*-?\s*rank',
    ),
    _Rule(Intents.smotheredMate, r'сперт\w*\s+мат|удушен\w*\s+мат|smother'),
    _Rule(Intents.initiative, r'инициатив|давлен|активн\w*\s+игр|initiative|pressure', weight: 0.7),
    // endgame & material
    _Rule(Intents.endgame, r'эндшпил|окончани|endgame|{L}ending'),
    _Rule(
      Intents.extraPawn,
      r'лишн\w*\s+пешк|пешк\w*\s+больше|на\s+пешку\s+больше|выигр\w*\s+пешк|extra\s+pawn|pawn\s+up|up\s+a\s+pawn|win\w*\s+a\s+pawn',
    ),
    _Rule(
      Intents.materialAdvantage,
      r'выигр\w*\s+материал|лишн\w*\s+(фигур|качеств|ладь|кон|слон)|выигр\w*\s+(фигур|качеств)|материальн\w*\s+перевес|win\w*\s+material|material\s+advantage|win\w*\s+(a\s+)?piece|win\w*\s+(the\s+)?exchange',
    ),
    // style
    _Rule(Intents.quietMove, r'{L}тих\w*\s+ход|quiet\s+moves?'),
    _Rule(
      Intents.quiet,
      r'{L}сух\w*|спокойн|{L}тих\w*\s+(игр|позиц)|позиционн|без\s+риска|надежн|солидн|quiet(?!\s+move)|{L}dry{R}|solid|risk\s*-?\s*free|positional|low\s*-?\s*risk',
      weight: 0.6,
      negatable: false,
    ),
    _Rule(
      Intents.sharp,
      r'{L}остр\w*|обостр\w*|тактич|{L}тактик\w*|комбинац|осложн|агрессивн|sharp|tactic|complicat|combination|aggressive',
      weight: 0.6,
    ),
    // structure
    _Rule(
      Intents.centerOpened,
      r'(вскр\w*|откр\w*|ломать|взорв\w*|прорыв\w*)(\s+\S+){0,2}?\s+цент|центр\w*\s+(прорыв|вскры|открыт)|центральн\w*\s+прорыв|open\w*\s+(up\s+)?(the\s+)?cent|central\s+break|break\s+in\s+the\s+cent',
    ),
    _Rule(
      Intents.pawnStorm,
      r'штурм|пешечн\w*\s+наступлен|pawn\s*storm|{L}storm|'
      r'(двин\w*|двига\w*|надвин\w*|бросит\w*)\s+(\S+\s+)?пешк\w*\s+(на|против|к)\s+(\S+\s+)?корол',
    ),
    _Rule(Intents.passedPawn, r'проходн|passed\s+pawn|passer'),
    _Rule(Intents.isolatedPawn, r'изолир|изолятор|isolated|{L}iqp{R}'),
    _Rule(Intents.doubledPawns, r'сдвоен|doubled'),
    _Rule(
      Intents.pawnMajority,
      r'большинств|majority|(три|четыре|две|3|4|2)\s+пешк\w*\s+против\s+(двух|трех|одной|2|3|1)|'
      r'(перевес|преимуществ)\w*\s+(в\s+)?пешк\w*\s+на\s+(\S+\s+)?фланг|пешечн\w*\s+перевес',
    ),
    _Rule(Intents.backwardPawn, r'{L}отстал(ая|ую|ой|ые|ых|ым|ыми|ост\w*){R}|backward'),
    _Rule(
      Intents.diagonalOpened,
      r'(вскр\w*|откр\w*|освобо\w*|расчист\w*|длинн\w*|больш\w*|главн\w*)(\s+\S+){0,2}?\s+диагонал|'
      r'диагонал\w*(\s+\S+){0,2}?\s+(открыва|открыл|вскрыва|вскрыл|свободн|освобо)|'
      r'(слон|ферз)\w*(\s+\S+){0,2}?\s+(по\s+)?диагонал|диагонал\w*\s+на\s+(\S+\s+)?корол|'
      r'(open\w*|clear\w*|long|big)\s+(up\s+)?(the\s+|a\s+)?(\S+\s+)?diagonal|fianchetto\w*\s+bishop',
    ),
    _Rule(Intents.halfOpenFile, r'полуоткрыт|half\s*-?\s*open|semi\s*-?\s*open'),
    _Rule(
      Intents.development,
      r'{L}развит(ие|ия|ии|ием){R}|{L}разви(ть|ться|ваться|ваясь|лся|вая)(?!\s+(атак|инициатив|успех|наступлен))|'
      r'(вывест\w*|вывод\w*|выводя)\s+(сво\w*\s+|все\s+|остальн\w*\s+|легк\w*\s+)?фигур|мобилиз\w*|'
      r'{L}develop\w*',
    ),
    _Rule(
      Intents.centralization,
      r'централиз\w*|centrali[sz]\w*|'
      r'(постав\w*|перевест\w*|перевод\w*|привест\w*|перебро\w*|направ\w*)\s+(\S+\s+){0,2}?в\s+центр{R}|'
      r'(bring|put|move)\w*\s+(\S+\s+){0,2}?(to|in|into)\s+the\s+cent(er|re)',
    ),
    _Rule(
      Intents.space,
      r'пространств|{L}стесн\w*|{L}сковать\s+(соперник|противник)|{L}space{R}|cramp\w*|squeez\w*',
    ),
    _Rule(Intents.stalemate, r'{L}пат(а|у|ом|е|ы|ов\w*)?{R}|stalemat\w*'),
    // tactics
    _Rule(
      Intents.pin,
      r'связк|связыва|{L}связа(ть|л\w*|в){R}|{L}связанн\w*\s+(фигур|кон|слон|ладь|ферз)|{L}pins?{R}|{L}pinn',
    ),
    _Rule(
      Intents.fork,
      r'вилк|двойн\w*\s+(удар|угроз)|fork|double\s+(attack|threat)|'
      r'(напа\w*|атак\w*|удар\w*|угрож\w*)(\s+\S+){0,3}?\s+(две|два|обе|оба|двух)\s+(фигур|цел|ладь|слон|кон|пешк)',
    ),
    _Rule(Intents.skewer, r'линейн\w*\s+удар|сквозн\w*\s+удар|рентген|skewer|x\s*-?\s*ray'),
    _Rule(
      Intents.discoveredAttack,
      r'(вскрыт|открыт)\w*\s+(нападени|атак|шах|удар)|discover\w*\s+(attack|check)|открывающ\w*\s+ход',
    ),
    _Rule(Intents.doubleCheck, r'двойн\w*\s+шах|double\s+check'),
    _Rule(
      Intents.hangingPiece,
      r'вися\w*|висяч\w*|незащищ\w*|без\s+защит\w*|{L}зев\w*|{L}зевок|'
      r'(взять|забрать|выиграть|съесть|получить)\s+(\S+\s+)?даром|hanging|undefended|en\s+prise|free\s+piece',
      negatable: false,
    ),
    _Rule(
      Intents.trappedPiece,
      r'(пойма\w*|лови\w*|ловл\w*|окружи\w*)\s+(\S+\s+){0,2}?(фигур|кон[яьеё]|слон|ладь|ферз)|'
      r'{L}ловл\w*\s+(фигур|кон|слон|ладь|ферз)|запер\w*\s+и\s+(выигр|забр|взя|поймат)\w*|'
      r'ловушк\w*\s+для\s+(фигур|кон|слон|ладь|ферз)|trapp\w*|trap\s+(a|the)\s',
    ),
    _Rule(Intents.checks, r'{L}шах(и|ов|ом|ами)?{R}|{L}checks?{R}', weight: 0.7),
    _Rule(Intents.castles, r'рокир|castl'),
    _Rule(
      Intents.promotion,
      r'превращ|провест\w*\s+(пешк|ферз)|в\s+(ферзи|дамки)|promot|queening|'
      r'(становит\w*|станет|превратит\w*|выйдет\s+в)\s+(\S+\s+)?(ферз|дамк)',
    ),
    _Rule(Intents.bishopPair, r'дв(а|ух)\s+слон|пар\w*\s+слон|bishop\s+pair|two\s+bishops'),
    // positional plans
    _Rule(Intents.outpost, r'форпост|вечн\w*\s+(кон|слон)|опорн\w*\s+пункт|сильн\w*\s+(пол[еяю]|пункт|клетк)|outpost'),
    _Rule(Intents.weakSquares, r'слаб\w*\s+(пол|клет)|{L}дыр\w*|ослаб\w*\s+(пол|клет)|weak\s+squares?|{L}holes?{R}'),
    _Rule(
      Intents.badBishop,
      r'плох\w*\s+слон|запер\w*(\s+\S+){0,2}?\s+слон|слон\w*,?(\s+\S+){0,2}?\s+запер|слон\w*\s+за\s+(сво\w*\s+)?пешк|bad\s+bishop',
    ),
    _Rule(Intents.oppositeBishops, r'разноцветн|opposite[\s-]+colou?r\w*(\s+bishops)?|opposite\s+bishops'),
    _Rule(Intents.minorityAttack, r'атак\w*\s+меньшинств|minority\s+attack', negatable: false),
    _Rule(
      Intents.kingWalk,
      r'поход\w*\s+корол|марш\w*\s+корол|активн\w*\s+корол|корол\w*\s+(идет|пойдет|вперед|в\s+центр{R})|king\s+(walk|march)|active\s+king',
    ),
    _Rule(
      Intents.fortress,
      r'крепост|fortress|удерж\w*(\s+\S+){0,2}?\s+без\s+(пешк|материал|фигур)|без\s+(пешки|материала)\s+удерж',
    ),
    _Rule(Intents.perpetual, r'вечн\w*\s+шах|perpetual'),
    _Rule(
      Intents.prophylaxis,
      r'профилакт|prophyla|предотвра\w*\s+(угроз|контригр|план|прорыв)|prevent\w*\s+(the\s+)?(threat|counterplay)',
      negatable: false,
    ),
    // evaluation wishes
    _Rule(
      Intents.best,
      r'лучш|сильнейш|сильн\w*\s+(ход|вариант|продолжен)|{L}best{R}|strongest|top\s+(engine\s+)?(move|line)',
      weight: 0.6,
      negatable: false,
    ),
    _Rule(
      Intents.equal,
      r'ничь|уравн|равенств|равн\w*\s+позиц|удерж|{L}draw|equaliz|{L}equal|hold\s+(the\s+)?position',
      weight: 0.6,
    ),
    _Rule(
      Intents.ownKingSafe,
      r'безопасн\w*\s+(сво\w*\s+)?корол|укрыт\w*\s+корол|king\s+safety|safe\s+king|защит\w*\s+(сво\w*\s+)?корол|'
      r'(спрят\w*|укры\w*)\s+(сво\w*\s+)?корол|'
      r'(сво|мо|my|own)\w*\s+(корол|king)\w*(\s+\S+){0,2}?\s+(в\s+безопасност|безопасн|укрыт|цел|safe)',
      negatable: false,
    ),
  ];

  static final _negation = _re(
    r'{L}(без|не|ни|никак\w*|избеж\w*|избег\w*|кроме|avoid\w*|without|no|not|never|prevent\w*|предотврат\w*){R}',
  );

  static final _sacrifice = _re(
    r'жертв|гамбит|sacrific|{L}sac{R}|gambit|'
    r'(отда\w*|подстав\w*|бросит\w*|бросая|сунуть|ставит\w*\s+под\s+бой)\s+(\S+\s+)?(пешк|фигур|качеств|ферз|слон|кон[яь]|ладь|материал)|'
    r'give\s+up\s+(a\s+|the\s+)?(pawn|piece|bishop|knight|rook|queen|exchange)',
  );

  static final _sacKind = <String, RegExp>{
    Intents.pawnSacrifice: RegExp(r'пешк|пешечн|pawn|гамбит|gambit'),
    Intents.exchangeSacrifice: RegExp(r'качеств|exchange'),
    Intents.queenSacrifice: RegExp(r'ферз|queen'),
    Intents.pieceSacrifice: RegExp(r'фигур|кон[яьем]|слон|ладь|piece|knight|bishop|rook'),
  };

  /// The material comes back: «жертва с отыгрышем», «псевдожертва».
  static final _temporary = _re(
    r'временн\w*|отыгр\w*|псевдо|{L}верн(уть|ет|ем|ут)\w*|возврат\w*|с\s+возвратом|'
    r'temporar\w*|pseudo|regain\w*|win\w*\s+(it\s+)?back|get\w*\s+(it\s+)?back|recoup\w*',
  );

  static final _rookForMinor = _re(r'(ладь\w*|rook)\s+за\s+(слон|кон|фигур|легк|minor|bishop|knight)');

  static final _winning = _re(r'выигр\w*|побед\w*|решающ\w*|{L}win(s|ning)?{R}|crush\w*|decisive');
  static final _materialWords =
      RegExp(r'^\s*(пешк|материал|фигур|качеств|a\s+pawn|material|a\s+piece|pawn|piece|the\s+exchange|exchange)');
  static final _trades = _re(
    r'упрощ\w*|упрост\w*|разме\w*|{L}обмен\w*|{L}помен[яи]\w*|{L}меня(ть|ться|ет|ют|емся|я|ясь)|simplif\w*|{L}trad\w*|exchanges|'
    r'exchang\w*(?=\s+(off\s+)?(the\s+|all\s+)?(\S+\s+)?(rooks|bishops|knights|minor|pieces|queens))',
  );
  static final _queenWords =
      RegExp(r'^\s*(ферз|королев(?!ск)|of\s+the\s+queens|of\s+queens|queens|off\s+(the\s+)?queens)');
  static final _queenBefore = RegExp(r'(ферз\S*|queens?)\s*$');

  /// Which pieces a trade is about: the next words («разменять активного
  /// слона», «trade rooks») or the word before («коней разменять»).
  static final _minorWords = _re(
    r'^\s*(\S+\s+){0,2}?(слон|кон(ь|я|ю|ем|е|и|ей|ям|ями|ях){R}|легк\w*\s+фигур|минорн|(the\s+|off\s+)*(bishops?|knights?|minor))',
  );
  static final _rookWords = RegExp(r'^\s*(\S+\s+){0,2}?(ладь|ладей|ладья|ладьям|(the\s+|off\s+)*rooks?)');
  static final _minorBefore = RegExp(r'(слон\S*|кон(ей|ями|ям|и)|bishops?|knights?)\s*$');
  static final _rookBefore = RegExp(r'(ладь\S*|ладей|rooks?)\s*$');

  /// «обменять ладью на коня», «trade a rook for a bishop»: the exchange.
  static final _rookForMinorTrade = _re(
    r'^\s*(\S+\s+)?(ладь\w*|rook)\s+(на|за|for)\s+(\S+\s+)?(кон|слон|легк|фигур|minor|bishop|knight|piece)',
  );

  static final _openFile = [
    _re(
      r'(?:вертикал\w*|лини\w*|file)\s+[«"'
      "'"
      r']?([a-h]){R}',
    ),
    _re(r'{L}([a-h])\s*[-‑]?\s*(?:вертикал|file|лини)'),
  ];
  static final _openWord = RegExp(r'вскр|откр|open|ломать|прорыв');
  static final _halfOpen = RegExp(r'полуоткрыт|half\s*-?\s*open|semi\s*-?\s*open');
  static final _genericFile = _re(
    r'вскр\w*\s+(лини|вертикал)|open\w*\s+(a\s+|the\s+)?(file|line)|'
    r'(захват\w*|занят\w*|заня\w*|взять)\s+(\S+\s+)?(полу)?открыт\w*\s+(лини|вертикал)',
  );

  static List<QueryIntent> parse(String query) {
    final q = fixTypos(query.toLowerCase().replaceAll('ё', 'е').replaceAll(RegExp(r'\s+'), ' '));
    final found = <QueryIntent>[];
    // Where every recognised phrase is: a negation word belongs to the
    // first phrase after it («не меняя ферзей атаковать» avoids the trade,
    // not the attack).
    final anchors = <(int, int)>[
      for (final m in _sacrifice.allMatches(q)) (m.start, m.end),
      for (final rule in _rules)
        for (final m in _re(rule.pattern).allMatches(q)) (m.start, m.end),
      for (final m in _trades.allMatches(q)) (m.start, m.end),
      for (final m in _winning.allMatches(q)) (m.start, m.end),
    ];
    bool negated(int start) => _isNegated(q, start, anchors);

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
      add(QueryIntent(id, negated: negated(m.start)));
    }
    if (_sacrifice.hasMatch(q)) {
      final t = _temporary.firstMatch(q);
      if (t != null) add(QueryIntent(Intents.temporarySacrifice, negated: negated(t.start)));
    }

    // «отдать ладью за слона»: a rook for a minor piece is the exchange.
    if (_rookForMinor.hasMatch(q)) {
      final i = found.indexWhere((x) => x.id == Intents.pieceSacrifice);
      if (i != -1) found[i] = QueryIntent(Intents.exchangeSacrifice, negated: found[i].negated);
    }

    for (final rule in _rules) {
      for (final m in _re(rule.pattern).allMatches(q)) {
        add(QueryIntent(rule.id, weight: rule.weight, negated: rule.negatable && negated(m.start)));
      }
    }

    // "выиграть" — but "выиграть пешку/материал" is a material intent.
    for (final m in _winning.allMatches(q)) {
      if (_materialWords.hasMatch(q.substring(m.end))) continue;
      add(QueryIntent(Intents.winning, weight: 0.6, negated: negated(m.start)));
    }

    // Trades / simplification — unless the trade is about queens.
    for (final m in _trades.allMatches(q)) {
      final after = q.substring(m.end, (m.end + 40).clamp(0, q.length)).split(RegExp(r'[,.;]')).first;
      final before = q.substring((m.start - 20).clamp(0, m.start), m.start);
      if (_queenWords.hasMatch(after) || _queenBefore.hasMatch(before)) continue;
      if (_rookForMinorTrade.hasMatch(after)) {
        add(QueryIntent(Intents.exchangeSacrifice, negated: negated(m.start)));
        continue;
      }
      final id = _rookWords.hasMatch(after) || _rookBefore.hasMatch(before)
          ? Intents.rookTrade
          : _minorWords.hasMatch(after) || _minorBefore.hasMatch(before)
              ? Intents.minorTrade
              : Intents.simplification;
      add(QueryIntent(id, weight: id == Intents.simplification ? 0.8 : 1.0, negated: negated(m.start)));
    }

    // Opening a specific file: "вскрыть линию f", "f-file".
    var fileFound = false;
    for (var r = 0; r < _openFile.length; r++) {
      for (final m in _openFile[r].allMatches(q)) {
        final file = m.group(1)!;
        final ctx = q.substring((m.start - 25).clamp(0, q.length), (m.end + 10).clamp(0, q.length));
        if (_halfOpen.hasMatch(ctx)) {
          // «полуоткрытая линия c»: the file letter goes with it.
          found.removeWhere((i) => i.id == Intents.halfOpenFile && i.arg == null);
          add(QueryIntent(Intents.halfOpenFile, arg: file, negated: negated(m.start)));
          fileFound = true;
        } else if (r == 0 || _openWord.hasMatch(ctx)) {
          add(QueryIntent(Intents.openFile, arg: file, negated: negated(m.start)));
          fileFound = true;
        }
      }
    }
    if (!fileFound && !_halfOpen.hasMatch(q)) {
      final m = _genericFile.firstMatch(q);
      if (m != null) add(QueryIntent(Intents.fileOpened, negated: negated(m.start)));
    }

    // "атака меньшинства" is a pawn plan, not an attack on the king; a
    // fortress "без пешки" is not a negated pawn wish.
    if (found.any((i) => i.id == Intents.minorityAttack)) {
      found.removeWhere((i) => i.id == Intents.kingAttack && i.weight < 0.8);
    }
    if (found.any((i) => i.id == Intents.perpetual)) {
      found.removeWhere((i) => i.id == Intents.checks);
    }
    // «не дать сопернику рокироваться» is about the opponent's king, not a
    // wish (or a refusal) to castle.
    if (_re(_castleDenial).hasMatch(q) || _re(r'{L}(на|против|под)\s+(\S+\s+)?рокировк').hasMatch(q)) {
      // «атака на длинную рокировку» is the opponent's castled king too.
      found.removeWhere((i) => i.id == Intents.castles);
    }
    // «централизовать короля» is not the opponent's king in the centre.
    if (found.any((i) => i.id == Intents.centralization)) {
      found.removeWhere((i) => i.id == Intents.kingInCenter && !_re(_castleDenial).hasMatch(q));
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

  /// Negation if a negative word precedes the match within the same clause
  /// and no other recognised phrase stands between them.
  static bool _isNegated(String q, int start, List<(int, int)> anchors) {
    final from = (start - 28).clamp(0, q.length);
    var window = q.substring(from, start);
    final clause = RegExp(r'[,.;:!?]|\s(и|а|но|and|but|or|или)\s').allMatches(window);
    var offset = from;
    if (clause.isNotEmpty) {
      offset += clause.last.end;
      window = window.substring(clause.last.end);
    }
    final neg = _negation.allMatches(window).lastOrNull;
    if (neg == null) return false;
    final at = offset + neg.start;
    // A whole phrase between them takes the negation for itself.
    return !anchors.any((a) => a.$1 >= at && a.$2 <= start);
  }

  /// Distinctive chess words, for typo fixing. Common words that are one
  /// letter away from another word («размер» / «размен») are not here.
  static const _stems = [
    'жертв',
    'пожертв',
    'эндшпил',
    'окончани',
    'проходн',
    'превращ',
    'рокир',
    'форпост',
    'инициатив',
    'гамбит',
    'изолир',
    'изолятор',
    'разноцветн',
    'крепост',
    'профилакт',
    'комбинац',
    'тактик',
    'тактич',
    'штурм',
    'связк',
    'вилк',
    'атак',
    'атаков',
    'горизонтал',
    'вертикал',
    'меньшинств',
    'позиционн',
  ];

  /// Fixes one-letter typos in chess words («жервта», «ендшпиль»,
  /// «рокеровка», «атка»), so that the rules read them.
  static String fixTypos(String q) => _fixWords(q.replaceAll('ферьз', 'ферз'));

  static String _fixWords(String q) => q.replaceAllMapped(RegExp(r'[а-я]{4,}'), (m) {
    final w = m.group(0)!;
    if (_stems.any(w.startsWith)) return w;
    for (final stem in _stems) {
      // Short stems only for swapped letters: too many words are one
      // letter away from them.
      final short = stem.length <= 4;
      for (var len = stem.length - 1; len <= stem.length + 1 && len <= w.length; len++) {
        if (short && len != stem.length) continue;
        final head = w.substring(0, len);
        final d = _distance(head, stem);
        if (d == 1 && (!short || _swapped(head, stem)) && w.length >= stem.length) {
          return stem + w.substring(len);
        }
      }
    }
    return w;
  });

  static bool _swapped(String a, String b) {
    if (a.length != b.length) return false;
    final diff = [
      for (var i = 0; i < a.length; i++)
        if (a[i] != b[i]) i,
    ];
    return diff.length == 2 && diff[1] == diff[0] + 1 && a[diff[0]] == b[diff[1]] && a[diff[1]] == b[diff[0]];
  }

  /// Edit distance with swaps of neighbouring letters (optimal string
  /// alignment).
  static int _distance(String a, String b) {
    final d = List.generate(a.length + 1, (i) => List.filled(b.length + 1, 0));
    for (var i = 0; i <= a.length; i++) {
      d[i][0] = i;
    }
    for (var j = 0; j <= b.length; j++) {
      d[0][j] = j;
    }
    for (var i = 1; i <= a.length; i++) {
      for (var j = 1; j <= b.length; j++) {
        final cost = a[i - 1] == b[j - 1] ? 0 : 1;
        var v = math.min(math.min(d[i - 1][j] + 1, d[i][j - 1] + 1), d[i - 1][j - 1] + cost);
        if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
          v = math.min(v, d[i - 2][j - 2] + 1);
        }
        d[i][j] = v;
      }
    }
    return d[a.length][b.length];
  }
}
