import 'dart:async';

import 'package:dartchess/dartchess.dart' show Move;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/line_validator.dart';
import '../../core/engine/engine_models.dart';
import '../../core/human/practical.dart' show Discovery;
import '../../core/neural/maia.dart';
import '../../core/settings/app_settings.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import '../screens/search_screen.dart';
import 'engine_settings_sheet.dart';
import 'position_header.dart';

/// The engine panel: Stockfish lines of the current position, one row
/// each (evaluation and moves), what people play (Maia) and the pawn
/// structure. A tinted tray of its own, so it never mixes with the game
/// panel under it; the header stays, the rest scrolls inside the place the
/// screen gives. Tap a line to step through it on the board.
///
/// Rows do not jump around while the engine deepens: the order changes at
/// most once every [reorderEvery], and rows slide to their new places. A
/// long press freezes the lines so they can be read; a tap on the pause
/// mark (or another long press) lets them move again.
class EngineLines extends StatefulWidget {
  const EngineLines({super.key, this.docked = false, this.strip=false});
  final bool strip;
  final bool docked;

  static const rowHeight = 46.0;

  /// The tray colour: a light blue, unlike the white game panel.
  static const tray = Color(0xFFE9ECFB);
  static const reorderEvery = Duration(milliseconds: 1200);

  @override
  State<EngineLines> createState() => _EngineLinesState();
}

class _EngineLinesState extends State<EngineLines> {
  /// First moves in display order.
  List<String> _order = const [];
  DateTime _lastReorder = DateTime.fromMillisecondsSinceEpoch(0);
  String? _fen;
  List<ValidatedLine>? _frozen;
  Timer? _settle;

  @override
  void dispose() {
    _settle?.cancel();
    super.dispose();
  }

  List<ValidatedLine> _arrange(List<ValidatedLine> lines, String fen) {
    final byMove = {for (final l in lines) l.uci.first: l};
    final now = DateTime.now();
    if (fen != _fen) {
      // A new position: no history to keep.
      _fen = fen;
      _frozen = null;
      _order = [for (final l in lines) l.uci.first];
      _lastReorder = now;
    } else {
      // Keep known moves where they are; a new move takes the place of one
      // that dropped out, extra ones go to the end.
      final kept = [
        for (final m in _order)
          if (byMove.containsKey(m)) m,
      ];
      final fresh = [
        for (final l in lines)
          if (!kept.contains(l.uci.first)) l.uci.first,
      ];
      final next = <String>[];
      var f = 0;
      for (final m in _order) {
        if (byMove.containsKey(m)) {
          next.add(m);
        } else if (f < fresh.length) {
          next.add(fresh[f++]);
        }
      }
      next.addAll(fresh.skip(f));
      _order = next;
      final engineOrder = [for (final l in lines) l.uci.first];
      final differs = _order.join() != engineOrder.join();
      final since = now.difference(_lastReorder);
      if (differs && since >= EngineLines.reorderEvery) {
        _order = engineOrder;
        _lastReorder = now;
      } else if (differs) {
        // Make sure the final order shows even if no more updates come.
        _settle?.cancel();
        _settle = Timer(EngineLines.reorderEvery - since, () {
          if (mounted) setState(() {});
        });
      }
    }
    return [for (final m in _order) ?byMove[m]];
  }

  void _toggleFreeze(List<ValidatedLine> shown) {
    HapticFeedback.selectionClick();
    setState(() => _frozen = _frozen == null ? shown : null);
  }

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final cfg = context.watch<AppSettings>().engineConfig;
    final on = c.engineOn;
    final live = on ? _arrange(c.engineLines, c.fen) : const <ValidatedLine>[];
    if (_frozen != null && (_frozen!.isEmpty || _frozen!.first.startFen != c.fen)) _frozen = null;
    final lines = on ? (_frozen ?? live) : const <ValidatedLine>[];
    final p = c.progress;
    final cloud = c.cloudDepth;
    final count = lines.length;
    final status = !on
        ? 'Движок выключен'
        : [
            if (count > 0) '$count ${_lines(count)}' else if (c.analysing) 'Stockfish считает' else 'Нет линий',
            if (cloud != null)
              'облако, глубина $cloud'
            else if (p != null)
              // The review's deeper lines may be on screen while the search starts.
              'глубина ${_shownDepth(p.depth, lines)}'
                  '${cfg.depth != null && _shownDepth(p.depth, lines) < cfg.depth! ? '/${cfg.depth}' : ''}'
            else if (lines.isNotEmpty)
              'глубина ${lines.first.depth}',
          ].join(' · ');
    final best = lines.isEmpty ? null : lines.first.score;
    final white = c.fen.split(' ')[1] == 'w';

    Widget icon({
      required String key,
      required String tooltip,
      required IconData icon,
      required VoidCallback? onPressed,
      Color? color,
    }) => IconButton(
      key: Key(key),
      tooltip: tooltip,
      onPressed: onPressed,
      iconSize: 20,
      padding: EdgeInsets.zero,
      constraints: const BoxConstraints.tightFor(width: 34, height: 34),
      style: IconButton.styleFrom(tapTargetSize: MaterialTapTargetSize.shrinkWrap),
      icon: Icon(icon, color: onPressed == null ? null : color),
    );

    final header = Padding(
      padding: const EdgeInsets.fromLTRB(10, 2, 2, 0),
      child: Row(
        children: [
          if (on && c.analysing && _frozen == null)
            const Padding(
              padding: EdgeInsets.only(right: 8),
              child: SizedBox(width: 14, height: 14, child: CircularProgressIndicator(strokeWidth: 2)),
            )
          else
            Padding(
              padding: const EdgeInsets.only(right: 5),
              child: Icon(Icons.memory, size: 16, color: on ? AppTheme.blue : AppTheme.faint),
            ),
          if (on && c.linesFromCache && _frozen == null)
            const Padding(
              padding: EdgeInsets.only(right: 4),
              child: Tooltip(
                message: 'Из кэша позиций: эту позицию Stockfish уже считал',
                child: Icon(Icons.history, key: Key('lines-cached'), size: 16, color: AppTheme.muted),
              ),
            ),
          Expanded(
            child: Text(
              status,
              key: const Key('lines-status'),
              maxLines: 1,
              overflow: TextOverflow.ellipsis,
              style: AppTheme.body(12.5, color: AppTheme.ink, weight: FontWeight.w700),
            ),
          ),
          if (on)
            icon(
              key: _frozen != null ? 'lines-frozen' : 'lines-lock',
              tooltip: _frozen != null ? 'Разморозить линии' : 'Заморозить порядок линий',
              onPressed: lines.isEmpty ? null : () => _toggleFreeze(lines),
              icon: _frozen != null ? Icons.lock : Icons.lock_open_outlined,
              color: _frozen != null ? AppTheme.blue : AppTheme.ink,
            ),
          if (on)
            icon(
              key: 'compare-plans',
              tooltip: 'Сравнить планы',
              onPressed: lines.isEmpty
                  ? null
                  : () {
                      c.comparePlans();
                      SearchScreen.open(context);
                    },
              icon: Icons.account_tree_outlined,
              color: AppTheme.ink,
            ),
          if (on)
            icon(
              key: 'hunt-novelty',
              tooltip: 'Найти новинку',
              onPressed: lines.isEmpty
                  ? null
                  : () {
                      c.huntNovelty();
                      SearchScreen.open(context);
                    },
              icon: Icons.lightbulb_outline,
              color: AppTheme.ink,
            ),
          icon(
            key: 'engine-toggle',
            tooltip: on ? 'Выключить движок' : 'Включить движок',
            onPressed: () => c.setEngineOn(!on),
            icon: Icons.power_settings_new,
            color: on ? AppTheme.blue : AppTheme.faint,
          ),
          icon(
            key: 'engine-settings',
            tooltip: 'Настройки Stockfish',
            onPressed: () => EngineSettingsSheet.show(context),
            icon: Icons.tune,
            color: AppTheme.ink,
          ),
        ],
      ),
    );

    Widget row(int i) => _LineRow(
      line: lines[i],
      best: i == 0,
      lossCp: best == null ? 0 : (white ? 1 : -1) * (best.sortValue - lines[i].score.sortValue),
      selected: c.previewLine?.uci.first == lines[i].uci.first && c.previewLine?.startFen == c.fen,
      onTap: () => c.openPreviewOf(lines[i]),
    );

    final body = Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        if (c.whyNotOffer case final offer?)
          Padding(
            padding: const EdgeInsets.fromLTRB(8, 0, 8, 6),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                ActionChip(
                  key: const Key('why-not-offer'),
                  visualDensity: VisualDensity.compact,
                  backgroundColor: AppTheme.surface,
                  avatar: const Icon(Icons.help_outline, size: 18, color: AppTheme.red),
                  label: Text(
                    'Почему ${SanFormatter.moveLabel(offer.node.parent!.fen, 0)} ${offer.node.san} плохо? '
                    '−${AppTheme.pawns(offer.lossCp)}',
                    style: AppTheme.body(13, weight: FontWeight.w700),
                  ),
                  onPressed: () {
                    c.whyNotNode(offer.node);
                    SearchScreen.open(context);
                  },
                ),
                if (offer.bestSan case final best?)
                  Padding(
                    padding: const EdgeInsets.fromLTRB(4, 2, 4, 0),
                    child: Text(
                      'Лучше было ${SanFormatter.moveLabel(offer.node.parent!.fen, 0)} $best'
                      '${offer.bestSince == null ? '' : ': ${Discovery.text(offer.bestSince!)}'}',
                      key: const Key('why-not-offer-best'),
                      maxLines: 1,
                      overflow: TextOverflow.ellipsis,
                      style: AppTheme.body(12.5, color: AppTheme.muted),
                    ),
                  ),
              ],
            ),
          ),
        if (c.engineError != null)
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 0, 12, 6),
            child: Text(
              c.engineError!,
              style: AppTheme.body(13, color: AppTheme.red, weight: FontWeight.w600),
            ),
          ),
        if (lines.isNotEmpty && widget.strip)
          LayoutBuilder(builder:(_,box){
            final columns=lines.length.clamp(1,3);
            return GestureDetector(onLongPress:()=>_toggleFreeze(lines),
              child:Wrap(runSpacing:2,children:[
                for(final (i,l) in lines.indexed)
                  SizedBox(key:ValueKey(l.uci.first),width:box.maxWidth/columns,
                    height:EngineLines.rowHeight,child:row(i)),
              ]));
          })
        else if (lines.isNotEmpty)
          GestureDetector(
            onLongPress: () => _toggleFreeze(lines),
            child: SizedBox(
              height: lines.length * EngineLines.rowHeight,
              child: Stack(
                children: [
                  for (var i = 0; i < lines.length; i++)
                    AnimatedPositioned(
                      key: ValueKey(lines[i].uci.first),
                      duration: const Duration(milliseconds: 320),
                      curve: Curves.easeOutCubic,
                      top: i * EngineLines.rowHeight,
                      left: 0,
                      right: 0,
                      height: EngineLines.rowHeight,
                      child: row(i),
                    ),
                ],
              ),
            ),
          )
        else if (on && c.analysing)
          const Padding(
            padding: EdgeInsets.symmetric(horizontal: 12, vertical: 10),
            child: LinearProgressIndicator(minHeight: 3),
          ),
        if (c.humanMoves case final human?) HumanMovesRow(human: human, onPlay: (uci) => c.playMove(Move.parse(uci)!)),
        const StructureCard(),
        const SizedBox(height: 4),
      ],
    );

    return Container(
      key: const Key('engine-panel'),
      margin: widget.docked ? EdgeInsets.zero : const EdgeInsets.symmetric(horizontal: 12),
      clipBehavior: Clip.antiAlias,
      decoration: BoxDecoration(color: EngineLines.tray, borderRadius: BorderRadius.circular(16)),
      child: Column(
        mainAxisSize: widget.docked ? MainAxisSize.max : MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          header,
          Flexible(
            child: SingleChildScrollView(key: const Key('content'), child: body),
          ),
        ],
      ),
    );
  }

  static int _shownDepth(int searched, List<ValidatedLine> lines) =>
      lines.isEmpty || lines.first.depth < searched ? searched : lines.first.depth;

  static String _lines(int n) {
    final m10 = n % 10, m100 = n % 100;
    if (m10 == 1 && m100 != 11) return 'линия';
    if (m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14)) return 'линии';
    return 'линий';
  }
}

class _LineRow extends StatelessWidget {
  const _LineRow({
    required this.line,
    required this.best,
    required this.lossCp,
    required this.selected,
    required this.onTap,
  });

  final ValidatedLine line;
  final bool best;
  final int lossCp;
  final bool selected;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    return Padding(
      padding: const EdgeInsets.fromLTRB(6, 0, 6, 5),
      child: Material(
        color: AppTheme.surface,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(12),
          side: selected ? const BorderSide(color: AppTheme.blue, width: 2) : BorderSide.none,
        ),
        clipBehavior: Clip.antiAlias,
        child: InkWell(
          key: Key('line-${line.lineId}'),
          onTap: onTap,
          child: Padding(
            padding: const EdgeInsets.fromLTRB(4, 4, 10, 4),
            child: Row(
              children: [
                EvalBadge(
                  score: line.score,
                  width: 62,
                  fontSize: 13.5,
                  kind: best ? BadgeKind.best : (lossCp <= 120 ? BadgeKind.close : BadgeKind.worse),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: Text(
                    line.formatted(maxPlies: 12),
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: AppTheme.notation.copyWith(fontSize: 15),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

enum BadgeKind { best, close, worse }

/// Evaluation pill: blue for the best line, peach for a close second,
/// grey for worse moves.
class EvalBadge extends StatelessWidget {
  const EvalBadge({super.key, required this.score, this.kind = BadgeKind.best, this.width = 84, this.fontSize = 17});

  final EngineScore score;
  final BadgeKind kind;
  final double width;
  final double fontSize;

  @override
  Widget build(BuildContext context) {
    final (bg, fg) = switch (kind) {
      BadgeKind.best => (AppTheme.blue, Colors.white),
      BadgeKind.close => (AppTheme.peach, AppTheme.ink),
      BadgeKind.worse => (AppTheme.grey, AppTheme.ink),
    };
    return Container(
      width: width,
      height: double.infinity,
      alignment: Alignment.center,
      padding: const EdgeInsets.symmetric(horizontal: 6),
      decoration: BoxDecoration(color: bg, borderRadius: BorderRadius.circular(width < 70 ? 9 : 12)),
      child: FittedBox(
        fit: BoxFit.scaleDown,
        child: Text(AppTheme.eval(score), style: AppTheme.big(fontSize, color: fg)),
      ),
    );
  }
}

/// Win / draw / loss chances as a three-part bar (White, draw, Black).
class WdlBar extends StatelessWidget {
  const WdlBar({super.key, required this.wdl, this.width = 120, this.height = 6});

  final Wdl wdl;
  final double width;
  final double height;

  @override
  Widget build(BuildContext context) {
    final (w, d, l) = wdl.percent;
    return ClipRRect(
      borderRadius: BorderRadius.circular(height / 2),
      child: SizedBox(
        width: width,
        height: height,
        child: Row(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            if (w > 0)
              Expanded(
                flex: w,
                child: const ColoredBox(color: Color(0xFFFFFFFF)),
              ),
            if (d > 0)
              Expanded(
                flex: d,
                child: const ColoredBox(color: AppTheme.grey),
              ),
            if (l > 0)
              Expanded(
                flex: l,
                child: const ColoredBox(color: AppTheme.ink),
              ),
          ],
        ),
      ),
    );
  }
}

/// «Люди ~1500: e4 66 % · d4 21 % · e3 3 %» — what the Maia network says
/// people of the chosen rating play here. A tap plays the move.
class HumanMovesRow extends StatelessWidget {
  const HumanMovesRow({super.key, required this.human, required this.onPlay, this.count = 3});

  final HumanMoves human;
  final void Function(String uci) onPlay;
  final int count;

  @override
  Widget build(BuildContext context) {
    final shown = human.moves.take(count).toList();
    return Padding(
      key: const Key('human-moves'),
      padding: const EdgeInsets.fromLTRB(10, 2, 10, 6),
      child: Wrap(
        crossAxisAlignment: WrapCrossAlignment.center,
        spacing: 6,
        runSpacing: 4,
        children: [
          Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Icon(Icons.people_alt_outlined, size: 16, color: AppTheme.muted),
              const SizedBox(width: 4),
              Text(
                'Люди ~${human.level.rating}:',
                style: AppTheme.body(12.5, color: AppTheme.muted, weight: FontWeight.w700),
              ),
            ],
          ),
          for (final (i, m) in shown.indexed)
            InkWell(
              key: Key('human-move-$i'),
              borderRadius: BorderRadius.circular(8),
              onTap: () => onPlay(m.$1),
              child: Container(
                padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                decoration: BoxDecoration(
                  color: i == 0 ? AppTheme.peach : AppTheme.surface,
                  borderRadius: BorderRadius.circular(8),
                ),
                child: Text('${m.$2} ${humanPercent(m.$3)}', style: AppTheme.body(13, weight: FontWeight.w700)),
              ),
            ),
        ],
      ),
    );
  }
}
