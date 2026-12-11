import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/game_tree.dart';
import '../../core/chess/line_validator.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import 'node_actions_sheet.dart';

/// The game with all variations, PGN style: main line in bold,
/// variations in brackets, comments in italics, glyphs in colour.
/// Tap a move to go there, long-press it for glyphs, comment, promote or
/// delete.
class MoveTreeView extends StatelessWidget {
  const MoveTreeView({super.key, this.maxHeight});

  /// Show only a window of the game this tall, scrolled to the current
  /// move; null — the whole game.
  final double? maxHeight;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    if (!c.hasMoves) return const SizedBox.shrink();
    final marked = {for (final m in c.moments ?? const []) ?m.played};
    final tokens = <Widget>[];
    final rootFen = c.rootFen;

    void move(MoveNode n, int depth, bool number) {
      final label = SanFormatter.moveLabel(rootFen, n.ply - 1);
      final white = !label.endsWith('...');
      tokens.add(
        _MoveToken(
          node: n,
          number: white || number ? label : null,
          depth: depth,
          current: identical(n, c.current),
          marked: marked.contains(n),
        ),
      );
    }

    void comment(MoveNode n, int depth) {
      tokens.add(
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 3, vertical: 4),
          child: Text(
            n.comment!,
            style: AppTheme.body(depth == 0 ? 18 : 17, color: AppTheme.muted).copyWith(fontStyle: FontStyle.italic),
          ),
        ),
      );
    }

    void bracket(String b, int depth) => tokens.add(
      Padding(
        padding: const EdgeInsets.symmetric(vertical: 4),
        child: Text(b, style: AppTheme.body(depth > 1 ? 18 : 20, color: AppTheme.faint)),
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
          bracket('(', depth + 1);
          move(alt, depth + 1, true);
          if (alt.comment != null) comment(alt, depth + 1);
          line(alt, depth + 1, alt.comment != null);
          bracket(')', depth + 1);
          needNumber = true;
        }
        parent = main;
      }
    }

    if (c.current.isRoot) {
      tokens.add(const _StartToken());
    }
    line(c.tree.root, 0, true);
    final body = Padding(
      padding: const EdgeInsets.fromLTRB(12, 8, 12, 10),
      child: Wrap(crossAxisAlignment: WrapCrossAlignment.center, runSpacing: 2, children: tokens),
    );
    if (maxHeight == null) return body;
    return ConstrainedBox(
      key: const Key('notation'),
      constraints: BoxConstraints(maxHeight: maxHeight!),
      child: SingleChildScrollView(child: body),
    );
  }
}

class _StartToken extends StatelessWidget {
  const _StartToken();

  @override
  Widget build(BuildContext context) => Container(
    width: 8,
    height: 26,
    margin: const EdgeInsets.only(right: 6),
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
  });

  final MoveNode node;
  final String? number;
  final int depth;
  final bool current;
  final bool marked;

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
    final size = main ? 20.0 : 18.0;
    final current = widget.current;
    final ink = current ? Colors.white : (main ? AppTheme.ink : AppTheme.muted);
    final number = widget.number;
    final move = InkWell(
      borderRadius: BorderRadius.circular(12),
      onTap: () => c.goTo(n),
      onLongPress: () => NodeActionsSheet.show(context, n),
      child: Container(
        padding: EdgeInsets.symmetric(horizontal: current ? 9 : 3, vertical: 4),
        decoration: BoxDecoration(
          color: current ? AppTheme.blue : null,
          borderRadius: BorderRadius.circular(12),
          border: widget.marked ? const Border(bottom: BorderSide(color: AppTheme.orange, width: 3)) : null,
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
