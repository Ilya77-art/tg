import '../features/feature_tags.dart';
import '../features/position_features.dart';

/// Checks the key chess claims of a model-written explanation against the
/// deterministic features of the line it describes.
///
/// A small on-device model happily writes "жертва пешки и атака на короля"
/// about a quiet endgame while quoting real moves, so the move check alone
/// cannot catch it. Only claims that the features can decide are checked,
/// and a negated mention ("без размена ферзей", "не жертвуя") is read as
/// the opposite claim.
abstract final class ClaimChecker {
  static const _l = r'(?<![а-яёa-z])';

  static final List<({String name, RegExp re, bool Function(LineProfile p) holds})> _claims = [
    (
      name: 'жертва',
      re: RegExp('$_l(жертв|пожертв)', caseSensitive: false),
      holds: (p) =>
          p.material.sacrifices.isNotEmpty ||
          p.hasTag(FeatureTags.opponentSacrifice) ||
          p.hasTag(FeatureTags.materialDeficit),
    ),
    (
      name: 'мат',
      re: RegExp('$_l(мат|матом|матовая|матовую|матовой|заматовать)(?![а-яё])', caseSensitive: false),
      holds: (p) => p.tactics.mateInLine,
    ),
    (
      name: 'атака на короля',
      re: RegExp('$_l(атак[а-яё]*|нападени[а-яё]*)\\s+(на|против)\\s+(чёрн[а-яё]*\\s+|черн[а-яё]*\\s+|бел[а-яё]*\\s+)?корол',
          caseSensitive: false),
      holds: (p) =>
          p.hasTag(FeatureTags.kingAttack) ||
          p.hasTag(FeatureTags.enemyKingInCenter) ||
          p.hasTag(FeatureTags.checks) ||
          p.hasTag(FeatureTags.pawnStorm),
    ),
    (
      name: 'размен ферзей',
      re: RegExp('$_l(размен[а-яё]*|меня[а-яё]*)\\s+(ферз|ферей)', caseSensitive: false),
      holds: (p) => p.material.queensTraded,
    ),
    (
      name: 'вилка',
      re: RegExp('$_lвилк', caseSensitive: false),
      holds: (p) => p.hasTag(FeatureTags.fork),
    ),
    (
      name: 'связка',
      re: RegExp('$_l(связк|связыва)', caseSensitive: false),
      holds: (p) => p.hasTag(FeatureTags.pin),
    ),
    (
      name: 'вечный шах',
      re: RegExp('$_lвечн[а-яё]*\\s+шах', caseSensitive: false),
      holds: (p) => p.strategy.perpetualBy != null,
    ),
    (
      name: 'разноцветные слоны',
      re: RegExp('$_lразноцветн', caseSensitive: false),
      holds: (p) => p.hasTag(FeatureTags.oppositeBishops),
    ),
    (
      name: 'форпост',
      re: RegExp('$_lфорпост', caseSensitive: false),
      holds: (p) => p.strategy.white.outposts.isNotEmpty || p.strategy.black.outposts.isNotEmpty,
    ),
    (
      name: 'атака меньшинства',
      re: RegExp('$_lатак[а-яё]*\\s+меньшинств', caseSensitive: false),
      holds: (p) => p.strategy.white.minorityAttack != null || p.strategy.black.minorityAttack != null,
    ),
  ];

  static final _negation = RegExp(r'(без|не|нет|избега[а-яё]*|избеж[а-яё]*|сохраня[а-яё]*)\s+([а-яё]+\s+)?$',
      caseSensitive: false);

  /// Names of the claims in [text] that contradict [p]'s features.
  static List<String> contradictions(String text, LineProfile p) {
    final out = <String>[];
    for (final c in _claims) {
      for (final m in c.re.allMatches(text)) {
        final before = text.substring(m.start < 24 ? 0 : m.start - 24, m.start);
        final negated = _negation.hasMatch(before);
        final ok = negated ? !c.holds(p) || c.name == 'атака на короля' : c.holds(p);
        if (!ok && !out.contains(c.name)) out.add(c.name);
      }
    }
    return out;
  }

  /// Move notation glued to a number ("40e5", "40Ra3") — a sign of a model
  /// that lost track of the notation.
  static bool hasMalformedNotation(String text) =>
      RegExp(r'(?<![0-9.])\d{1,3}(?:[KQRBN][a-h]?[1-8]?x?[a-h][1-8]|[a-h]x?[a-h]?[1-8])(?![0-9])').hasMatch(text);
}
