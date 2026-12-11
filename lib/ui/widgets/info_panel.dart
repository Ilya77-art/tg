import 'package:dartchess/dartchess.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/engine/engine_models.dart';
import '../../core/features/pawn_structures.dart';
import '../../core/lichess/lichess_services.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import 'engine_lines.dart';

/// What the position is about, above the board: the opening or the game,
/// the chances (or the exact tablebase verdict), the pawn structure with its
/// plans and the material. Nothing here is a button: pulling it down opens
/// the search, like pulling the board.
class InfoPanel extends StatelessWidget {
  const InfoPanel({super.key, required this.height, required this.onPullDown});

  final double height;
  final VoidCallback onPullDown;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final setup = Setup.parseFen(c.fen);
    final board = setup.board;
    final whiteToMove = setup.turn == Side.white;
    final tb = c.tablebase;
    final wdl = c.previewLine?.wdl ?? (c.engineOn ? c.wdl : null);
    final structure = c.pawnStructure;
    final opening = c.opening;
    final label = c.gameLabel;
    final material = materialText(board);

    final rows = <(double, Widget)>[
      if (opening != null)
        (28, _Opening(eco: opening.eco, name: opening.name))
      else if (label != null)
        (28, _Line(key: const Key('opening'), text: label, style: _title))
      else
        (28, _Line(key: const Key('opening'), text: c.hasMoves ? 'Своя позиция' : 'Начальная позиция', style: _title)),
      if (opening != null && label != null) (22, _Line(text: label, style: _muted)),
      if (tb != null) ...[
        (24, _Tablebase(verdict: tb)),
        if (tb.fortress() case final f?) (22, _Line(key: const Key('fortress'), text: f, style: _goodStyle)),
      ] else if (wdl != null)
        (40, _Chances(wdl: wdl, cloudDepth: c.cloudDepth)),
      if (structure != null) (46, _Structure(structure: structure, whiteToMove: whiteToMove)),
      (22, _Line(key: const Key('material'), text: material, style: _muted)),
      if (!c.settings.searchTried)
        (22, const _Line(key: Key('pull-hint'), text: '↓  потяните доску вниз — поиск идеи по описанию', style: _hint)),
    ];

    final shown = <Widget>[];
    var used = 12.0;
    for (final (h, w) in rows) {
      if (used + h > height) continue;
      used += h;
      shown.add(w);
    }
    return GestureDetector(
      key: const Key('info-panel'),
      behavior: HitTestBehavior.opaque,
      onVerticalDragEnd: (d) {
        if ((d.primaryVelocity ?? 0) > 150) onPullDown();
      },
      child: SizedBox(
        height: height,
        child: ClipRect(
          child: Padding(
            padding: const EdgeInsets.fromLTRB(14, 6, 14, 6),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              mainAxisAlignment: MainAxisAlignment.end,
              children: shown,
            ),
          ),
        ),
      ),
    );
  }

  static const _title = TextStyle(fontSize: 18, fontWeight: FontWeight.w600, color: Colors.white);
  static const _muted = TextStyle(fontSize: 15, color: Colors.white60);
  static const _hint = TextStyle(fontSize: 14.5, color: Colors.white38, fontStyle: FontStyle.italic);
  static const _goodStyle = TextStyle(fontSize: 15, color: AppTheme.good, fontWeight: FontWeight.w600);

  /// «Материал равный», «Белые +2: ♖ против ♘»…
  static String materialText(Board board) {
    const roles = [Role.queen, Role.rook, Role.bishop, Role.knight, Role.pawn];
    const glyph = {Role.queen: '♕', Role.rook: '♖', Role.bishop: '♗', Role.knight: '♘', Role.pawn: '♙'};
    const value = {Role.queen: 9, Role.rook: 5, Role.bishop: 3, Role.knight: 3, Role.pawn: 1};
    final whiteExtra = StringBuffer(), blackExtra = StringBuffer();
    var balance = 0;
    for (final r in roles) {
      final d = board.piecesOf(Side.white, r).size - board.piecesOf(Side.black, r).size;
      balance += d * value[r]!;
      if (d > 0) whiteExtra.write(glyph[r]! * d);
      if (d < 0) blackExtra.write(glyph[r]! * -d);
    }
    if (whiteExtra.isEmpty && blackExtra.isEmpty) return 'Материал равный';
    final lead = balance > 0
        ? 'Белые +$balance'
        : balance < 0
            ? 'Чёрные +${-balance}'
            : 'Материал равный по счёту';
    final (more, less) = balance >= 0 ? (whiteExtra, blackExtra) : (blackExtra, whiteExtra);
    final what = less.isEmpty ? 'лишние $more' : '$more против $less';
    return '$lead: $what';
  }
}

class _Line extends StatelessWidget {
  const _Line({super.key, required this.text, required this.style});
  final String text;
  final TextStyle style;

  @override
  Widget build(BuildContext context) =>
      Text(text, maxLines: 1, overflow: TextOverflow.ellipsis, style: style);
}

class _Opening extends StatelessWidget {
  const _Opening({required this.eco, required this.name});
  final String eco;
  final String name;

  @override
  Widget build(BuildContext context) {
    return Row(
      key: const Key('opening'),
      children: [
        Text(eco, style: const TextStyle(fontSize: 17, fontWeight: FontWeight.w800, color: AppTheme.accent)),
        const SizedBox(width: 8),
        Expanded(
          child: Text(
            name,
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: const TextStyle(fontSize: 18, fontWeight: FontWeight.w600, color: Colors.white),
          ),
        ),
      ],
    );
  }
}

class _Chances extends StatelessWidget {
  const _Chances({required this.wdl, this.cloudDepth});
  final Wdl wdl;
  final int? cloudDepth;

  @override
  Widget build(BuildContext context) {
    final (w, d, l) = wdl.percent;
    return Padding(
      key: const Key('chances'),
      padding: const EdgeInsets.only(top: 4, bottom: 4),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          LayoutBuilder(builder: (context, box) => WdlBar(wdl: wdl, width: box.maxWidth, height: 8)),
          const SizedBox(height: 4),
          Row(
            children: [
              Text('Белые $w%', style: const TextStyle(fontSize: 15, color: Colors.white, fontWeight: FontWeight.w600)),
              Expanded(
                child: Text(
                  'ничья $d%${cloudDepth != null ? ' · облако, глубина $cloudDepth' : ''}',
                  textAlign: TextAlign.center,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: const TextStyle(fontSize: 15, color: Colors.white60),
                ),
              ),
              Text('чёрные $l%', style: const TextStyle(fontSize: 15, color: Colors.white70, fontWeight: FontWeight.w600)),
            ],
          ),
        ],
      ),
    );
  }
}

class _Tablebase extends StatelessWidget {
  const _Tablebase({required this.verdict});
  final TablebaseVerdict verdict;

  @override
  Widget build(BuildContext context) {
    final color = switch (verdict.whiteWins) {
      true => Colors.white,
      false => AppTheme.info,
      null => Colors.white70,
    };
    return Row(
      key: const Key('tablebase'),
      children: [
        const Icon(Icons.table_chart_outlined, size: 20, color: AppTheme.good),
        const SizedBox(width: 8),
        Expanded(
          child: Text(
            'Таблицы: ${verdict.describe()}',
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: TextStyle(fontSize: 16, color: color, fontWeight: FontWeight.w600),
          ),
        ),
      ],
    );
  }
}

class _Structure extends StatelessWidget {
  const _Structure({required this.structure, required this.whiteToMove});
  final PawnStructure structure;
  final bool whiteToMove;

  @override
  Widget build(BuildContext context) {
    final plan = whiteToMove ? structure.whitePlan : structure.blackPlan;
    return Padding(
      key: const Key('structure'),
      padding: const EdgeInsets.only(top: 2),
      child: Text.rich(
        TextSpan(children: [
          TextSpan(
            text: '${structure.name}. ',
            style: const TextStyle(fontWeight: FontWeight.w700, color: AppTheme.accent),
          ),
          TextSpan(text: '${whiteToMove ? 'Белым' : 'Чёрным'}: $plan'),
        ]),
        maxLines: 2,
        overflow: TextOverflow.ellipsis,
        style: const TextStyle(fontSize: 15, color: Colors.white70, height: 1.25),
      ),
    );
  }
}
