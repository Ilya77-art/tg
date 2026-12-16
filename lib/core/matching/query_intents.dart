import 'dart:math' as math;

import '../features/motifs.dart';
import '../features/position_themes.dart';
import '../features/board_ideas.dart';


/// A criterion extracted from the user's natural-language query by simple
/// rules. Used by the deterministic ranker (fallback / grounding) and shown
/// in the UI as "how the query was understood".
class QueryIntent {
  const QueryIntent(this.id, {this.weight = 1.0, this.negated = false, this.arg, this.alternative});

  final String id;
  final double weight;
  final bool negated;

  /// Positive intents with the same group number are alternatives (OR).
  /// All other conditions apply independently.
  final int? alternative;

  /// Score each OR group only once, both before and after the engine search.
  static List<QueryIntent> bestOf(List<QueryIntent> intents, double Function(QueryIntent) fit) {
    if (!intents.any((i) => i.alternative != null)) return intents;
    final result = <QueryIntent>[];
    final slots = <int, int>{};
    for (final i in intents) {
      final group = i.alternative;
      final slot = slots[group];
      if (group == null || slot == null) {
        if (group != null) slots[group] = result.length;
        result.add(i);
      } else if (fit(i) > fit(result[slot])) {
        result[slot] = i;
      }
    }
    return result;
  }

  /// Human-readable criteria for the search screen, including exclusions.
  static String describe(Iterable<QueryIntent> intents) {
    final parts = <String>[];
    final seen = <int>{};
    for (final intent in intents) {
      if (intent.weight == .25 && (intent.id==Intents.mate || intent.id==Intents.doubledPawns)) continue;
      final group = intent.alternative;
      if (group == null) {
        parts.add(intent.label);
      } else if (seen.add(group)) {
        parts.add(intents.where((i) => i.alternative == group).map((i) => i.label).join(' или '));
      }
    }
    return parts.join(', ');
  }

  /// A file, a mate distance, castling notation or a SAN piece letter.
  final String? arg;

  static const _actors = {
    'N': 'конём',
    'B': 'слоном',
    'R': 'ладьёй',
    'Q': 'ферзём',
    'K': 'королём',
    'P': 'пешкой',
  };

  /// The piece delivering a fork, including one created on promotion.
  bool acceptsActor(String san) {
    if (arg == null) return true;
    final promotion = RegExp(r'=([QRBN])').firstMatch(san);
    if (promotion != null) return promotion[1] == arg;
    return arg == 'P' ? RegExp(r'^[a-h]').hasMatch(san) : san.startsWith(arg!);
  }

  String get label {
    final base = Intents.labels[id] ?? id;
    final withArg = switch (id) {
      Intents.fork when arg != null => '$base ${_actors[arg]}',
      Intents.mate when arg != null => 'мат в $arg',
      Intents.checks when arg == '1' => 'шах',
      Intents.promotion when arg != null => '$base =$arg',
      _ => arg == null ? base : '$base $arg',
    };
    return negated ? 'избегать: $withArg' : withArg;
  }

  @override
  bool operator ==(Object other) =>
      other is QueryIntent &&
      other.id == id &&
      other.negated == negated &&
      other.arg == arg &&
      other.alternative == alternative;

  @override
  int get hashCode => Object.hash(id, negated, arg, alternative);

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
    ...BoardIdeas.labels,
    ...PositionThemes.labels,
    ...Motifs.labels,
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

  static const _rules = <_Rule>[
    _Rule('french', r'французск\w*\s+(?:пешечн\w*\s+)?(?:цеп|структур)|french\s+(?:chain|structure)'),
    _Rule('kid_closed', r'староиндийск\w*\s+(?:центр|структур)|закрыт\w*\s+центр\w*\s+староинд|closed\s+king.s\s+indian'),
    _Rule('benoni', r'(?<!чешская )(?<!закрытая ){L}бенони|{L}benoni'),
    _Rule('czech_benoni', r'(?:чешск|закрыт)\w*\s+бенони|czech\s+benoni'),
    _Rule('stonewall', r'каменн\w*\s+стен|стоунвол|stonewall'),
    _Rule('maroczy', r'мароц|мароци|mar[oó]czy'),
    _Rule('hedgehog', r'{L}еж(?:а|ом|е)?{R}|hedgehog'),
    _Rule('scheveningen', r'схевенинг|шевенинг|scheveningen'),
    _Rule('hanging', r'висяч\w*\s+пеш|hanging\s+pawns'),
    _Rule('iqp', r'изолятор\w*\s+(?:на\s+)?(?:лини\w*\s+)?[dд]{R}|изолированн\w*\s+(?:ферзев\w*\s+пешк|пешк\w*\s+(?:на\s+)?[dд]{R})|{L}iqp{R}|isolated\s+queen'),
    _Rule('carlsbad', r'карл[сз]бад|carlsbad|karlsbad'),
    _Rule('slav', r'славянск\w*\s+(?:треугольник|структур)|slav\s+triangle'),
    _Rule('caro', r'каро[ -]*кан|caro[ -]*kann'),
    _Rule('open_center', r'центр\w*\s+без\s+пеш|пуст\w*\s+центр|pawnless\s+cent'),
    _Rule('pure_pawns', r'пешечн\w*\s+(?:эндшп|окончан)|только\s+(?:короли\s+и\s+)?пешк|pawn\s+end'),
    _Rule('pure_rooks', r'ладейн\w*\s+(?:эндшп|окончан)|rook\s+end'),
    _Rule('pure_knights', r'конев\w*\s+(?:эндшп|окончан)|knight\s+end'),
    _Rule('pure_bishops', r'слонов\w*\s+(?:эндшп|окончан)|bishop\s+end'),
    _Rule('pure_queens', r'ферзев\w*\s+(?:эндшп|окончан)|queen\s+end'),
    _Rule('bishop_knight', r'слон\w*\s+против\s+кон|кон[ьяе]\w*\s+против\s+слон|bishop\s+(?:vs\.?|against)\s+knight'),
    _Rule('rook_bishop', r'ладь\w*\s+против\s+слон|слон\w*\s+против\s+лад|rook\s+(?:vs\.?|against)\s+bishop'),
    _Rule('rook_knight', r'ладь\w*\s+против\s+кон|кон[ьяе]\w*\s+против\s+лад|rook\s+(?:vs\.?|against)\s+knight'),
    _Rule('queen_rook', r'ферз\w*\s+против\s+лад|ладь\w*\s+против\s+ферз|queen\s+(?:vs\.?|against)\s+rook'),
    _Rule('same_bishops', r'одноцветн\w*\s+слон|слон\w*\s+одного\s+цвет|same[ -]colou?r\w*\s+bishops'),
    _Rule('opposite_wings', r'разносторонн\w*\s+рокиров|корол\w*\s+на\s+разн\w*\s+фланг|opposite[ -]side\s+castl'),
    _Rule('locked_center', r'(?:закрыт|заблокирован|заперт|запереть|запри|закрой)\w*\s+центр|центр\w*\s+(?:закрыт|заблокирован)|closed\s+cent'),
    _Rule('connect_rooks', r'соедин\w*\s+лад|ладь\w*\s+(?:соедин|видят\s+друг\s+друга)|связать\s+ладьи|connect\w*\s+(?:the\s+)?rooks'),
    _Rule('semi_open', r'ладь\w*\s+на\s+полуоткрыт\w*\s+(?:лини|вертикал)|заня\w*\s+полуоткрыт\w*\s+(?:лини|вертикал)\w*\s+ладь|rook\s+on\s+(?:a\s+)?semi[ -]open'),
    _Rule('rook_check_side', r'боков\w*\s+шах\w*\s+лад|шах\w*\s+ладь\w*\s+сбоку|side\s+check\s+with\s+(?:a\s+)?rook'),
    _Rule('king_center', r'централиз\w*\s+корол|(?:вывест|привест|подвест|перевест)\w*\s+корол\w*\s+(?:в|к)\s+центр|корол\w*\s+в\s+центр\w*\s+в\s+эндшп|centrali[sz]\w*\s+(?:the\s+)?king'),
    _Rule('knight_rim', r'кон[ьяе]\w*\s+на\s+(?:кра[юяй]|борту)|knight\s+on\s+(?:the\s+)?rim'),
    _Rule('tempo_queen', r'темп\w*\s+(?:на\s+)?ферз|напад\w*\s+(?:с\s+темпом\s+)?на\s+ферз|атак\w*\s+(?:на\s+)?ферз[яь]|attack\w*\s+(?:the\s+)?queen'),
    _Rule('central_duo', r'(?:постро|заня|захват|созда|создате|сформир)\w* (?:сильн\w* )?пешечн\w* центр|пешечн\w*\s+(?:дуэт|пар)\w*\s+в\s+центр|(?:пешки|пешками)\s+d4\s+и\s+e4|pawn\s+duo'),
    _Rule('edge_push', r'крайн\w*\s+пешк\w*\s+вперед|продвижен\w*\s+крайн\w*\s+пешк|(?:двин|толк|продвин)\w*\s+крайн\w*\s+пешк|push\s+(?:an?\s+)?rook\s+pawn'),
    _Rule('pawn_wedge', r'пешечн\w*\s+клин|pawn\s+wedge'),
    _Rule('remove_pair', r'лиш\w*\s+(?:соперник\w*\s+)?пар\w*\s+слон|разруш\w*\s+пар\w*\s+слон|eliminate\s+(?:the\s+)?bishop\s+pair'),
    _Rule('mate_pawn', r'мат\w*\s+пешкой|pawn\s+mate'),
    _Rule('mate_rook', r'мат\w*\s+ладьей|rook\s+mate'),
    _Rule('mate_knight', r'мат\w*\s+конем|knight\s+mate'),
    _Rule('mate_bishop', r'мат\w*\s+слоном|bishop\s+mate'),
    _Rule('mate_queen', r'мат\w*\s+ферзем|queen\s+mate'),
    _Rule('check_capture', r'взя\w*\s+с\s+шах|capture\s+with\s+check'),
    _Rule('stalemate', r'{L}пат(?:а|ом|овая|овую|овый)?{R}|stalemate'),
    _Rule('doubled_rooks', r'(?:сдво|удво)\w*\s+(?:обе\s+)?лад|ладь\w*\s+(?:на\s+одной\s+вертикал|друг\s+за\s+друг)|doubl\w*\s+(?:the\s+)?rooks|rooks\s+doubl'),
    _Rule('seventh', r'ладь\w*\s+(?:на|по)\s+(?:втор|седьм|7|2)|rooks?\s+on\s+(?:the\s+)?(?:seventh|7th|second|2nd)'),
    _Rule('pigs', r'(?:две|обе)\s+ладь\w*\s+на\s+(?:седьм|втор|7|2)|pigs?\s+on\s+the\s+seventh'),
    _Rule('rook_lift', r'(?:подъем|подня|лифт|переброс|перевод)\w*\s+лад|ладейн\w*\s+лифт|rook\s+lift'),
    _Rule('open_rook', r'ладь\w*\s+на\s+открыт\w*\s+(?:вертикал|лини)|rook\s+on\s+(?:an?\s+)?open\s+file'),
    _Rule('behind_passer', r'ладь\w*\s+(?:сзади|за|позади)\s+(?:\w+\s+)?проходн|rook\s+behind\s+(?:\w+\s+){0,2}(?:passer|passed)'),
    _Rule('blockade', r'блокад\w*(?:\s+проходн)?|(?:заблокир|блокир|останов)\w*\s+(?:\w+\s+)?проходн|blockad\w*(?:\s+(?:\w+\s+){0,2}(?:passed|passer))?'),
    _Rule('protected_passer', r'(?:защищенн|поддержанн)\w*\s+проходн|protected\s+pass'),
    _Rule('connected_passers', r'связанн\w*\s+проходн|connected\s+pass'),
    _Rule('passer_push', r'(?:продви|продвин|толк|двин|двиг)\w*\s+(?:\w+\s+)?проходн|push\w*\s+(?:\w+\s+){0,2}(?:passer|passed)'),
    _Rule('opposition', r'оппозиц|opposition'),
    _Rule('cutoff', r'отсеч\w*\s+корол|отрез\w*\s+корол|(?:king\s+cut\s+off|cut\w*\s+off\s+(?:the\s+)?king)'),
    _Rule('luft', r'форточ|люфт|luft'),
    _Rule('fianchetto', r'фиан[кх]ет|фиан[кх]ит|фьянкет|fianchett'),
    _Rule('battery', r'батаре\w*(?:\s+ферз\w*\s+и\s+слон\w*)?|(?:queen\s+and\s+bishop\s+)?batter(?:y|ies)'),
    _Rule('central_knight', r'централиз\w*\s+кон|кон[яье]\w*\s+(?:в|к)\s+центр|centrali[sz]\w*\s+(?:the\s+)?knight'),
    _Rule('en_passant', r'на\s+проходе|en[ -]passant'),
    _Rule('underpromotion', r'слаб\w*\s+превращ|неполноценн\w*\s+превращ|underpromot'),
    _Rule('interpose', r'перекры\w*\s+(?:лини\w*\s+)?шах|закры\w*\s+от\s+шаха|interpos'),
    _Rule('zwischenzug', r'промежуточн\w*\s+(?:ход|шах)|цвишенцуг|zwischenzug|in[ -]between\s+move'),
    _Rule('clearance', r'освобо\w*\s+пол[яе]|square\s+clearance'),
    _Rule('deflection', r'отвле\w*\s+(?:защитник|защищающ)|deflect'),
    _Rule('remove_guard', r'(?:устран|уничтож|убра|сня|сруб)\w*\s+защитник|remov\w*\s+(?:the\s+)?(?:guard|defender)'),
    _Rule('outside_passer', r'отдаленн\w*\s+проходн|outside\s+pass'),
    // queens — specific phrases first
    _Rule(Intents.queensTraded, r'без\s+ферз(?!ев)|queenless|no\s+queens', negatable: false),
    _Rule(
      Intents.queensKept,
      r'{L}(сохран|остав|сбереч)\w*\s+ферз(?!ев)|ферз\w*\s+(на\s+доске|оста)|keep\w*\s+(the\s+)?queens|queens\s+on',
      negatable: false,
    ),
    _Rule(
      Intents.queensTraded,
      r'(размен|поменя|меня\w|обмен|сменя)\w*\s+ферз(?!ев)|ферз\w*\s+(размен|меня\w|поменя)|'
      r'(trad|exchang|swap)\w*\s+(of\s+)?(the\s+)?queens|queen\s*(trade|exchange|swap)',
    ),
    // king attack / mate
    _Rule(
      Intents.kingAttack,
      r'(атак|напа[сд]|нажим|давлен)\w*(\s+[^,.;!?\s]+){0,3}?\s+корол|штурм\w*(\s+\S+){0,2}?\s+корол|охот\w*\s+на\s+корол|king\s*-?\s*(side\s+)?attack|attack\w*(\s+\S+){0,3}?\s+king|матов\w*\s+атак',
    ),
    _Rule(Intents.kingAttack, r'{L}(контр)?атак\w*|{L}(counter)?attack\w*', weight: 0.7),
    _Rule(
      Intents.kingAttack,
      r'(вскр\w*|разруш\w*|разбит\w*|разбив\w*|взлом\w*|ослаб\w*)(\s+\S+){0,2}?\s+(позици\w*\s+)?(корол|рокировк|прикрыти)|'
      r'прикрыти\w*\s+корол|наступлен\w*\s+на\s+королевск|королевск\w*\s+фланг\w*\s+(атак|наступ|штурм)',
    ),
    _Rule(Intents.kingAttack, r'{L}(против|на)\s+(\S+\s+)?корол|against\s+(the\s+)?(\S+\s+)?king', weight: 0.8),
    _Rule(Intents.mate, r'{L}(за)?мат(ов\w*|у|ом|а|е|ы|ануть)?{R}|checkmat(es?|ing)|{L}mat(e|es|ing){R}'),
    _Rule(
      Intents.backRankMate,
      r'(мат\w*(?:\s+(?:ладьей|ферзем|двумя ладьями))?|слабост\w*|слаб\w*)\s+(по|на)?\s*(последн|первой|восьм|задн)\w*\s+(горизонтал|лини|ряд)|'
      r'(последн|задн)\w*\s+(горизонтал|ряд)\w*|back\s*-?\s*rank',
    ),
    _Rule(Intents.smotheredMate, r'сперт\w*\s+мат|удушен\w*\s+мат|smother'),
    _Rule(Intents.initiative, r'инициатив|давлен|активн\w*\s+игр|initiative|pressure', weight: 0.7),
    // endgame & material
    _Rule(Intents.endgame, r'эндшп|эндгейм|окончани|end[ -]?game|{L}ending'),
    _Rule(
      Intents.extraPawn,
      r'лишн\w*\s+пешк|пешк\w*\s+больше|на\s+пешку\s+больше|(выигр|забр)\w*\s+пешк|extra\s+pawn|pawn\s+up|up\s+a\s+pawn|win\w*\s+a\s+pawn',
    ),
    _Rule(
      Intents.materialAdvantage,
      r'выигр\w*\s+материал|лишн\w*\s+(фигур|качеств|ладь|кон|слон)|(выигр|забр|отыгр)\w*\s+(фигур|качеств|ферз|ладь|слон|коня)|материальн\w*\s+перевес|win\w*\s+material|material\s+advantage|win\w*\s+((a|the)\s+)?(piece|exchange|queen|bishop|rook|knight)',
    ),
    // style
    _Rule(Intents.quietMove, r'{L}тих\w*\s+ход|quiet\s+moves?'),
    _Rule(
      Intents.quiet,
      r'{L}сух\w*|спокойн|{L}тих\w*\s+(игр|позиц)|позиционн|без\s+(риск|авантюр|осложнен)|аккуратн|осторожн|надежн|солидн|quiet(?!\s+move)|{L}dry{R}|solid|risk\s*-?\s*free|positional|low\s*-?\s*risk',
      weight: 0.6,
      negatable: false,
    ),
    _Rule(
      Intents.sharp,
      r'{L}остр\w*|тактич|{L}тактик\w*|комбинац|обостр|осложн|агрессивн|sharp|tactic|complicat|combination|aggressive',
      weight: 0.6,
    ),
    // structure
    _Rule(
      Intents.centerOpened,
      r'(вскр\w*|откр\w*|ломать|взорв\w*|(прорыв|подрыв|подорв|взрыв)\w*)(\s+\S+){0,2}?\s+цент|центр\w*\s+(прорыв|подрыв|вскры|открыт)|центральн\w*\s+прорыв|open\w*\s+(up\s+)?(the\s+)?cent|central\s+(pawn\s+)?break|break\s+in\s+the\s+cent',
    ),
    _Rule(
      Intents.pawnStorm,
      r'штурм|пешечн\w*\s+(наступлен|накат|лавин)|(лавин|накат)\w*\s+пеш|pawn[ -]*storm|{L}storm|'
      r'(двин\w*|двига\w*|надвин\w*|бросит\w*)\s+(\S+\s+)?пешк\w*\s+(на|против|к)\s+(\S+\s+)?корол',
    ),
    _Rule(Intents.passedPawn, r'проходн|passed[ -]+pawn|passer'),
    _Rule(Intents.isolatedPawn, r'изолир|изолятор|изолян|isolated|{L}iqp{R}'),
    _Rule(Intents.doubledPawns, r'сдвоен(?!\w*\s+лад)|удвоен\w*\s+пеш|doubled(?!\s+rook)'),
    // tactics
    _Rule(
      Intents.pin,
      r'(?<!раз)связк|пригвозд|связыва|{L}связа(ть|л\w*|в){R}|{L}связанн\w*\s+(фигур|кон|слон|ладь|ферз)|{L}pins?{R}|{L}pinn',
    ),
    _Rule(
      Intents.fork,
      r'вилк|двойн\w*\s+(удар|угроз|нападен|атак)|fork|double\s+(attack|threat)|'
      r'(напа\w*|атак\w*|удар\w*|угрож\w*|кон[ье]\w*|бить|бьет)(\s+\S+){0,3}?\s+(две|два|обе|оба|двух|двум)\s+(фигур|цел|ладь|слон|кон|пешк)',
    ),
    _Rule(Intents.skewer, r'линейн\w*\s+удар|сквозн\w*\s+удар|(?:удар|атак|шах)\w*\s+по\s+(?:лини|диагонал|вертикал|горизонтал)\w*\s+через\s+(?:корол|ферз|лад|слон|кон)|рентген|шампур|skewer|x\s*-?\s*ray'),
    _Rule(
      Intents.discoveredAttack,
      r'(вскрыт|открыт)\w*\s+(нападени|атак|шах|удар)|discover\w*\s+(attack|check)|открывающ\w*\s+ход',
    ),
    _Rule(Intents.doubleCheck, r'двойн\w*\s+шах|double\s+check'),
    _Rule(
      Intents.hangingPiece,
      r'вися(?!\w*\s+пешк)|(конь|слон|ладья|ферзь|фигура)\s+висит|висит\s+(конь|слон|ладья|ферзь|фигур)|незащищ\w*|без\s+защит\w*|{L}зев\w*|{L}зевок|'
      r'(взять|забрать|выиграть|съесть|получить)\s+(\S+\s+)?даром|hanging(?!\s+pawns)|undefended|en\s+prise|free\s+piece',
      negatable: false,
    ),
    _Rule(
      Intents.trappedPiece,
      r'(пойма\w*|капкан\w*|ловушк\w*|лови\w*|ловл\w*|окружи\w*)\s+(\S+\s+){0,2}?(фигур|кон[яьеё]|слон|ладь|ферз)|'
      r'{L}ловл\w*\s+(фигур|кон|слон|ладь|ферз)|запер\w*\s+и\s+(выигр|забр|взя|поймат)\w*|'
      r'ловушк\w*\s+для\s+(фигур|кон|слон|ладь|ферз)|trapp\w*|trap\s+(a|the)\s',
    ),
    _Rule(Intents.checks, r'{L}шах(и|ов|ом|ами|а|у|е)?{R}|{L}checks?{R}', weight: 0.7),
    _Rule(Intents.castles, r'рокир|увести\s+короля\s+в\s+домик|castl|{L}[o0]-[o0](-[o0])?{R}'),
    _Rule(
      Intents.promotion,
      r'превращ|преврат|(довес|прове[дс])\w*\s+(пешк|ферз|проходн)|в\s+(ферзи|дамки)|promot|queening|'
      r'(становит\w*|станет|превратит\w*|выйдет\s+в)\s+(\S+\s+)?(ферз|дамк)',
    ),
    _Rule(Intents.bishopPair, r'(дв(а|ух|умя)|оба)\s+слон|пар\w*\s+слон|bishop\s+pair|two\s+bishops'),
    // positional plans
    _Rule(Intents.outpost, r'форпост|опорн\w*\s+пункт|сильн\w*\s+(пол[еяю]|пункт|клетк)|outpost'),
    _Rule(Intents.weakSquares, r'слаб\w*\s+(пол|клет)|{L}дыр\w*|ослаб\w*\s+(пол|клет)|weak\s+squares?|{L}holes?{R}'),
    _Rule(
      Intents.badBishop,
      r'плох\w*\s+слон|запер\w*(\s+\S+){0,2}?\s+слон|слон\w*,?(\s+\S+){0,2}?\s+запер|слон\w*\s+за\s+(сво\w*\s+)?пешк|bad\s+bishop',
    ),
    _Rule(Intents.oppositeBishops, r'разноцвет|opposite[\s-]+colou?r\w*(\s+bishops)?|opposite\s+bishops'),
    _Rule(Intents.minorityAttack, r'(атак|наступлен)\w*\s+меньшинств|minority[ -]+attack', negatable: false),
    _Rule(
      Intents.kingWalk,
      r'поход\w*\s+корол|марш\w*\s+корол|(активн|активиз|подключ|централиз)\w*\s+корол|корол\w*\s+(?:(?:активно|смело|сам|быстро)\s+)?(идет|пойдет|шагает|марширует|двигается|вперед|в\s+центр)|king\s+(walk|march)|active\s+king',
    ),
    _Rule(
      Intents.fortress,
      r'крепост|fortress|удерж\w*(\s+\S+){0,2}?\s+без\s+(пешк|материал|фигур)|без\s+(пешки|материала)\s+удерж',
    ),
    _Rule(Intents.perpetual, r'(вечн|бесконечн|непрерывн)\w*\s+шах|вечняк|perpetual'),
    _Rule(
      Intents.prophylaxis,
      r'профилакт|prophyla|(предотвра|пресеч|снят|погаси|предупред|парир|сорва)\w*\s+(\S+\s+)?(угроз|контригр|план|прорыв)|prevent\w*\s+(the\s+)?(threat|counterplay)',
      negatable: false,
    ),
    // evaluation wishes
    _Rule(
      Intents.best,
      r'{L}лучш|сильнейш|сильн\w*\s+(ход|вариант|продолжен)|{L}best{R}|strongest|top\s+(engine\s+)?(move|line)',
      weight: 0.6,
      negatable: false,
    ),
    _Rule(
      Intents.equal,
      r'ничь|уравн|равенств|равн\w*\s+(позиц|игр)|спастись|отстоять\s+позиц|'
      r'удерж(?!\w*\s+(инициатив|пешк|перевес|давлен))|{L}draw|equali[zs]|{L}equal|hold\s+(the\s+)?position',
      weight: 0.6,
    ),
    _Rule(
      Intents.ownKingSafe,
      r'безопасн\w*\s+(сво\w*\s+)?корол|укрыт\w*\s+корол|king\s+safety|safe\s+king|защит\w*\s+(сво\w*\s+)?корол|'
      r'((спрят|укры|прикры|обезопас|убереч)\w*)\s+(сво\w*\s+)?корол',
      negatable: false,
    ),
  ];

  // Compile the vocabulary once. The catalogue also parses live keystrokes.
  static final _compiled = [for (final rule in _rules) (rule, _re(rule.pattern))];

  static final _negation = _re(
    r'{L}(без|не(?!\s+только)|ни|никак\w*|избеж\w*|избег\w*|кроме|исключ\w*|запрет\w*|отказ\w*|avoid\w*|without|no|not(?!\s+only)|never|prevent\w*|предотврат\w*){R}',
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
    Intents.pieceSacrifice: RegExp(r'фигур|кон[яьеёмю]|слон|ладь|piece|knight|bishop|rook'),
  };

  static final _rookForMinor = _re(r'(ладь\w*|rook)\s+за\s+(слон|кон|фигур|легк|minor|bishop|knight)');

  static final _winning = _re(r'выигр\w*|побед\w*|решающ\w*|дожать|реализ\w*\s+(перевес|преимущ)|{L}win(s|ning)?{R}|crush\w*|decisive');
  static final _materialWords = RegExp(r'^\s*(пешк|материал|фигур|качеств|ферз|ладь|слон|коня|((a|the)\s+)?(pawn|material|piece|exchange|queen|rook|bishop|knight))');
  static final _trades = _re(
    r'упрощ\w*|упрост\w*|размен\w*|{L}меня(ть|ться|ет|ют|емся)|simplif\w*|{L}trad(e|ing)\w*|exchanges',
  );
  static final _queenWords = RegExp(r'^\s*(ферз|of\s+the\s+queens|of\s+queens|queens)');

  static final _openFile = [
    _re(
      r'(?:вертикал\w*|лини\w*|file)\s+[«"'
      "'"
      r']?([a-hасе])(?![а-яa-z0-9])',
    ),
    _re(r'{L}([a-h])\s*[-‑]?\s*(?:вертикал|file|лини)'),
  ];
  static final _openWord = RegExp(r'вскр|откр|open|ломать|прорыв');
  static final _genericFile = _re(
    r'(вскр|откр|заня|захват|контрол)\w*\s+(\S+\s+)?(лини|вертикал)|open\w*\s+(a\s+|the\s+)?(file|line)|'
    r'(захват\w*|занят\w*|заня\w*|взять)\s+(\S+\s+)?(полу)?открыт\w*\s+(лини|вертикал)',
  );

  // Match whole concepts before generic words such as "шах" or "жертва".
  // Declension and English synonyms are aliases, never extra catalogue IDs.
  static const _synonyms = <String,String>{
    'major_q': r'пешечн\w* (?:перевес|большинств\w*) на ферзев\w* фланг\w*|queenside (?:pawn )?majority',
    'major_k': r'пешечн\w* (?:перевес|большинств\w*) на королевск\w* фланг\w*|kingside (?:pawn )?majority',
    'mobile_major': r'пешечн\w* большинств\w*|mobile pawn majority',
    'enemy_iso': r'изолированн\w* пешк\w* (?:у )?(?:противник\w*|соперник\w*|враг\w*)|(?:у )?соперник\w* изолированн\w* пешк\w*|enemy isolated pawn',
    'enemy_double': r'сдвоенн\w* пешк\w* у соперник\w*|enemy doubled pawns',
    'knight_v_bad': r'сильн\w* кон[ьяе]\w* против плох\w* слон\w*|good knight (?:vs\.?|against) (?:a )?bad bishop',
    'knight_post': r'форпост\w* коня|knight outpost',
    'overload': r'перегру(?:з|ж)\w*(?: защитник\w*)?|overload\w*',
    'king_net': r'матов\w* сет\w*|mating net',
    'overprotect': r'сверхзащит\w*|избыточн\w* защит\w*|overprotection',
    'space_control': r'зажа(?:ть|ть бы|л[аи]?) (?:соперник[а-я]*|противник[а-я]*|черных|белых)|стеснить (?:игру |фигуры )?(?:соперник[а-я]*|противник[а-я]*)|захватить пространств[а-я]*|ограничить активность (?:фигур )?соперник[а-я]*',
    'domination': r'доминаци\w*|доминировани\w* над фигур\w*|domination',
    'second_front': r'втор\w* слабост\w*|принцип двух слабост\w*|two weaknesses',
    'artificial': r'искусственн\w* рокировк\w*|рокировк\w* вручную|artificial castling',
    'dynamic': r'динамическ\w* компенсаци\w*|dynamic compensation',
    'positional_sac': r'позиционн\w* жертв\w*|positional sacrifice',
    'backward': r'отстал\w* пешк\w*|backward pawn',
    'race': r'гонк\w* пешек|pawn race',
    'square_rule': r'правил\w* квадрат\w*|вне квадрат\w* пешк\w*|outside the square',
    'alekhine': r'пушк\w* алехин\w*|alekhine.s gun',
    'triple': r'утрои\w* тяжел\w* фигур\w*|triple heavy pieces',
    'wrong_corner': r'неправильн\w* слон\w*|wrong bishop',
    'triangle': r'триангуляци\w*|triangulation',
    'color_dark': r'слаб\w* черн\w* пол\w*|dark square weakness',
    'color_light': r'слаб\w* бел\w* пол\w*|light square weakness',
    'pawn_fixer': r'подорв\w* основани\w* цеп\w*',
    'free_bishop': r'освобод\w* слон\w*|free the bishop',
    'fort_break': r'прорыв\w* крепост\w* корол\w*',
  };

  static final _extended = [
    for (final e in Motifs.labels.entries)
      (e.key, _re('{L}(?:${_inflect(e.value)}${_synonyms.containsKey(e.key) ? '|${_synonyms[e.key]}' : ''}){R}')),
  ];

  static String _inflect(String label) => label.toLowerCase().replaceAll('ё','е').split(' ').map((word) {
    if (word.length < 4) return word;
    if (const {'конь','коня','конем'}.contains(word)) return r'кон(?:ь|я|ем|ю|е)';
    final stem = word.replaceFirst(RegExp(r'(?:ого|ому|ыми|ая|ый|ий|ое|ую|ые|ой|ых|ом|ами|ями|ья|ьи|ь|а|у|е|ы|и)$'), '');
    return stem.length >= 3 && stem != word ? '$stem[а-я]*' : word;
  }).join(' ');

  static List<QueryIntent> parse(String query) {
    final normalized = query.toLowerCase().replaceAll('ё', 'е').replaceAll(RegExp(r'\s+'), ' ');
    final input = normalized
        // Scope an exclusion over coordinated nouns, never a following verb
        // ("избежать размена ферзей и вскрыть центр").
        .replaceAllMapped(
          RegExp(r'\b(without|no) (sacrifices?|checks?|trades?) (and|or) (?=(sacrifices?|checks?|trades?)\b)'),
          (m) => '${m[0]}without ',
        )
        .replaceAllMapped(
          RegExp(r'(?<![а-я])без (жертв[ыа]?|шахов|разменов|рокировки) (и|или) (?=(жертв[ыа]?|шахов|размена|разменов|рокировки)(?![а-я]))'),
          (m) => '${m[0]}без ',
        );
    final spans = [
      for (final (id, re) in _extended)
        for (final m in re.allMatches(input)) (id,m),
    ]..sort((a,b) => (b.$2.end-b.$2.start).compareTo(a.$2.end-a.$2.start));
    var masked = input;
    final specific = <(String,Match)>[];
    for (final (id,m) in spans) {
      if (specific.any((s) => s.$2.start<m.end && m.start<s.$2.end)) continue;
      specific.add((id,m));
      masked = masked.replaceRange(m.start,m.end,'~'*(m.end-m.start));
    }
    // Preserve offsets of AND/OR and exclusions across masked phrases.
    final q = specific.isEmpty ? fixTypos(masked) : masked;
    final found = <QueryIntent>[];
    final positions = <QueryIntent, int>{};
    final phrases = [
      for (final (rule, pattern) in _compiled)
        for (final m in pattern.allMatches(q)) (rule, m),
    ];
    // Where every recognised phrase is: a negation word belongs to the
    // first phrase after it («не меняя ферзей атаковать» avoids the trade,
    // not the attack).
    final anchors = <(int, int)>[
      for (final (_,m) in specific) (m.start,m.end),
      for (final m in _sacrifice.allMatches(q)) (m.start, m.end),
      for (final (_, m) in phrases) (m.start, m.end),
      for (final m in _trades.allMatches(q)) (m.start, m.end),
      for (final m in _winning.allMatches(q)) (m.start, m.end),
    ];
    bool negated(int start) => _isNegated(q, start, anchors);

    void add(QueryIntent i, int at) {
      final existing = found.indexWhere((e) => e.id == i.id && e.arg == i.arg);
      if (existing == -1) {
        positions[i] = at;
        found.add(i);
      } else if (i.weight > found[existing].weight) {
        positions[i] = at;
        found[existing] = i;
      }
    }

    for (final (id,m) in specific) {
      final avoid = negated(m.start);
      add(QueryIntent(id,negated: avoid),m.start);
      // A mating net may be a precursor to mate. A generic hint is
      // optional and must not break negations or disjunctive searches.
      if (!avoid && !RegExp(r' (?:или|либо|or) ').hasMatch(q)) {
        if (id == 'king_net') add(const QueryIntent(Intents.mate,weight:.25),m.start);
        if (id == 'enemy_double') add(const QueryIntent(Intents.doubledPawns,weight:.25),m.start);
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
          if (RegExp(r'[,.;]|\s(и|а|но|или|либо|and|or|but|без|without)\s').hasMatch(between)) continue;
          final d = (k.start - anchor).abs();
          if (d < bestDist) {
            bestDist = d;
            id = e.key;
          }
        }
      }
      add(QueryIntent(id, negated: negated(m.start)), m.start);
    }

    // «отдать ладью за слона»: a rook for a minor piece is the exchange.
    if (_rookForMinor.hasMatch(q)) {
      final i = found.indexWhere((x) => x.id == Intents.pieceSacrifice);
      if (i != -1) {
        final exchange = QueryIntent(Intents.exchangeSacrifice, negated: found[i].negated);
        positions[exchange] = positions[found[i]]!;
        found[i] = exchange;
      }
    }

    // A word inside a more specific motif ("double attack", "вскрытая
    // атака") is not a request to attack the king as well.
    final tacticalSpans = [
      for (final (rule, m) in phrases)
        if (rule.id == Intents.fork || rule.id == Intents.discoveredAttack) m,
    ];
    final specialized = [for (final (rule, m) in phrases) if (BoardIdeas.labels.containsKey(rule.id) || PositionThemes.labels.containsKey(rule.id)) m];
    final hasChoice = RegExp(r' (?:или|либо|or) ').hasMatch(q);
    for (final (rule, m) in phrases) {
      // The pawn being blocked belongs to the opponent. Do not also require
      // our own passer, or a check when we were asked to interpose.
      if (rule.id == 'benoni' && phrases.any((p) => p.$1.id == 'czech_benoni' && p.$2.end == m.end)) continue;
      final nested = specialized.any((s) => s.start <= m.start && m.start < s.end);
      if (nested) {
        // Preserve the phase/structure for positive searches. An exclusion
        // or a choice applies only to the named subtype, not its whole family.
        if (rule.id == Intents.isolatedPawn || rule.id == Intents.endgame) {
          if (hasChoice || negated(m.start)) continue;
        } else if (rule.id == Intents.kingAttack || rule.id == Intents.pin ||
            rule.id == Intents.bishopPair || rule.id == Intents.castles ||
            rule.id == Intents.centerOpened || rule.id == Intents.mate) {
          continue;
        }
      }
      if ((rule.id == Intents.passedPawn || rule.id == Intents.checks ||
              rule.id == Intents.promotion || rule.id == 'seventh') &&
          specialized.any((s) => s.start < m.start && m.start < s.end && !s[0]!.startsWith('отдаленн'))) continue;
      if (rule.id == Intents.kingAttack && rule.weight < 0.8 &&
          tacticalSpans.any((t) => t.start <= m.start && m.start < t.end)) {
        continue;
      }
      final arg = switch (rule.id) {
        'iqp' => RegExp(r'^[dд][2-7](?![0-9а-яa-z])')
            .firstMatch(q.substring(m.end - 1))?[0]?.replaceAll('д', 'd'),
        Intents.fork => _forkActor(q, m),
        Intents.mate => _mateDistance(q.substring(m.end)),
        Intents.checks => const {'шах', 'шаха', 'шахом', 'check'}.contains(m[0]) ? '1' : null,
        Intents.promotion => _promotionTarget(q),
        Intents.castles => _castleSide(q),
        _ => null,
      };
      add(QueryIntent(rule.id, arg: arg, weight: rule.weight, negated: rule.negatable && negated(m.start)), m.start);
    }

    // "выиграть" — but "выиграть пешку/материал" is a material intent.
    for (final m in _winning.allMatches(q)) {
      if (_materialWords.hasMatch(q.substring(m.end))) continue;
      add(QueryIntent(Intents.winning, weight: 0.6, negated: negated(m.start)), m.start);
    }

    // Trades / simplification — unless the trade is about queens.
    for (final m in _trades.allMatches(q)) {
      if (_queenWords.hasMatch(q.substring(m.end))) continue;
      add(QueryIntent(Intents.simplification, weight: 0.8, negated: negated(m.start)), m.start);
    }

    // Opening a specific file: "вскрыть линию f", "f-file".
    var fileFound = false;
    for (var r = 0; r < _openFile.length; r++) {
      for (final m in _openFile[r].allMatches(q)) {
        final file = const {'а': 'a', 'с': 'c', 'е': 'e'}[m[1]] ?? m[1]!;
        final ctx = q.substring((m.start - 25).clamp(0, q.length), (m.end + 10).clamp(0, q.length));
        if (r == 0 || _openWord.hasMatch(ctx)) {
          add(QueryIntent(Intents.openFile, arg: file, negated: negated(m.start)), m.start);
          fileFound = true;
        }
      }
    }
    if (!fileFound) {
      final m = _genericFile.firstMatch(q);
      if (m != null && !specialized.any((s) => s.start <= m.start && m.start < s.end)) {
        add(QueryIntent(Intents.fileOpened, negated: negated(m.start)), m.start);
      }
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
    if (negTrade != -1) {
      const kept = QueryIntent(Intents.queensKept);
      positions[kept] = positions[found[negTrade]]!;
      found[negTrade] = kept;
    }

    // A single double check is enough, even though its name also contains "check".
    if (found.any((i) => i.id == Intents.doubleCheck)) {
      found.removeWhere((i) => i.id == Intents.checks && i.arg == '1');
    }
    return _alternatives(q, _dedupe(found), positions);
  }

  // Only instrumental forms and direct modifiers name the attacking
  // piece. In "вилка на ферзя и ладью" both nouns are targets.
  static String? _forkActor(String q, Match m) {
    final after = q.substring(m.start);
    final before = q.substring(0, m.start);
    final actor = RegExp(
      r'^(?:(?:вилк[а-я]*|двойн[а-я]* (?:удар|нападение)) )?'
      r'(конем|пешкой|ферзем|ладьей|слоном|королем)(?![а-я])',
    ).firstMatch(after)?[1] ??
        RegExp(r'(?:^| )(конем|пешкой|ферзем|ладьей|слоном|королем|knight|pawn|queen|rook|bishop|king) $')
            .firstMatch(before)?[1];
    return switch (actor) {
      'конем' || 'knight' => 'N',
      'пешкой' || 'pawn' => 'P',
      'ферзем' || 'queen' => 'Q',
      'ладьей' || 'rook' => 'R',
      'слоном' || 'bishop' => 'B',
      'королем' || 'king' => 'K',
      _ => null,
    };
  }

  static String? _mateDistance(String suffix) {
    final m = RegExp(r'^ (?:в|за|in) ([1-9]\d?|один|два|три|четыре|пять|one|two|three|four|five)(?![а-яa-z0-9])')
        .firstMatch(suffix);
    if (m == null) return null;
    const words = {'один': '1', 'два': '2', 'три': '3', 'четыре': '4', 'пять': '5',
      'one': '1', 'two': '2', 'three': '3', 'four': '4', 'five': '5'};
    return words[m[1]] ?? m[1];
  }

  static String? _promotionTarget(String q) {
    final m = _re(r'{L}(в|to)\s+((a|the)\s+)?(коня|ладью|слона|ферз[яи]|дамки|knight|rook|bishop|queen){R}')
        .firstMatch(q);
    return switch (m?[4]) {
      'коня' || 'knight' => 'N',
      'слона' || 'bishop' => 'B',
      'ладью' || 'rook' => 'R',
      'ферзя' || 'ферзи' || 'дамки' || 'queen' => 'Q',
      _ => null,
    };
  }

  static String? _castleSide(String q) {
    if (RegExp(r'[o0]-[o0]-[o0]|длинн[а-я]* рокир|long castl|castl[a-z]* (long|queenside)').hasMatch(q)) {
      return 'O-O-O';
    }
    if (RegExp(r'[o0]-[o0]|коротк[а-я]* рокир|short castl|castl[a-z]* (short|kingside)').hasMatch(q)) {
      return 'O-O';
    }
    return null;
  }

  // Bind "or" to the adjacent motifs. Other clauses (and all exclusions)
  // stay independent, e.g. "вилка или связка, но без жертвы".
  static List<QueryIntent> _alternatives(String q, List<QueryIntent> intents, Map<QueryIntent, int> positions) {
    final joins = RegExp(r' (?:или|либо|or) ').allMatches(q);
    if (joins.isEmpty) return intents;
    final ordered = [...intents]..sort((a, b) => positions[a]!.compareTo(positions[b]!));
    final groups = <QueryIntent, int>{};
    for (final join in joins) {
      final left = ordered.where((i) => positions[i]! < join.start).lastOrNull;
      final right = ordered.where((i) => positions[i]! >= join.end).firstOrNull;
      if (left == null || right == null || left.negated || right.negated) continue;
      if (RegExp(r'[,.;:!?]| (и|но|and|but) ').hasMatch(q.substring(positions[left]!, positions[right]!))) {
        continue;
      }
      final group = groups[left] ?? join.start;
      groups[left] = group;
      groups[right] = group;
    }
    return [
      for (final i in ordered)
        if (groups.containsKey(i))
          QueryIntent(i.id, arg: i.arg, weight: i.weight, alternative: groups[i])
        else
          i,
    ];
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
  static String fixTypos(String q) => q.replaceAllMapped(RegExp(r'[а-я]{4,}'), (m) {
    final w = m.group(0)!;
    if (_stems.any(w.startsWith) || w.startsWith('связан') || w == 'проходе' || w.startsWith('закрыт')) return w;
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
