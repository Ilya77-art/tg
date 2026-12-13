import 'board_ideas.dart';
import 'position_themes.dart';

/// Deterministic semantic tags attached to every line profile.
///
/// Tags are phrased from the point of view of the side to move ("mover")
/// unless they explicitly say otherwise. They are the shared vocabulary of
/// the heuristic ranker, the LLM prompt and the UI chips.
abstract final class FeatureTags {
  static const pawnSacrifice = 'pawn_sacrifice';
  static const exchangeSacrifice = 'exchange_sacrifice';
  static const pieceSacrifice = 'piece_sacrifice';
  static const queenSacrifice = 'queen_sacrifice';
  static const temporarySacrifice = 'temporary_sacrifice';
  static const opponentSacrifice = 'opponent_sacrifice';
  static const kingAttack = 'king_attack';
  static const pawnStorm = 'pawn_storm';
  static const enemyKingInCenter = 'enemy_king_in_center';
  static const ownKingExposed = 'own_king_exposed';
  static const castles = 'castles';
  static const queensTraded = 'queens_traded';
  static const queensKept = 'queens_kept';
  static const simplification = 'simplification';
  static const centerOpened = 'center_opened';
  static const fileOpened = 'file_opened';
  static const passedPawnCreated = 'passed_pawn_created';
  static const isolatedPawn = 'isolated_pawn';
  static const doubledPawns = 'doubled_pawns';
  static const endgame = 'endgame';
  static const extraPawn = 'extra_pawn';
  static const materialAdvantage = 'material_advantage';
  static const materialDeficit = 'material_deficit';
  static const quiet = 'quiet';
  static const sharp = 'sharp';
  static const pin = 'pin';
  static const fork = 'fork';
  static const checks = 'checks';
  static const forcedExchanges = 'forced_exchanges';
  static const promotion = 'promotion';
  static const mate = 'mate';
  static const winning = 'winning';
  static const equal = 'equal';
  static const worse = 'worse';
  static const bestLine = 'best_line';
  static const outpost = 'outpost';
  static const weakSquares = 'weak_squares';
  static const enemyBadBishop = 'enemy_bad_bishop';
  static const badBishop = 'bad_bishop';
  static const oppositeBishops = 'opposite_bishops';
  static const minorityAttack = 'minority_attack';
  static const kingWalk = 'king_walk';
  static const prophylaxis = 'prophylaxis';
  static const perpetual = 'perpetual';
  static const fortress = 'fortress';

  /// Prefix for per-file tags: `open_f_file`.
  static String openFile(String file) => 'open_${file}_file';

  static const ru = <String, String>{
    pawnSacrifice: 'жертва пешки',
    exchangeSacrifice: 'жертва качества',
    pieceSacrifice: 'жертва фигуры',
    queenSacrifice: 'жертва ферзя',
    temporarySacrifice: 'временная жертва',
    opponentSacrifice: 'соперник жертвует',
    kingAttack: 'атака на короля',
    pawnStorm: 'пешечный штурм',
    enemyKingInCenter: 'король соперника в центре',
    ownKingExposed: 'свой король ослаблен',
    castles: 'рокировка',
    queensTraded: 'размен ферзей',
    queensKept: 'ферзи на доске',
    simplification: 'упрощение',
    centerOpened: 'вскрытие центра',
    fileOpened: 'вскрытие линии',
    passedPawnCreated: 'проходная пешка',
    isolatedPawn: 'изолированная пешка',
    doubledPawns: 'сдвоенные пешки',
    endgame: 'эндшпиль',
    extraPawn: 'лишняя пешка',
    materialAdvantage: 'материальный перевес',
    materialDeficit: 'меньше материала',
    quiet: 'спокойно',
    sharp: 'остро',
    pin: 'связка',
    fork: 'вилка',
    checks: 'шахи',
    forcedExchanges: 'форсированные размены',
    promotion: 'превращение',
    mate: 'мат',
    winning: 'решающий перевес',
    equal: 'равенство',
    worse: 'хуже по оценке',
    bestLine: 'лучший ход движка',
    outpost: 'форпост',
    weakSquares: 'слабые поля соперника',
    enemyBadBishop: 'плохой слон соперника',
    badBishop: 'свой плохой слон',
    oppositeBishops: 'разноцветные слоны',
    minorityAttack: 'атака меньшинства',
    kingWalk: 'поход короля',
    prophylaxis: 'профилактика',
    perpetual: 'вечный шах',
    fortress: 'защита без материала',
  };

  static String label(String tag) {
    final l = ru[tag] ?? BoardIdeas.labels[tag] ?? PositionThemes.labels[tag];
    if (l != null) return l;
    final m = RegExp(r'^open_([a-h])_file$').firstMatch(tag);
    if (m != null) return 'открыта вертикаль ${m.group(1)}';
    return tag;
  }
}
