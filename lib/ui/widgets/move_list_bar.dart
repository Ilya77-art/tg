import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/line_validator.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';

/// Game navigation: horizontal move list + first/back/forward/last buttons.
class MoveListBar extends StatefulWidget {
  const MoveListBar({super.key});

  @override
  State<MoveListBar> createState() => _MoveListBarState();
}

class _MoveListBarState extends State<MoveListBar> {
  final _scroll = ScrollController();

  @override
  void dispose() {
    _scroll.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final plies = c.plies;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (_scroll.hasClients && c.cursor == plies.length) {
        _scroll.jumpTo(_scroll.position.maxScrollExtent);
      }
    });
    return SizedBox(
      height: 44,
      child: Row(
        children: [
          IconButton(
            tooltip: 'В начало',
            icon: const Icon(Icons.first_page),
            onPressed: c.canBack ? c.toStart : null,
          ),
          IconButton(
            tooltip: 'Назад',
            icon: const Icon(Icons.chevron_left),
            onPressed: c.canBack ? c.back : null,
          ),
          Expanded(
            child: plies.isEmpty
                ? Text(
                    'Сделайте ход на доске или загрузите FEN/PGN',
                    style: Theme.of(context).textTheme.bodySmall?.copyWith(color: Colors.white54),
                    overflow: TextOverflow.ellipsis,
                  )
                : ListView.builder(
                    controller: _scroll,
                    scrollDirection: Axis.horizontal,
                    itemCount: plies.length,
                    itemBuilder: (context, i) {
                      final label = SanFormatter.moveLabel(c.rootFen, i);
                      final showNo = label.endsWith('.') && !label.endsWith('...') || i == 0;
                      final current = i == c.cursor - 1;
                      return InkWell(
                        borderRadius: BorderRadius.circular(6),
                        onTap: () => c.goTo(i + 1),
                        child: Container(
                          alignment: Alignment.center,
                          padding: const EdgeInsets.symmetric(horizontal: 5),
                          margin: const EdgeInsets.symmetric(vertical: 8),
                          decoration: BoxDecoration(
                            color: current ? AppTheme.accent.withValues(alpha: 0.25) : null,
                            borderRadius: BorderRadius.circular(6),
                          ),
                          child: Text(
                            showNo ? '$label ${plies[i].san}' : plies[i].san,
                            style: AppTheme.notation.copyWith(
                              fontWeight: current ? FontWeight.w700 : FontWeight.w400,
                            ),
                          ),
                        ),
                      );
                    },
                  ),
          ),
          IconButton(
            tooltip: 'Вперёд',
            icon: const Icon(Icons.chevron_right),
            onPressed: c.canForward ? c.forward : null,
          ),
          IconButton(
            tooltip: 'В конец',
            icon: const Icon(Icons.last_page),
            onPressed: c.canForward ? c.toEnd : null,
          ),
        ],
      ),
    );
  }
}
