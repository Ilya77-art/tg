import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/line_validator.dart';
import '../../core/features/feature_tags.dart';
import '../../core/matching/game_search.dart';
import '../../core/matching/match_models.dart';
import '../../core/search/why_not.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import 'board_view.dart';
import 'match_detail_sheet.dart';

const _hiddenTags = {FeatureTags.bestLine, FeatureTags.equal, FeatureTags.fileOpened};

/// The mini board of a result card and the main board share a [Hero]: the
/// card's board grows into the main board when a result is opened and
/// shrinks back when the results come back.
abstract final class BoardHero {
  static String forLine(int lineId) => 'board-line-$lineId';
  static String forMoment(GameMoment m) => 'board-moment-${m.position.ply}-${m.line.uci.first}';

  /// The tag the main board carries now and what to draw while it flies.
  static final current = ValueNotifier<({String tag, String fen, String? lastMove, String? arrow})?>(null);

  static void clear() => current.value = null;

  static Widget shuttle(String fen, String? lastMove, String? arrow, bool flipped) => LayoutBuilder(
    builder: (context, box) => MiniBoard(
      fen: fen,
      lastMove: lastMove,
      arrow: arrow,
      flipped: flipped,
      size: box.biggest.shortestSide,
      radius: 12,
    ),
  );
}

/// Card frame of the results: white, rounded, outlined in blue when the
/// result is exactly what was asked for.
class _Frame extends StatelessWidget {
  const _Frame({super.key, required this.exact, required this.onTap, this.onLongPress, required this.child});
  final bool exact;
  final VoidCallback onTap;
  final VoidCallback? onLongPress;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 6, 16, 8),
      child: Material(
        color: AppTheme.surface,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(24),
          side: BorderSide(color: exact ? AppTheme.blue : AppTheme.line, width: exact ? 2.5 : 1.5),
        ),
        clipBehavior: Clip.antiAlias,
        child: InkWell(
          onTap: onTap,
          onLongPress: onLongPress,
          child: Padding(padding: const EdgeInsets.fromLTRB(16, 16, 16, 18), child: child),
        ),
      ),
    );
  }
}

class _Head extends StatelessWidget {
  const _Head({
    required this.board,
    required this.overline,
    required this.title,
    required this.eval,
    required this.loss,
    this.overlineColor,
  });

  final Widget board;
  final String overline;
  final Color? overlineColor;
  final String title;
  final String eval;
  final String? loss;

  @override
  Widget build(BuildContext context) {
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        board,
        const SizedBox(width: 14),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                overline,
                key: const Key('card-overline'),
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
                style: overlineColor == null ? AppTheme.overline : AppTheme.overline.copyWith(color: overlineColor),
              ),
              const SizedBox(height: 4),
              Text(title, style: AppTheme.body(20, weight: FontWeight.w800, height: 1.2)),
              const SizedBox(height: 6),
              Wrap(
                crossAxisAlignment: WrapCrossAlignment.center,
                spacing: 10,
                children: [
                  Text(eval, style: AppTheme.big(18)),
                  if (loss != null)
                    Text(
                      loss!,
                      style: AppTheme.body(15, color: AppTheme.muted, weight: FontWeight.w600),
                    ),
                ],
              ),
            ],
          ),
        ),
      ],
    );
  }
}

class _Body extends StatelessWidget {
  const _Body({required this.moves, required this.explanation, required this.tags, this.warning, this.footnote});
  final String moves;
  final String explanation;
  final List<String> tags;
  final String? warning;
  final String? footnote;

  @override
  Widget build(BuildContext context) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        const SizedBox(height: 14),
        Text(moves, maxLines: 2, overflow: TextOverflow.ellipsis, style: AppTheme.notation.copyWith(fontSize: 19)),
        const SizedBox(height: 8),
        Text(explanation, style: AppTheme.body(16.5, color: const Color(0xFF2B2D35))),
        if (warning != null)
          Padding(
            padding: const EdgeInsets.only(top: 6),
            child: Text(
              warning!,
              style: AppTheme.body(14.5, color: AppTheme.red, weight: FontWeight.w700),
            ),
          ),
        if (tags.isNotEmpty) ...[
          const SizedBox(height: 12),
          Wrap(spacing: 8, runSpacing: 8, children: [for (final t in tags) TagPill(t)]),
        ],
        if (footnote != null)
          Padding(
            padding: const EdgeInsets.only(top: 12),
            child: Text(footnote!, style: AppTheme.body(15, color: AppTheme.muted)),
          ),
      ],
    );
  }
}

String? _lossText(int lossCp) => lossCp <= 10 ? 'лучший ход' : 'хуже лучшего на ${AppTheme.pawns(lossCp)}';

/// Opens a result on the main board: the card's board flies there.
void _openOnBoard(
  BuildContext context,
  ({String tag, String fen, String? lastMove, String? arrow}) hero,
  void Function() open,
) {
  BoardHero.current.value = hero;
  open();
  final nav = Navigator.of(context);
  if (nav.canPop()) nav.pop();
}

/// A found line: final position, title, relevance, evaluation, moves,
/// explanation and tags. Tap — open it on the board; long press — details.
class MatchCard extends StatelessWidget {
  const MatchCard({super.key, required this.match, required this.exact});

  final ScenarioMatch match;
  final bool exact;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final p = c.profileFor(match.lineId);
    final line = c.lineFor(match.lineId);
    if (line == null) return const SizedBox.shrink();
    final tags = p?.tags.where((x) => !_hiddenTags.contains(x)).take(4).map(FeatureTags.label).toList() ?? const [];
    final tag = BoardHero.forLine(match.lineId);
    final lastMove = line.uci.isEmpty ? null : line.uci.last;
    final overline = [
      'Совпадение ${match.relevanceScore} %',
      if (p?.origin != null) p!.origin!,
      if (match.source == MatchSource.heuristic) 'по признакам',
    ].join(' · ').toUpperCase();
    return _Frame(
      key: Key('match-${match.lineId}'),
      exact: exact,
      onTap: () => _openOnBoard(context, (
        tag: tag,
        fen: line.endFen,
        lastMove: lastMove,
        arrow: null,
      ), () => c.openPreview(match.lineId, ply: line.san.length)),
      onLongPress: () => MatchDetailSheet.show(context, match),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          _Head(
            board: Hero(
              tag: tag,
              flightShuttleBuilder: (_, _, _, _, _) => BoardHero.shuttle(line.endFen, lastMove, null, c.flipped),
              child: MiniBoard(fen: line.endFen, lastMove: lastMove, flipped: c.flipped, size: 116),
            ),
            overline: overline,
            title: match.title,
            eval: AppTheme.eval(p?.score ?? line.score),
            loss: p == null ? null : _lossText(p.evalLossCp),
          ),
          _Body(
            moves: p?.movesSan ?? line.formatted(maxPlies: 12),
            explanation: match.explanation,
            tags: tags,
            warning: match.unverifiedMoves.isEmpty ? null : 'Ходы вне расчёта: ${match.unverifiedMoves.join(', ')}',
          ),
        ],
      ),
    );
  }
}

/// A moment of the game found by the whole-game search.
class MomentCard extends StatelessWidget {
  const MomentCard({super.key, required this.moment, required this.index});

  final GameMoment moment;
  final int index;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final m = moment;
    final label = SanFormatter.moveLabel(m.line.startFen, 0);
    final number = label.replaceAll('.', '');
    // Capitals for the words, the moves stay as written: «В ПАРТИИ 6. d4».
    final where = m.missed
        ? 'В ПАРТИИ ${m.playedLabel}'
        : m.played == null
        ? 'КОНЕЦ ПАРТИИ'
        : 'СЫГРАНО';
    final tag = BoardHero.forMoment(m);
    final lastMove = m.position.isRoot ? null : m.position.uci;
    final merged = m.merged;
    return _Frame(
      key: Key('moment-$index'),
      exact: true,
      onTap: () => _openOnBoard(context, (
        tag: tag,
        fen: m.position.fen,
        lastMove: lastMove,
        arrow: m.line.uci.first,
      ), () => c.openMoment(m)),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          _Head(
            board: Hero(
              tag: tag,
              flightShuttleBuilder: (_, _, _, _, _) =>
                  BoardHero.shuttle(m.position.fen, lastMove, m.line.uci.first, c.flipped),
              child: MiniBoard(
                fen: m.position.fen,
                lastMove: lastMove,
                arrow: m.line.uci.first,
                flipped: c.flipped,
                size: 116,
              ),
            ),
            overline: 'ХОД $number · $where',
            title: m.title,
            eval: AppTheme.eval(m.profile.score),
            loss: _lossText(m.profile.evalLossCp),
          ),
          _Body(
            moves: m.line.formatted(maxPlies: 8),
            explanation: m.explanation,
            tags: [for (final i in m.matched.take(4)) i.label],
            footnote: merged.isEmpty
                ? null
                : merged.length == 1
                ? 'Соседний момент ${merged.single} объединён с этим'
                : 'Соседние моменты ${merged.join(', ')} объединены с этим',
          ),
        ],
      ),
    );
  }
}

/// The answer to «почему нельзя …?»: the verdict, the refutation, the
/// reasons from the extractor, and buttons to see it on the board.
class WhyNotCard extends StatelessWidget {
  const WhyNotCard({super.key, required this.result});

  final WhyNotResult result;

  static const heroTag = 'board-why-not';

  static Color colorOf(WhyNotVerdict v) => switch (v) {
    WhyNotVerdict.best || WhyNotVerdict.fine => AppTheme.green,
    WhyNotVerdict.inaccuracy => AppTheme.orange,
    _ => AppTheme.red,
  };

  static IconData iconOf(String kind) => switch (kind) {
    'mate' => Icons.dangerous_outlined,
    'hanging' || 'unguarded' || 'undefended' => Icons.front_hand_outlined,
    'material' => Icons.remove_circle_outline,
    'tactic' => Icons.bolt,
    'king' => Icons.shield_outlined,
    'positional' => Icons.grid_view,
    'only_reply' => Icons.looks_one_outlined,
    _ => Icons.trending_down,
  };

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final r = result;
    final color = colorOf(r.verdict);
    final good = r.verdict.index <= WhyNotVerdict.fine.index;
    final after = r.line.fens.isEmpty ? r.fen : r.line.fens.first;
    final reply = r.line.uci.length > 1 ? r.line.uci[1] : null;
    final bestLabel = '${SanFormatter.moveLabel(r.fen, 0)} ${r.bestSan}';
    void open({bool best = false}) => _openOnBoard(context, (
      tag: heroTag,
      fen: best ? r.fen : after,
      lastMove: best ? null : r.uci,
      arrow: best ? (r.best.uci.firstOrNull) : reply,
    ), () => c.openWhyNot(best: best));
    return Padding(
      key: const Key('why-not-card'),
      padding: const EdgeInsets.fromLTRB(16, 14, 16, 8),
      child: Material(
        color: AppTheme.surface,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(24),
          side: BorderSide(color: color, width: 2.5),
        ),
        clipBehavior: Clip.antiAlias,
        child: InkWell(
          onTap: open,
          child: Padding(
            padding: const EdgeInsets.fromLTRB(16, 16, 16, 18),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                _Head(
                  board: Hero(
                    tag: heroTag,
                    flightShuttleBuilder: (_, _, _, _, _) => BoardHero.shuttle(after, r.uci, reply, c.flipped),
                    child: MiniBoard(fen: after, lastMove: r.uci, arrow: reply, flipped: c.flipped, size: 116),
                  ),
                  overline: [r.verdict.label, if (!good) r.lossText].join(' · ').toUpperCase(),
                  overlineColor: color,
                  title: '${r.moveLabel}${r.verdict.glyph}',
                  eval: AppTheme.eval(r.line.score),
                  loss: r.isBest ? null : 'лучше $bestLabel',
                ),
                if (r.refutation.isNotEmpty && !r.isBest) ...[
                  const SizedBox(height: 14),
                  Text(
                    good ? 'Дальше' : 'Опровержение',
                    style: AppTheme.body(14.5, color: AppTheme.muted, weight: FontWeight.w700),
                  ),
                  const SizedBox(height: 2),
                  Text(
                    r.refutation,
                    key: const Key('why-not-refutation'),
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                    style: AppTheme.notation.copyWith(fontSize: 19),
                  ),
                ],
                for (final reason in r.reasons)
                  Padding(
                    padding: const EdgeInsets.only(top: 10),
                    child: Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Padding(
                          padding: const EdgeInsets.only(top: 1),
                          child: Icon(iconOf(reason.kind), size: 22, color: color),
                        ),
                        const SizedBox(width: 10),
                        Expanded(
                          child: Text(reason.text, style: AppTheme.body(16.5, color: const Color(0xFF2B2D35))),
                        ),
                      ],
                    ),
                  ),
                const SizedBox(height: 14),
                Wrap(
                  spacing: 10,
                  runSpacing: 10,
                  children: [
                    if (!r.isBest)
                      FilledButton.icon(
                        key: const Key('why-not-show'),
                        onPressed: open,
                        icon: const Icon(Icons.play_arrow, size: 24),
                        label: Text(good ? 'Показать ход' : 'Показать опровержение'),
                      ),
                    OutlinedButton.icon(
                      key: const Key('why-not-best'),
                      onPressed: () => open(best: true),
                      icon: const Icon(Icons.star_outline, size: 22),
                      label: Text(r.isBest ? 'Показать на доске' : 'Лучший ход $bestLabel'),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

class TagPill extends StatelessWidget {
  const TagPill(this.text, {super.key});
  final String text;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
      decoration: BoxDecoration(color: AppTheme.grey, borderRadius: BorderRadius.circular(14)),
      child: Text(text, style: AppTheme.body(15.5, weight: FontWeight.w600, height: 1.1)),
    );
  }
}
