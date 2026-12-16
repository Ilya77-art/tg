import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/agent/chess_agent.dart';
import '../../core/chess/line_validator.dart';
import '../../core/features/feature_tags.dart';
import '../../core/matching/game_search.dart';
import '../../core/matching/match_models.dart';
import '../../core/neural/maia.dart';
import '../../core/novelty/novelty_hunter.dart';
import '../../core/plans/plan_comparer.dart';
import '../../core/search/why_not.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import '../widgets/chess_text.dart';
import '../../state/study_log.dart';
import 'desktop_host.dart';
import '../screens/strategy_screen.dart';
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
  const _Body({required this.line,required this.moves, required this.explanation, required this.tags, this.warning, this.footnote});
  final ValidatedLine line;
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
        LineExplanation(context.watch<AnalysisController>(),line,explanation),
        const SizedBox(height: 8),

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
  if (DesktopHost.read(context)!=null) {
    open();
    return;
  }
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
          _Body(line:line,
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
          _Body(line:m.line,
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
                  ChessText(SanFormatter.format(r.line.fens.first,r.line.san.skip(1).take(c.journal.detail.plies).toList()),c,line:r.line,
                    key:const Key('why-not-refutation'),style:AppTheme.notation.copyWith(fontSize:18)),
                  if (r.refutationDepthText case final depth?)
                    Padding(
                      key: const Key('why-not-depth'),
                      padding: const EdgeInsets.only(top: 4),
                      child: Row(
                        children: [
                          const Icon(Icons.layers_outlined, size: 18, color: AppTheme.muted),
                          const SizedBox(width: 6),
                          Expanded(
                            child: Text(depth, style: AppTheme.body(15, color: AppTheme.muted)),
                          ),
                        ],
                      ),
                    ),
                ],
                if(c.journal.detail==Detail.expert)
                  LineExplanation(c,r.best,'Для сравнения · лучший вариант Stockfish'),
                if(c.journal.detail!=Detail.brief) for (final reason in r.reasons)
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
                          child: ChessText(reason.text,c,line:r.line, style: AppTheme.body(16.5, color: const Color(0xFF2B2D35))),
                        ),
                      ],
                    ),
                  ),
                if (c.whyNotHuman case final h?)
                  Container(
                    key: const Key('why-not-human'),
                    margin: const EdgeInsets.only(top: 12),
                    padding: const EdgeInsets.fromLTRB(12, 10, 12, 10),
                    decoration: BoxDecoration(color: AppTheme.background, borderRadius: BorderRadius.circular(10)),
                    child: Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        const Padding(
                          padding: EdgeInsets.only(top: 1),
                          child: Icon(Icons.people_alt_outlined, size: 22, color: AppTheme.muted),
                        ),
                        const SizedBox(width: 10),
                        Expanded(
                          child: Text(
                            [h.playedText, ?h.refutationText].join(' '),
                            style: AppTheme.body(16, color: const Color(0xFF2B2D35)),
                          ),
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

/// The plans as a small tree: the position, then А/Б/В with their first
/// move, idea, evaluation and risk. A tap opens the plan's card.
class PlanTree extends StatelessWidget {
  const PlanTree({super.key, required this.result});

  final PlanComparison result;

  @override
  Widget build(BuildContext context) {
    final c = context.read<AnalysisController>();
    void onOpen(int i) => _openOnBoard(context, (
      tag: PlanCard.heroTag(i),
      fen: result.fen,
      lastMove: null,
      arrow: result.plans[i].arrows.firstOrNull,
    ), () => c.openPlan(i));
    final plans = result.plans;
    final side = result.white ? 'белых' : 'чёрных';
    final sharp = result.sharpness;
    return Container(
      key: const Key('plan-tree'),
      margin: const EdgeInsets.fromLTRB(16, 14, 16, 6),
      padding: const EdgeInsets.fromLTRB(16, 14, 16, 14),
      decoration: BoxDecoration(color: AppTheme.surface, borderRadius: BorderRadius.circular(24)),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text('Планы $side', style: AppTheme.big(20)),
          const SizedBox(height: 8),
          Text(result.diagnosis, key: const Key('position-diagnosis'), style: AppTheme.body(15)),
          const SizedBox(height: 6),
          Text(result.recommendation, style: AppTheme.body(15, weight: FontWeight.w700,
              color: sharp?.onlyMove == true ? AppTheme.orange : AppTheme.blue)),
          const SizedBox(height: 6),
          Text('Ниже у каждого плана три уровня риска. Выберите продолжение в карточке.',
              style: AppTheme.body(14, color: AppTheme.muted)),
          const SizedBox(height: 8),
          for (var i = 0; i < plans.length; i++)
            InkWell(
              key: Key('plan-branch-$i'),
              onTap: () => onOpen(i),
              borderRadius: BorderRadius.circular(12),
              child: IntrinsicHeight(
                child: Row(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    // The branch line of the tree.
                    SizedBox(
                      width: 18,
                      child: CustomPaint(painter: _BranchPainter(last: i == plans.length - 1)),
                    ),
                    Padding(
                      padding: const EdgeInsets.symmetric(vertical: 8),
                      child: PlanLetter(plans[i].letter, size: 34),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Padding(
                        padding: const EdgeInsets.symmetric(vertical: 8),
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(plans[i].title, style: AppTheme.body(16.5, weight: FontWeight.w800, height: 1.2)),
                            const SizedBox(height: 2),
                            Text(
                              [plans[i].firstMove, AppTheme.eval(plans[i].line.score), plans[i].risk.label].join(' · '),
                              style: AppTheme.body(14.5, color: AppTheme.muted, weight: FontWeight.w600),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ],
                ),
              ),
            ),
        ],
      ),
    );
  }
}

class _BranchPainter extends CustomPainter {
  const _BranchPainter({required this.last});
  final bool last;

  @override
  void paint(Canvas canvas, Size size) {
    final p = Paint()
      ..color = AppTheme.line
      ..strokeWidth = 2.5
      ..style = PaintingStyle.stroke;
    const x = 4.0;
    final mid = size.height / 2;
    canvas.drawLine(const Offset(x, 0), Offset(x, last ? mid : size.height), p);
    canvas.drawLine(Offset(x, mid), Offset(size.width, mid), p);
  }

  @override
  bool shouldRepaint(_BranchPainter old) => old.last != last;
}

/// «А» in a blue circle.
class PlanLetter extends StatelessWidget {
  const PlanLetter(this.letter, {super.key, this.size = 40});
  final String letter;
  final double size;

  @override
  Widget build(BuildContext context) => Container(
    width: size,
    height: size,
    alignment: Alignment.center,
    decoration: const BoxDecoration(color: AppTheme.blue, shape: BoxShape.circle),
    child: Text(letter, style: AppTheme.big(size * 0.48, color: Colors.white)),
  );
}

/// A plan: its letter and name, the board with its moves as arrows, the
/// evaluation and risk, the idea in words, the moves, the answer.
class PlanCard extends StatelessWidget {
  const PlanCard({super.key, required this.plan, required this.index});

  final Plan plan;
  final int index;

  static String heroTag(int index) => 'board-plan-$index';

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final p = plan;
    final route = c.selectedRoute(index);
    final fen = p.line.startFen;
    final tag = heroTag(index);
    void open() => _openOnBoard(context, (
      tag: tag,
      fen: fen,
      lastMove: null,
      arrow: p.arrows.firstOrNull,
    ), () => c.openPlan(index));
    final wdl = p.line.wdl;
    final white = fen.split(' ')[1] == 'w';
    final chances = wdl == null ? null : (white ? wdl.percent.$1 : wdl.percent.$3);
    final notes = [if (route.conditional && p.counterplay != null) p.counterplay!, if (p.also.isNotEmpty) 'Тот же план: ${p.also.join(', ')}.'];
    final human = c.humanMoves;
    final natural = human == null || human.fen != fen || p.line.uci.isEmpty
        ? null
        : planNaturalness(human, '${SanFormatter.moveLabel(fen, 0)} ${p.line.san.first}', p.line.uci.first);
    return _Frame(
      key: Key('plan-$index'),
      exact: c.plansResult?.recommended == p,
      onTap: open,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              PlanLetter(p.letter),
              const SizedBox(width: 12),
              Expanded(
                child: Text(p.title, style: AppTheme.body(19, weight: FontWeight.w800, height: 1.2)),
              ),
            ],
          ),
          const SizedBox(height: 12),
          _Head(
            board: Hero(
              tag: tag,
              flightShuttleBuilder: (_, _, _, _, _) => BoardHero.shuttle(fen, null, p.arrows.firstOrNull, c.flipped),
              child: MiniBoard(fen: fen, arrows: route.arrows, keySquares: p.keySquares, flipped: c.flipped, size: 116),
            ),
            overline: ['Вход', planLossText(p.lossCp), p.risk.label].join(' · ').toUpperCase(),
            overlineColor: switch (p.risk) {
              PlanRisk.low => AppTheme.green,
              PlanRisk.medium => AppTheme.orange,
              PlanRisk.high => AppTheme.red,
            },
            title: route.keyMoves.take(3).join(' '),
            eval: AppTheme.eval(p.line.score),
            loss: chances == null ? null : 'шансы $chances\u202F%',
          ),
          const SizedBox(height: 12),
          LineExplanation(c,route.line,p.idea),
          if (notes.isNotEmpty)
            Text(notes.join(' '), style: AppTheme.body(14.5, color: AppTheme.muted)),
          const SizedBox(height: 14),
          Text('Риск внутри плана', style: AppTheme.body(16, weight: FontWeight.w800)),
          Wrap(
            spacing: 6,
            children: [
              for (final risk in PlanRisk.values)
                FilterChip(
                  key: Key('plan-$index-${risk.name}'),
                  selected: route.style == risk,
                  showCheckmark: false,
                  label: Text(const ['Низкий', 'Средний', 'Высокий'][risk.index]),
                  onSelected: (_) => c.selectPlanRisk(index, risk),
                ),
            ],
          ),
          const SizedBox(height: 6),
          Text([route.goal, ?route.branchMove].join(' · '),
              key: Key('plan-aim-$index'), style: AppTheme.body(17, weight: FontWeight.w800, color: AppTheme.blue)),
          const SizedBox(height: 6),
          Text(route.status, style: AppTheme.body(14, color:route.matchesStyle ? AppTheme.muted : AppTheme.orange)),
          if(c.journal.detail!=Detail.brief) ChessText(route.steps,c,line:route.line,style: AppTheme.body(15.5)),
          const SizedBox(height: 6),
          if(c.journal.detail!=Detail.brief) ChessText(route.watch,c,line:route.line,style: AppTheme.body(15, color: route.conditional ? AppTheme.orange : AppTheme.muted)),
          const SizedBox(height: 8),

          if (p.practical case final pr?)
            Padding(
              key: Key('plan-practical-$index'),
              padding: const EdgeInsets.only(top: 10),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Icon(Icons.emoji_events_outlined, size: 20, color: AppTheme.muted),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      [pr.text, ?pr.depthText].join(' '),
                      style: AppTheme.body(15.5, color: const Color(0xFF2B2D35)),
                    ),
                  ),
                ],
              ),
            ),
          if (natural != null)
            Padding(
              key: Key('plan-human-$index'),
              padding: const EdgeInsets.only(top: 10),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Icon(Icons.people_alt_outlined, size: 20, color: AppTheme.muted),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(natural, style: AppTheme.body(15.5, color: AppTheme.muted)),
                  ),
                ],
              ),
            ),
          const SizedBox(height: 12),
          FilledButton.icon(
            key: Key('plan-show-$index'),
            onPressed: open,
            icon: const Icon(Icons.play_arrow, size: 24),
            label: const Text('Показать на доске'),
          ),
          OutlinedButton(
            key: Key('strategy-plan-$index'),
            onPressed: () => StrategyScreen.open(context, c, index: index),
            child: const Text('План на 15 ходов · карта и диалог'),
          ),
        ],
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

/// «Люди ~1500 начинают так в 18 % случаев» — how natural the plan's first
/// move is for people of the chosen rating.
String planNaturalness(HumanMoves human, String move, String uci) {
  final p = human.probabilityOf(uci);
  final who = 'люди ~${human.level.rating}';
  if (human.rankOf(uci) == 1) return 'Естественный ход: $who чаще всего играют $move (${humanPercent(p)}).';
  if (p < 0.02) return 'Неочевидный ход: $who играют $move лишь в ${humanPercent(p)} случаев.';
  return 'Естественность: $who играют $move в ${humanPercent(p)} случаев.';
}

/// An opening novelty: the move, how rare it is, its idea, the replies
/// people make and the trap among them.
class NoveltyCard extends StatelessWidget {
  const NoveltyCard({super.key, required this.novelty, required this.index});

  final Novelty novelty;
  final int index;

  static String heroTag(int index) => 'board-novelty-$index';

  static Color colorOf(NoveltyRisk r) => switch (r) {
    NoveltyRisk.low => AppTheme.green,
    NoveltyRisk.medium => AppTheme.orange,
    NoveltyRisk.high => AppTheme.red,
  };

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final n = novelty;
    final fen = n.line.startFen;
    final tag = heroTag(index);
    void open() =>
        _openOnBoard(context, (tag: tag, fen: fen, lastMove: null, arrow: n.uci), () => c.openNovelty(index));
    final trap = n.trapText;
    return _Frame(
      key: Key('novelty-$index'),
      exact: index == 0,
      onTap: open,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          _Head(
            board: Hero(
              tag: tag,
              flightShuttleBuilder: (_, _, _, _, _) => BoardHero.shuttle(fen, null, n.uci, c.flipped),
              child: MiniBoard(fen: fen, arrows: [n.uci], flipped: c.flipped, size: 116),
            ),
            overline: [n.kind, n.risk.label].join(' · ').toUpperCase(),
            overlineColor: colorOf(n.risk),
            title: '${n.label}${n.theoretical ? '!?' : ''}',
            eval: AppTheme.eval(n.line.score),
            loss: _lossText(n.lossCp),
          ),
          const SizedBox(height: 10),
          Text(
            n.rarityText,
            key: Key('novelty-rarity-$index'),
            style: AppTheme.body(15.5, color: AppTheme.muted),
          ),
          _Body(line:n.line,
            moves: n.line.formatted(maxPlies: 10),
            explanation: [n.title, if (n.idea.isNotEmpty) n.idea].join('. '),
            tags: const [],
          ),
          if (n.replies.isNotEmpty) ...[
            const SizedBox(height: 12),
            Text(
              'Ответы людей ~${n.humanRating}',
              style: AppTheme.body(14.5, color: AppTheme.muted, weight: FontWeight.w700),
            ),
            for (final r in n.replies)
              Padding(
                padding: const EdgeInsets.only(top: 4),
                child: Row(
                  children: [
                    SizedBox(width: 104, child: Text(r.label, style: AppTheme.notation.copyWith(fontSize: 16.5))),
                    SizedBox(
                      width: 56,
                      child: Text(humanPercent(r.p), style: AppTheme.body(15.5, weight: FontWeight.w700)),
                    ),
                    Expanded(
                      child: Text(
                        r.mistake
                            ? 'ошибка, −${AppTheme.pawns(r.lossCp)}${r.punish == null ? '' : ' (${r.punish})'}'
                            : r.lossCp <= 10
                            ? 'лучший ответ'
                            : 'играбельно',
                        style: AppTheme.body(15, color: r.mistake ? AppTheme.red : AppTheme.muted),
                      ),
                    ),
                  ],
                ),
              ),
            if (n.practical case final pr?)
              Padding(
                key: Key('novelty-practical-$index'),
                padding: const EdgeInsets.only(top: 8),
                child: Text(
                  [pr.text, ?pr.depthText].join(' '),
                  style: AppTheme.body(15.5, color: const Color(0xFF2B2D35), weight: FontWeight.w600),
                ),
              ),
          ],
          if (trap != null)
            Container(
              key: Key('novelty-trap-$index'),
              margin: const EdgeInsets.only(top: 12),
              padding: const EdgeInsets.fromLTRB(12, 10, 12, 10),
              decoration: BoxDecoration(color: AppTheme.peach, borderRadius: BorderRadius.circular(10)),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  const Icon(Icons.bolt, size: 22, color: AppTheme.orange),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(trap, style: AppTheme.body(16, color: const Color(0xFF2B2D35))),
                  ),
                ],
              ),
            ),
          const SizedBox(height: 12),
          FilledButton.icon(
            key: Key('novelty-show-$index'),
            onPressed: open,
            icon: const Icon(Icons.play_arrow, size: 24),
            label: const Text('Показать на доске'),
          ),
        ],
      ),
    );
  }
}

/// «Инструмент: сравнение планов · выбрала модель»: what the fast model
/// chose for the request.
class AgentRouteLine extends StatelessWidget {
  const AgentRouteLine({super.key, required this.route});

  final AgentRoute route;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 6, 16, 2),
      child: Row(
        children: [
          const Icon(Icons.call_split, size: 18, color: AppTheme.muted),
          const SizedBox(width: 6),
          Expanded(
            child: Text(
              'Инструмент: ${route.text}',
              key: const Key('agent-route'),
              style: AppTheme.body(15, color: AppTheme.muted, weight: FontWeight.w600),
            ),
          ),
        ],
      ),
    );
  }
}

/// The reasoning model's short answer over the cards, checked against the
/// tool's facts.
class AgentAnswerCard extends StatelessWidget {
  const AgentAnswerCard({super.key, required this.answer, required this.loading});

  final AgentAnswer? answer;
  final bool loading;

  @override
  Widget build(BuildContext context) {
    final a = answer;
    final text = a?.text;
    if (!loading && text == null) {
      if (a == null || a.issues.isEmpty) return const SizedBox.shrink();
      return Padding(
        padding: const EdgeInsets.fromLTRB(16, 8, 16, 2),
        child: Text(
          'Ответ модели скрыт: не прошёл проверку фактов (${a.issues.join('; ')}).',
          key: const Key('agent-answer-rejected'),
          style: AppTheme.body(14.5, color: AppTheme.muted),
        ),
      );
    }
    return Container(
      key: const Key('agent-answer'),
      margin: const EdgeInsets.fromLTRB(16, 10, 16, 4),
      padding: const EdgeInsets.fromLTRB(16, 14, 16, 16),
      decoration: BoxDecoration(
        color: AppTheme.blue.withValues(alpha: 0.06),
        borderRadius: BorderRadius.circular(24),
        border: Border.all(color: AppTheme.blue.withValues(alpha: 0.35), width: 1.5),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const Icon(Icons.auto_awesome, size: 18, color: AppTheme.blue),
              const SizedBox(width: 6),
              Expanded(
                child: Text(
                  loading ? 'МОДЕЛЬ ПИШЕТ ОТВЕТ…' : 'ОТВЕТ · ${a!.model.toUpperCase()}',
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: AppTheme.body(13.5, color: AppTheme.blue, weight: FontWeight.w800),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          if (loading)
            const LinearProgressIndicator(minHeight: 3, color: AppTheme.blue, backgroundColor: AppTheme.line)
          else ...[
            ChessText(text!,context.watch<AnalysisController>(), key: const Key('agent-answer-text'), style: AppTheme.body(17, height: 1.4)),
            if (a!.rewritten)
              Padding(
                padding: const EdgeInsets.only(top: 8),
                child: Text(
                  'Первый ответ не прошёл проверку фактов — модель его переписала.',
                  key: const Key('agent-answer-rewritten'),
                  style: AppTheme.body(14, color: AppTheme.muted),
                ),
              ),
          ],
        ],
      ),
    );
  }
}
