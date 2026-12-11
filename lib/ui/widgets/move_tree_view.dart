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
  const MoveTreeView({super.key});

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    if (!c.hasMoves) return const SizedBox.shrink();
    final marked = {
      for (final m in c.moments ?? const []) ?m.played,
    };
    final tokens = <Widget>[];
    final rootFen = c.rootFen;

    void move(MoveNode n, int depth, bool number) {
      final label = SanFormatter.moveLabel(rootFen, n.ply - 1);
      final white = !label.endsWith('...');
      tokens.add(_MoveToken(
        node: n,
        number: white || number ? label : null,
        depth: depth,
        current: identical(n, c.current),
        marked: marked.contains(n),
      ));
    }

    void comment(MoveNode n, int depth) {
      tokens.add(Padding(
        padding: const EdgeInsets.symmetric(horizontal: 3, vertical: 4),
        child: Text(
          n.comment!,
          style: TextStyle(fontStyle: FontStyle.italic, fontSize: 12.5, color: depth == 0 ? Colors.white60 : Colors.white38),
        ),
      ));
    }

    void bracket(String b, int depth) => tokens.add(Padding(
          padding: const EdgeInsets.symmetric(vertical: 4),
          child: Text(b, style: TextStyle(color: Colors.white38, fontSize: depth > 1 ? 12.5 : 13.5)),
        ));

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
    return Padding(
      padding: const EdgeInsets.fromLTRB(10, 6, 10, 10),
      child: Wrap(crossAxisAlignment: WrapCrossAlignment.center, children: tokens),
    );
  }
}

class _StartToken extends StatelessWidget {
  const _StartToken();

  @override
  Widget build(BuildContext context) => Container(
        width: 6,
        height: 18,
        margin: const EdgeInsets.only(right: 4),
        decoration: BoxDecoration(color: AppTheme.accent.withValues(alpha: 0.6), borderRadius: BorderRadius.circular(2)),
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
  void didUpdateWidget(_MoveToken old) {
    super.didUpdateWidget(old);
    if (widget.current && !old.current) {
      WidgetsBinding.instance.addPostFrameCallback((_) {
        final ctx = _key.currentContext;
        if (ctx != null && mounted) {
          Scrollable.ensureVisible(ctx, duration: const Duration(milliseconds: 150), alignmentPolicy: ScrollPositionAlignmentPolicy.keepVisibleAtEnd);
        }
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final n = widget.node;
    final c = context.read<AnalysisController>();
    final main = widget.depth == 0;
    final nag = n.assessment;
    final size = main ? 14.5 : 13.0;
    return InkWell(
      key: _key,
      borderRadius: BorderRadius.circular(5),
      onTap: () => c.goTo(n),
      onLongPress: () => NodeActionsSheet.show(context, n),
      child: Container(
        padding: const EdgeInsets.symmetric(horizontal: 3, vertical: 4),
        decoration: BoxDecoration(
          color: widget.current ? AppTheme.accent.withValues(alpha: 0.28) : null,
          borderRadius: BorderRadius.circular(5),
          border: widget.marked ? const Border(bottom: BorderSide(color: AppTheme.bad, width: 2)) : null,
        ),
        child: Text.rich(
          TextSpan(children: [
            if (widget.number != null)
              TextSpan(text: '${widget.number} ', style: TextStyle(color: Colors.white38, fontSize: size - 1)),
            TextSpan(
              text: n.san,
              style: TextStyle(
                fontSize: size,
                fontWeight: main ? FontWeight.w600 : FontWeight.w400,
                color: main ? Colors.white : Colors.white70,
              ),
            ),
            if (nag != null)
              TextSpan(
                text: Nag.symbol(nag),
                style: TextStyle(fontSize: size, fontWeight: FontWeight.w800, color: AppTheme.nagColor(nag)),
              ),
          ]),
          style: AppTheme.notation,
        ),
      ),
    );
  }
}
