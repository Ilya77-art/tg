import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/game_tree.dart';
import '../../core/chess/line_validator.dart';
import '../../state/analysis_controller.dart';
import '../screens/search_screen.dart';
import '../theme.dart';
import 'desktop_host.dart';

/// Long-press menu of a move in the tree: glyph, comment, promote, delete.
class NodeActionsSheet extends StatefulWidget {
  const NodeActionsSheet({super.key, required this.node, this.desktop});

  final MoveNode node;
  final DesktopHost? desktop;

  static Future<void> show(BuildContext context, MoveNode node) {
    final c = context.read<AnalysisController>();
    final desktop = DesktopHost.read(context);
    if (desktop != null) {
      return showDialog<void>(
        context:context,
        builder:(_) => Dialog(child:SizedBox(width:434,child:SingleChildScrollView(
          padding:const EdgeInsets.only(top:16),
          child:ChangeNotifierProvider.value(value:c,child:NodeActionsSheet(node:node, desktop:desktop)),
        ))),
      );
    }
    return showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (ctx) => ChangeNotifierProvider.value(
        value: c,
        child: Padding(
          padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(ctx).bottom),
          child: NodeActionsSheet(node: node),
        ),
      ),
    );
  }

  @override
  State<NodeActionsSheet> createState() => _NodeActionsSheetState();
}

class _NodeActionsSheetState extends State<NodeActionsSheet> {
  late final _comment = TextEditingController(text: widget.node.comment);

  @override
  void dispose() {
    _comment.dispose();
    super.dispose();
  }

  // The comment is saved by the PopScope below, whichever way the sheet
  // is closed.
  void _close() => Navigator.of(context).pop();

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final n = widget.node;
    final label = SanFormatter.moveLabel(c.rootFen, n.ply - 1);
    final canPromote = !n.isRoot && !n.isMainline;
    return PopScope(
      onPopInvokedWithResult: (didPop, _) {
        if (didPop && _comment.text.trim() != (n.comment ?? '')) c.setComment(n, _comment.text);
      },
      child: Padding(
        padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Text('$label ${n.san}', style: AppTheme.notation.copyWith(fontSize: 21, fontWeight: FontWeight.w700)),
            const SizedBox(height: 12),
            Wrap(
              spacing: 6,
              runSpacing: 6,
              children: [
                for (final nag in Nag.all)
                  ChoiceChip(
                    key: Key('nag-$nag'),
                    label: Text(
                      Nag.symbol(nag),
                      style: TextStyle(fontWeight: FontWeight.w800, color: AppTheme.nagColor(nag)),
                    ),
                    selected: n.assessment == nag,
                    onSelected: (on) => c.setNag(n, on ? nag : null),
                  ),
              ],
            ),
            const SizedBox(height: 12),
            TextField(
              key: const Key('comment-field'),
              controller: _comment,
              minLines: 1,
              maxLines: 4,
              textCapitalization: TextCapitalization.sentences,
              decoration: const InputDecoration(hintText: 'Комментарий', prefixIcon: Icon(Icons.notes)),
              onSubmitted: (_) => _close(),
            ),
            if (!n.isRoot) ...[
              const SizedBox(height: 8),
              OutlinedButton.icon(
                key: const Key('why-not-node'),
                onPressed: () {
                  final nav = Navigator.of(context);
                  nav.pop();
                  c.whyNotNode(n);
                  if (widget.desktop case final host?) {
                    host.present(DeskTool.search, const SearchScreen());
                  } else {
                    SearchScreen.push(nav, c);
                  }
                },
                icon: const Icon(Icons.help_outline),
                label: const Text('Почему этот ход плохой?'),
              ),
            ],
            const SizedBox(height: 8),
            OverflowBar(
              alignment: MainAxisAlignment.spaceBetween,
              overflowAlignment: OverflowBarAlignment.end,
              children: [
                if (canPromote)
                  TextButton.icon(
                    onPressed: () {
                      c.promote(n);
                      _close();
                    },
                    icon: const Icon(Icons.vertical_align_top, size: 18),
                    label: const Text('Сделать главным'),
                  ),
                TextButton.icon(
                  key: const Key('delete-node'),
                  style: TextButton.styleFrom(foregroundColor: AppTheme.bad),
                  onPressed: () {
                    Navigator.of(context).pop();
                    c.deleteFrom(n);
                  },
                  icon: const Icon(Icons.delete_outline, size: 18),
                  label: const Text('Удалить отсюда'),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}
