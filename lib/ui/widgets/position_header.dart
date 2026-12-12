import 'package:dartchess/dartchess.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/engine/engine_models.dart';
import '../../core/features/pawn_structures.dart';
import '../../core/lichess/lichess_services.dart';
import '../../core/settings/app_settings.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';

/// What the position is about, above the board: the opening (or the game),
/// the material, the chances of White, a draw and Black (or the exact
/// tablebase verdict) and where the evaluation comes from. Nothing here is
/// a button except the menu.
class PositionHeader extends StatelessWidget {
  const PositionHeader({super.key, this.compact = false, this.onMenu});

  /// Smaller tiles for short screens.
  final bool compact;
  final VoidCallback? onMenu;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final board = Setup.parseFen(c.fen).board;
    final tb = c.tablebase;
    final opening = c.opening;
    final label = c.gameLabel;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 0, 2, 0),
          child: Row(
            children: [
              // The opening first; the material goes under it when both
              // do not fit on one line.
              Expanded(
                child: Wrap(
                  alignment: WrapAlignment.spaceBetween,
                  crossAxisAlignment: WrapCrossAlignment.center,
                  spacing: 10,
                  children: [
                    _Title(eco: opening?.eco, name: opening?.title ?? label ?? _fallback(c), compact: compact),
                    Text(
                      materialText(board),
                      key: const Key('material'),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: AppTheme.body(compact ? 12 : 13, color: AppTheme.muted, weight: FontWeight.w600),
                    ),
                  ],
                ),
              ),
              if (onMenu != null)
                IconButton(
                  key: const Key('menu'),
                  tooltip: 'Меню',
                  visualDensity: VisualDensity.compact,
                  iconSize: 22,
                  onPressed: onMenu,
                  icon: const Icon(Icons.more_vert),
                ),
            ],
          ),
        ),
        if (opening != null && label != null)
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 0, 16, 2),
            child: Text(
              label,
              key: const Key('game-label'),
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: AppTheme.body(12.5, color: AppTheme.muted),
            ),
          ),
        Padding(
          padding: const EdgeInsets.symmetric(horizontal: 12),
          child: tb != null && c.gameOver == null
              ? _TablebaseCard(verdict: tb, compact: compact)
              : ChancesRow(compact: compact),
        ),
        Padding(
          padding: const EdgeInsets.fromLTRB(16, 3, 16, 4),
          child: Text(
            _source(c, context.watch<AppSettings>()),
            key: const Key('eval-source'),
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
            style: AppTheme.body(compact ? 11.5 : 12, color: AppTheme.muted, weight: FontWeight.w600, height: 1.2),
          ),
        ),
      ],
    );
  }

  static String _fallback(AnalysisController c) => c.hasMoves ? 'Своя позиция' : 'Начальная позиция';

  /// «облако lichess, глубина 40 · Stockfish остановлен», «Stockfish · глубина 14/18»,
  /// «Stockfish · глубина 22 · из кэша»…
  static String _source(AnalysisController c, AppSettings settings) {
    if (c.gameOver case final over?) return over.text;
    if (c.tablebase != null) return 'таблицы эндшпиля lichess · точный результат';
    if (!c.engineOn) return 'Stockfish выключен';
    final cloud = c.cloudDepth;
    if (cloud != null) return 'облако lichess, глубина $cloud · Stockfish остановлен';
    final p = c.progress;
    final target = settings.engineConfig.depth;
    final name = c.engine.engineName?.split(' ').take(2).join(' ') ?? 'Stockfish';
    // A remembered search: the Zobrist cache, maybe deeper than asked.
    final cached = c.linesFromCache ? ' · из кэша' : '';
    if (p != null) {
      // The review's deeper lines may be on screen while the search starts.
      final shown = c.engineLines.isNotEmpty && c.engineLines.first.depth > p.depth
          ? c.engineLines.first.depth
          : p.depth;
      return '$name · глубина $shown${target != null && shown < target ? '/$target' : ''}$cached';
    }
    final lines = c.engineLines;
    if (lines.isNotEmpty) return '$name · глубина ${lines.first.depth}$cached';
    return c.analysing ? '$name считает…' : name;
  }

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

class _Title extends StatelessWidget {
  const _Title({required this.eco, required this.name, required this.compact});
  final String? eco;
  final String name;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final size = compact ? 14.0 : 15.5;
    return Text.rich(
      key: const Key('opening'),
      TextSpan(
        children: [
          if (eco != null)
            TextSpan(
              text: '$eco ',
              style: AppTheme.big(size, color: AppTheme.blue),
            ),
          TextSpan(text: name, style: AppTheme.big(size)),
        ],
      ),
      maxLines: 1,
      overflow: TextOverflow.ellipsis,
    );
  }
}

/// The chances of White, a draw and Black for the position on the board:
/// above the board and at the top of the search screen. With the engine on
/// they are always there: the previous position's, dimmed, until the new one
/// has lines; the result itself once the game is over.
class ChancesRow extends StatelessWidget {
  const ChancesRow({super.key, this.compact = false});
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    return AnimatedOpacity(
      opacity: c.chancesHeld ? 0.55 : 1,
      duration: const Duration(milliseconds: 150),
      child: _Chances(wdl: c.shownWdl, compact: compact),
    );
  }
}

/// Three slim tiles across the width: White, draw, Black.
class _Chances extends StatelessWidget {
  const _Chances({required this.wdl, required this.compact});
  final Wdl? wdl;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final p = wdl?.percent;
    String v(int? x) => x == null ? '—' : '$x %';
    return Row(
      key: const Key('chances'),
      children: [
        Expanded(
          child: _Tile(label: 'Белые', value: v(p?.$1), kind: _TileKind.white, compact: compact),
        ),
        const SizedBox(width: 6),
        Expanded(
          child: _Tile(label: 'Ничья', value: v(p?.$2), kind: _TileKind.draw, compact: compact),
        ),
        const SizedBox(width: 6),
        Expanded(
          child: _Tile(label: 'Чёрные', value: v(p?.$3), kind: _TileKind.black, compact: compact),
        ),
      ],
    );
  }
}

enum _TileKind { white, draw, black }

/// «Белые 48 %» on one line.
class _Tile extends StatelessWidget {
  const _Tile({required this.label, required this.value, required this.kind, required this.compact});
  final String label;
  final String value;
  final _TileKind kind;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final (bg, fg, sub, border) = switch (kind) {
      _TileKind.white => (
        AppTheme.surface,
        AppTheme.ink,
        AppTheme.muted,
        const BorderSide(color: AppTheme.ink, width: 1.5),
      ),
      _TileKind.draw => (AppTheme.grey, AppTheme.ink, AppTheme.muted, BorderSide.none),
      _TileKind.black => (AppTheme.ink, Colors.white, const Color(0xFFB9BCC6), BorderSide.none),
    };
    return Container(
      height: compact ? 28 : 32,
      padding: const EdgeInsets.symmetric(horizontal: 8),
      alignment: Alignment.center,
      decoration: BoxDecoration(
        color: bg,
        borderRadius: BorderRadius.circular(10),
        border: Border.fromBorderSide(border),
      ),
      child: FittedBox(
        fit: BoxFit.scaleDown,
        child: Text.rich(
          TextSpan(
            children: [
              TextSpan(
                text: '$label  ',
                style: AppTheme.body(compact ? 11.5 : 12, color: sub, weight: FontWeight.w600, height: 1),
              ),
              TextSpan(
                text: value,
                style: AppTheme.big(compact ? 13 : 14.5, color: fg),
              ),
            ],
          ),
          maxLines: 1,
        ),
      ),
    );
  }
}

class _TablebaseCard extends StatelessWidget {
  const _TablebaseCard({required this.verdict, required this.compact});
  final TablebaseVerdict verdict;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final fortress = verdict.fortress();
    final dark = verdict.whiteWins == false;
    return Container(
      key: const Key('tablebase'),
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
      decoration: BoxDecoration(
        color: dark ? AppTheme.ink : AppTheme.surface,
        borderRadius: BorderRadius.circular(10),
        border: dark ? null : const Border.fromBorderSide(BorderSide(color: AppTheme.ink, width: 1.5)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            verdict.describe(),
            maxLines: 2,
            overflow: TextOverflow.ellipsis,
            style: AppTheme.big(compact ? 13 : 14, color: dark ? Colors.white : AppTheme.ink),
          ),
          if (fortress != null)
            Padding(
              padding: const EdgeInsets.only(top: 2),
              child: Text(
                fortress,
                key: const Key('fortress'),
                maxLines: 2,
                overflow: TextOverflow.ellipsis,
                style: AppTheme.body(
                  13,
                  color: dark ? const Color(0xFF9DA8FF) : AppTheme.blue,
                  weight: FontWeight.w700,
                ),
              ),
            ),
        ],
      ),
    );
  }
}

/// The typical pawn structure and the plan of the side to move.
class StructureCard extends StatelessWidget {
  const StructureCard({super.key});

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final PawnStructure? s = c.pawnStructure;
    if (s == null) return const SizedBox.shrink();
    final white = Setup.parseFen(c.fen).turn == Side.white;
    return Container(
      key: const Key('structure'),
      margin: const EdgeInsets.fromLTRB(6, 2, 6, 2),
      padding: const EdgeInsets.fromLTRB(12, 8, 12, 10),
      decoration: BoxDecoration(color: AppTheme.surface, borderRadius: BorderRadius.circular(12)),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text('СТРУКТУРА', style: AppTheme.overline.copyWith(fontSize: 11.5)),
          const SizedBox(height: 2),
          Text(s.name, style: AppTheme.body(15, weight: FontWeight.w800)),
          const SizedBox(height: 2),
          Text.rich(
            TextSpan(
              children: [
                TextSpan(
                  text: '${white ? 'Белым' : 'Чёрным'}: ',
                  style: const TextStyle(fontWeight: FontWeight.w800),
                ),
                TextSpan(text: white ? s.whitePlan : s.blackPlan),
              ],
            ),
            style: AppTheme.body(13.5, color: AppTheme.muted),
          ),
        ],
      ),
    );
  }
}
