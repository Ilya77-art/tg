import '../features/board_ideas.dart';
import '../features/position_features.dart';

/// Quick filters over the found scenarios.
class ResultFilters {
  const ResultFilters({this.notWorse = false, this.short = false, this.forcing = false});

  static const none = ResultFilters();

  /// Evaluation for the side to move not worse than −0.5.
  final bool notWorse;

  /// Something concrete (capture, check, sacrifice, tactical motif,
  /// promotion or mate) happens within 8 moves.
  final bool short;

  /// The first three moves of the side to move are checks, captures or
  /// promotions.
  final bool forcing;

  bool get any => notWorse || short || forcing;

  ResultFilters copyWith({bool? notWorse, bool? short, bool? forcing}) => ResultFilters(
        notWorse: notWorse ?? this.notWorse,
        short: short ?? this.short,
        forcing: forcing ?? this.forcing,
      );

  bool passes(LineProfile p) {
    if (notWorse && p.evalForMoverCp < -50) return false;
    if (short && firstEventPly(p) == null) return false;
    if (forcing && !isForcing(p)) return false;
    return true;
  }

  static final _forcingSan = RegExp(r'[x+#=]');

  static bool isForcing(LineProfile p, {int moves = 3}) {
    var seen = 0;
    for (var i = 0; i < p.sanList.length && seen < moves; i += 2) {
      if (!_forcingSan.hasMatch(p.sanList[i])) return false;
      seen++;
    }
    return seen > 0;
  }

  /// First ply (0-based) with a concrete event, within 8 moves.
  static int? firstEventPly(LineProfile p, {int maxPlies = 16}) {
    for (var i = 0; i < p.sanList.length && i < maxPlies; i++) {
      if (_forcingSan.hasMatch(p.sanList[i])) return i;
    }
    if (p.material.sacrifices.isNotEmpty || p.tactics.markers.any((m) => !BoardIdeas.labels.containsKey(m.type))) return 0;
    return null;
  }
}
