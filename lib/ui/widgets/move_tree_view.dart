import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/game_tree.dart';
import '../../core/chess/line_validator.dart';
import '../../state/analysis_controller.dart';
import '../../core/review/game_review.dart';
import '../theme.dart';
import 'eval_graph.dart';
import 'node_actions_sheet.dart';

/// The game in its own panel under the engine: a header with the size of
/// the game and the tree, which scrolls on its own and keeps the current
/// move in sight.
class GamePanel extends StatelessWidget {
  const GamePanel({super.key});

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final (moves, variations) = _size(c);
    return Container(
      key: const Key('game-panel'),
      margin: const EdgeInsets.symmetric(horizontal: 12),
      clipBehavior: Clip.antiAlias,
      decoration: BoxDecoration(
        color: AppTheme.surface,
        borderRadius: BorderRadius.circular(16),
        border: Border.all(color: AppTheme.line),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 8, 12, 2),
            child: LayoutBuilder(
              builder: (context, box) => Row(
                children: [
                  const Icon(Icons.format_list_numbered, size: 16, color: AppTheme.blue),
                  const SizedBox(width: 6),
                  Text('ПАРТИЯ', style: AppTheme.overline.copyWith(fontSize: 12)),
                  const SizedBox(width: 8),
                  Expanded(
                    child: Text(
                      [
                        if (moves > 0) '$moves ${_plural(moves, 'ход', 'хода', 'ходов')}',
                        if (variations > 0) '$variations ${_plural(variations, 'вариант', 'варианта', 'вариантов')}',
                      ].join(' · '),
                      key: const Key('game-size'),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: AppTheme.body(12, color: AppTheme.muted, weight: FontWeight.w600),
                    ),
                  ),
                  if (_reviewText(c) case final text?)
                    // The review status comes first; the size of the game
                    // gives way on a narrow screen.
                    ConstrainedBox(
                      constraints: BoxConstraints(maxWidth: box.maxWidth * 0.5),
                      child: Text(
                        text,
                        key: const Key('review-status'),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: AppTheme.body(12, color: AppTheme.ink, weight: FontWeight.w700),
                      ),
                    ),
                ],
              ),
            ),
          ),
          if (c.engineOn || (c.review?.done ?? 0) > 0) const EvalGraph(),
          Expanded(
            child: c.hasMoves
                ? const SingleChildScrollView(key: Key('notation'), child: MoveTreeView())
                : Padding(
                    padding: const EdgeInsets.fromLTRB(12, 4, 12, 8),
                    child: Text(
                      'Сделайте ход на доске или загрузите партию через меню ⋮',
                      style: AppTheme.body(13, color: AppTheme.faint),
                    ),
                  ),
          ),
        ],
      ),
    );
  }

  /// «разбор 40 %» while the background review runs, «точность 87 / 74 %»
  /// (White / Black) when it is done.
  static String? _reviewText(AnalysisController c) {
    final r = c.review;
    if (r == null || r.total < 3) return null;
    if (!r.complete) {
      if (!c.engineOn || !c.settings.gameReview) return null;
      return 'разбор ${(r.fraction * 100).round()}\u202F%';
    }
    final (w, b) = r.accuracy;
    if (w == null || b == null) return null;
    return 'точность ${w.round()} / ${b.round()}\u202F%';
  }

  /// Full moves of the main line and the number of variations.
  static (int, int) _size(AnalysisController c) {
    var plies = 0;
    var n = c.tree.root;
    while (n.children.isNotEmpty) {
      n = n.children.first;
      plies++;
    }
    var variations = 0;
    void walk(MoveNode m) {
      for (final (i, child) in m.children.indexed) {
        if (i > 0) variations++;
        walk(child);
      }
    }

    walk(c.tree.root);
    if (plies == 0) return (0, variations);
    final first = int.tryParse(SanFormatter.moveLabel(c.rootFen, 0).split('.').first) ?? 1;
    final last = int.tryParse(SanFormatter.moveLabel(c.rootFen, plies - 1).split('.').first) ?? first;
    return (last - first + 1, variations);
  }

  static String _plural(int n, String one, String few, String many) {
    final m10 = n % 10, m100 = n % 100;
    if (m10 == 1 && m100 != 11) return one;
    if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return few;
    return many;
  }
}

/// The game with all variations, PGN style: the main line in bold, each
/// variation off the main line on its own indented lines with a rule at
/// the left (deeper ones inside it in brackets), comments in italics,
/// glyphs in colour. Tap a move to go there, long-press it for glyphs,
/// comment, promote or delete.
class MoveTreeView extends StatelessWidget {
  const MoveTreeView({super.key});

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    if (!c.hasMoves) return const SizedBox.shrink();
    final marked = {for (final m in c.moments ?? const []) ?m.played};
    // Marks of the background review on the main line moves.
    final judged = <MoveNode, MoveJudgement>{
      for (final m in c.review?.moves ?? const <ReviewedMove>[]) m.node: ?m.judgement,
    };
    final rootFen = c.rootFen;
    // Paragraphs: the main line between variations (indent 0) and each
    // variation off the main line (indent 1).
    final paragraphs = <(int, List<Widget>)>[(0, <Widget>[])];
    List<Widget> tokens() => paragraphs.last.$2;
    void paragraph(int indent) {
      if (tokens().isEmpty) {
        paragraphs.last = (indent, paragraphs.last.$2);
      } else {
        paragraphs.add((indent, <Widget>[]));
      }
    }

    void move(MoveNode n, int depth, bool number) {
      final label = SanFormatter.moveLabel(rootFen, n.ply - 1);
      final white = !label.endsWith('...');
      tokens().add(
        _MoveToken(
          node: n,
          number: white || number ? label : null,
          depth: depth,
          current: identical(n, c.current),
          marked: marked.contains(n),
          judged: judged[n],
        ),
      );
    }

    void comment(MoveNode n, int depth) {
      tokens().add(
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 3, vertical: 3),
          child: Text(
            n.comment!,
            style: AppTheme.body(depth == 0 ? 14.5 : 13.5, color: AppTheme.muted).copyWith(fontStyle: FontStyle.italic),
          ),
        ),
      );
    }

    void bracket(String b) => tokens().add(
      Padding(
        padding: const EdgeInsets.symmetric(vertical: 3),
        child: Text(b, style: AppTheme.body(15, color: AppTheme.faint)),
      ),
    );

    void line(MoveNode from, int depth, bool startOfLine) {
      var parent = from;
      var needNumber = startOfLine;
      while (parent.children.isNotEmpty) {
        final main = parent.children.first;
        move(main, depth, needNumber);
        needNumber = false;
        if (main.comment != null) {
          comment(main, depth);
          needNumber = true;
        }
        for (final alt in parent.children.skip(1)) {
          // Off the main line: a block of its own; deeper: in brackets.
          final block = depth == 0;
          if (block) {
            paragraph(1);
          } else {
            bracket('(');
          }
          move(alt, depth + 1, true);
          if (alt.comment != null) comment(alt, depth + 1);
          line(alt, depth + 1, alt.comment != null);
          if (block) {
            paragraph(0);
          } else {
            bracket(')');
          }
          needNumber = true;
        }
        parent = main;
      }
    }

    if (c.current.isRoot) tokens().add(const _StartToken());
    line(c.tree.root, 0, true);
    return Padding(
      padding: const EdgeInsets.fromLTRB(8, 2, 8, 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          for (final (i, (indent, row)) in paragraphs.indexed)
            if (row.isNotEmpty)
              indent == 0
                  ? Wrap(crossAxisAlignment: WrapCrossAlignment.center, children: row)
                  : Container(
                      key: Key('variation-$i'),
                      margin: const EdgeInsets.fromLTRB(10, 2, 0, 2),
                      padding: const EdgeInsets.only(left: 6),
                      decoration: const BoxDecoration(
                        border: Border(left: BorderSide(color: AppTheme.line, width: 3)),
                      ),
                      child: Wrap(crossAxisAlignment: WrapCrossAlignment.center, children: row),
                    ),
        ],
      ),
    );
  }
}

class _StartToken extends StatelessWidget {
  const _StartToken();

  @override
  Widget build(BuildContext context) => Container(
    width: 6,
    height: 20,
    margin: const EdgeInsets.only(left: 4, right: 4),
    decoration: BoxDecoration(color: AppTheme.blue, borderRadius: BorderRadius.circular(4)),
  );
}

class _MoveToken extends StatefulWidget {
  const _MoveToken({
    required this.node,
    required this.number,
    required this.depth,
    required this.current,
    required this.marked,
    this.judged,
  });

  final MoveNode node;
  final String? number;
  final int depth;
  final bool current;
  final bool marked;

  /// The review's mark, shown when the move has no glyph of its own.
  final MoveJudgement? judged;

  @override
  State<_MoveToken> createState() => _MoveTokenState();
}

class _MoveTokenState extends State<_MoveToken> {
  final _key = GlobalKey();

  @override
  void initState() {
    super.initState();
    // A game loaded at its end, or a jump into it: show the current move.
    if (widget.current) _reveal(Duration.zero);
  }

  @override
  void didUpdateWidget(_MoveToken old) {
    super.didUpdateWidget(old);
    if (widget.current && !old.current) _reveal(const Duration(milliseconds: 150));
  }

  void _reveal(Duration duration) {
    WidgetsBinding.instance.addPostFrameCallback((_) {
      final ctx = _key.currentContext;
      if (ctx != null && mounted) {
        Scrollable.ensureVisible(
          ctx,
          duration: duration,
          alignmentPolicy: ScrollPositionAlignmentPolicy.keepVisibleAtEnd,
        );
      }
    });
  }

  @override
  Widget build(BuildContext context) {
    final n = widget.node;
    final c = context.read<AnalysisController>();
    final main = widget.depth == 0;
    final nag = n.assessment;
    final size = main ? 16.5 : 14.5;
    final current = widget.current;
    final ink = current ? Colors.white : (main ? AppTheme.ink : AppTheme.muted);
    final number = widget.number;
    final move = InkWell(
      borderRadius: BorderRadius.circular(9),
      onTap: () {
        if (c.previewLine!=null) c.closePreview();
        c.goTo(n);
      },
      onSecondaryTap: () => NodeActionsSheet.show(context,n),
      onLongPress: () => NodeActionsSheet.show(context, n),
      child: Container(
        padding: EdgeInsets.symmetric(horizontal: current ? 7 : 3, vertical: 2),
        decoration: BoxDecoration(
          color: current ? AppTheme.blue : null,
          borderRadius: BorderRadius.circular(9),
          border: widget.marked ? const Border(bottom: BorderSide(color: AppTheme.orange, width: 2.5)) : null,
        ),
        child: Text.rich(
          TextSpan(
            children: [
              TextSpan(
                text: n.san,
                style: TextStyle(fontSize: size, fontWeight: main ? FontWeight.w600 : FontWeight.w500, color: ink),
              ),
              if (nag != null)
                TextSpan(
                  text: Nag.symbol(nag),
                  style: TextStyle(
                    fontSize: size,
                    fontWeight: FontWeight.w800,
                    // ?! and ? stay orange on the blue pill, like in print.
                    color: current && nag != 6 && nag != 2 ? Colors.white : AppTheme.nagColor(nag),
                  ),
                )
              else if (widget.judged case final j?)
                // The engine's mark: lighter than a glyph of the game.
                TextSpan(
                  text: j.glyph,
                  style: TextStyle(
                    fontSize: size - 1,
                    fontWeight: FontWeight.w600,
                    color: current ? Colors.white : AppTheme.nagColor(j.nag).withValues(alpha: 0.85),
                  ),
                ),
            ],
          ),
          style: AppTheme.notation,
        ),
      ),
    );
    return Row(
      key: _key,
      mainAxisSize: MainAxisSize.min,
      children: [
        if (number != null)
          Padding(
            padding: const EdgeInsets.only(left: 4, right: 2),
            child: Text(
              number,
              style: AppTheme.notation.copyWith(color: AppTheme.faint, fontSize: size - 1, fontWeight: FontWeight.w500),
            ),
          ),
        move,
        const SizedBox(width: 2),
      ],
    );
  }
}
