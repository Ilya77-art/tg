import 'dart:math' as math;

import 'package:dartchess/dartchess.dart';
import 'package:flutter/gestures.dart' show TapGestureRecognizer;
import 'package:material_ui/material_ui.dart';

import '../../core/cancel_token.dart';
import '../../core/chess/line_validator.dart';
import '../../core/features/board_ideas.dart';
import '../../core/features/motifs.dart';
import '../../core/features/position_themes.dart';
import '../../core/features/position_delta.dart';
import '../../core/matching/query_intents.dart';
import '../../core/search/move_facts.dart';
import '../../core/search/why_not.dart';
import '../../state/analysis_controller.dart';
import '../../state/study_log.dart';
import '../theme.dart';
import 'board_view.dart';

/// Bind references to the position of the explanation, never to the last
/// position visited by the user after that explanation was written.
class ChessText extends StatefulWidget {
  const ChessText(this.text, this.c, {super.key, required this.style, this.fen, this.line, this.notation = false});
  final String text;
  final TextStyle style;
  final AnalysisController c;
  final String? fen;
  final bool notation;
  final ValidatedLine? line;

  static final _terms = {
    ...Intents.labels.values,
    ...BoardIdeas.labels.values,
    ...Motifs.labels.values,
    ...PositionThemes.labels.values,
  }.where((s) => s.length >= 3).toList()..sort((a, b) => b.length.compareTo(a.length));
  static final tokens = RegExp(
    r'(?<![а-яёa-z0-9])(?:[a-h][1-8][a-h][1-8][qrbn]?|[KQRBNФЛСК]?[a-h1-8]?x?[a-h][1-8](?:=[QRBN])?[+#]?|O-O(?:-O)?[+#]?|'
    r'слаб[а-я]*\s+(?:пол[ея]\s+)?[a-h][1-8]|'
    '${_terms.map(RegExp.escape).join("|")}|'
    r'(?:конь|коня|коню|конём|кони|коней|конем|ладь[а-яё]+|слон[а-яё]*|ферз[а-яё]+|корол[а-яё]+|пеш[еак][а-яё]*|связк[а-я]*|вилк[а-я]*|форпост[а-я]*|шах[а-я]*|проходн[а-я]*|рокировк[а-я]*|размен[а-я]*|блокад[а-я]*|темп[а-я]*|центр[а-я]*|диагонал[а-я]*|атак[а-я]*|защит[а-я]*|инициатив[а-я]*|прорыв[а-я]*|жертв[а-я]*|оппозиц[а-я]*|цугцванг[а-я]*|эндшпил[а-я]*|дебют[а-я]*|миттельшпил[а-я]*))(?![а-яёa-z0-9])',
    caseSensitive: false,
  );

  @override
  State<ChessText> createState() => _ChessTextState();
}

class _ChessTextState extends State<ChessText> {
  final taps = <TapGestureRecognizer>[];
  void _clear() {
    for (final t in taps) {
      t.dispose();
    }
    taps.clear();
  }

  @override
  void dispose() {
    _clear();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    _clear();
    final spans = <InlineSpan>[];
    final text = widget.text;
    var at = 0, ply = 0;
    for (final m in ChessText.tokens.allMatches(text)) {
      final token = m[0]!;
      if (m.start > at) spans.add(TextSpan(text: text.substring(at, m.start)));
      final line = widget.line;
      var fen = widget.fen ?? line?.startFen ?? widget.c.fen;
      if (line != null && (widget.notation || token.length > 2)) {
        final i = line.san.indexOf(token, ply);
        if (i > 0) fen = line.fens[i - 1];
        if (widget.notation && i >= 0) ply = i + 1;
      }
      final tap = TapGestureRecognizer()
        ..onTap = () {
          inspectChess(context, widget.c, fen, token);
        };
      taps.add(tap);
      spans.add(
        TextSpan(
          text: token,
          recognizer: tap,
          style: const TextStyle(
            color: AppTheme.blue,
            decoration: TextDecoration.underline,
            decorationStyle: TextDecorationStyle.dotted,
          ),
        ),
      );
      at = m.end;
    }
    if (at == 0) return Text(text, style: widget.style);
    if (at < text.length) spans.add(TextSpan(text: text.substring(at)));
    return Text.rich(TextSpan(children: spans), style: widget.style);
  }
}

const _roles = {
  Role.knight: 'конь',
  Role.rook: 'ладья',
  Role.bishop: 'слон',
  Role.queen: 'ферзь',
  Role.pawn: 'пешка',
  Role.king: 'король',
};

Future<void> inspectChess(BuildContext context, AnalysisController c, String fen, String token) async {
  final pos = Chess.fromSetup(Setup.parseFen(fen));
  final b = pos.board;
  final lower = token.toLowerCase();
  final role = _roles.keys.where((r) => lower.startsWith(_roles[r]!.substring(0, 3))).firstOrNull;
  final legal = MoveFactsAnalyzer.all(pos);
  final move = legal.where((m) => m.san == token || m.uci == token).firstOrNull;
  final sq = RegExp('[a-h][1-8]').allMatches(lower).lastOrNull;
  final target = move?.to ?? (sq == null ? null : Square.parse(sq[0]!));
  String pieces(Iterable<Square> list) =>
      list.isEmpty ? 'нет' : list.map((s) => '${_roles[b.roleAt(s)]} ${s.name}').join(', ');
  final intents = QueryIntentParser.parse(token);
  final ids = {
    for (final i in intents) i.id,
    for (final labels in [Motifs.labels, PositionThemes.labels, BoardIdeas.labels])
      for (final item in labels.entries)
        if (item.value.toLowerCase() == lower) item.key,
  };
  final candidates = legal.where((m) {
    if (move != null && token.length > 2) return m == move;
    if (target != null) return m.to == target;
    if (role != null) return m.role == role;
    return m.motifs.any(ids.contains) ||
        m.ideas.any(ids.contains) ||
        m.themes.any(ids.contains) ||
        m.describe().toLowerCase().contains(lower.substring(0, math.min(4, lower.length)));
  }).toList();
  final owner = target == null ? pos.turn : b.sideAt(target) ?? pos.turn;
  final guards = target == null ? <Square>[] : b.attacksTo(target, owner).squares.toList();
  final attackers = target == null ? <Square>[] : b.attacksTo(target, owner.opposite).squares.toList();
  final marks = [
    if (target != null) KeySquare(target, 'hole', white: owner == Side.white),
    if (role != null)
      for (final s in b.piecesOf(Side.white, role).squares.followedBy(b.piecesOf(Side.black, role).squares))
        KeySquare(s, 'outpost', white: b.sideAt(s) == Side.white),
  ];
  final cancel = CancelToken();
  String? answer;
  bool running = false;
  MoveFacts? picked;
  try {
    await showDialog<void>(
      context: context,
      builder: (ctx) => StatefulBuilder(
        builder: (ctx, refresh) {
          final size = math.min(330.0, MediaQuery.sizeOf(ctx).width - 92);
          return AlertDialog(
            insetPadding: const EdgeInsets.all(12),
            title: Text(token, style: AppTheme.big(18)),
            content: SizedBox(
              width: 390,
              child: SingleChildScrollView(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    Center(
                      child: MiniBoard(
                        size: size,
                        fen: fen,
                        flipped: c.flipped,
                        keySquares: marks,
                        arrow: picked?.uci,
                        arrows: target == null
                            ? const []
                            : [
                                for (final s in [...guards, ...attackers]) '${s.name}${target.name}',
                              ],
                      ),
                    ),
                    const SizedBox(height: 8),
                    Text(
                      pos.turn == Side.white ? 'Ход белых' : 'Ход чёрных',
                      style: AppTheme.body(14, weight: FontWeight.w800),
                    ),
                    if (target != null) ...[
                      Text('${target.name} · ${_roles[b.roleAt(target)] ?? "свободно"}'),
                      Text('Атакуют (${owner == Side.white ? "чёрные" : "белые"}) · ${pieces(attackers)}'),
                      Text('Защищают (${owner == Side.white ? "белые" : "чёрные"}) · ${pieces(guards)}'),
                      const Text('Контроль поля учитывает и связанные фигуры.'),
                    ] else if (role != null) ...[
                      Text('Белые · ${pieces(b.piecesOf(Side.white, role).squares)}'),
                      Text('Чёрные · ${pieces(b.piecesOf(Side.black, role).squares)}'),
                    ] else if (intents.isNotEmpty)
                      Text(QueryIntent.describe(intents)),
                    const Divider(),
                    if (candidates.isEmpty)
                      Text(
                        target == null
                            ? 'Прямого примера в один ход не найдено.'
                            : 'Сейчас нет легального хода на ${target.name}.',
                      )
                    else ...[
                      Text(target == null ? 'Проверить последствия' : 'Как занять поле'),
                      Wrap(
                        spacing: 6,
                        children: [
                          for (final m in candidates)
                            ActionChip(
                              label: Text(m.san),
                              onPressed: running
                                  ? null
                                  : () async {
                                      refresh(() {
                                        running = true;
                                        picked = m;
                                        answer = m.describe();
                                      });
                                      try {
                                        final result = await c.inStrategy(
                                          cancel,
                                          (lab) => WhyNotService(
                                            analyse: lab.analyse,
                                            config: lab.config,
                                          ).explain(fen, m.uci, cancel: cancel, measureReply: false),
                                        );
                                        if (!ctx.mounted || cancel.isCancelled) return;
                                        answer = [
                                          result.headline,
                                          result.line.formatted(maxPlies: c.journal.detail.plies),
                                          if (c.journal.detail != Detail.brief)
                                            for (final r in result.reasons) r.text,
                                          if (c.journal.detail == Detail.expert)
                                            'Лучшее · ${result.best.formatted()} · ${result.best.score.format()}',
                                        ].join('\n');
                                        if (fen == c.fen)
                                          c.remember(
                                            'Проверка · ${m.san}',
                                            answer: answer!,
                                            lines: [result.line, result.best],
                                          );
                                      } catch (_) {
                                        answer =
                                            'Не удалось завершить проверку. Дождитесь окончания другого расчёта.';
                                      }
                                      if (ctx.mounted) refresh(() => running = false);
                                    },
                            ),
                        ],
                      ),
                    ],
                    if (running) const LinearProgressIndicator(),
                    if (answer != null) Text(answer!),
                  ],
                ),
              ),
            ),
            actions: [TextButton(onPressed: () => Navigator.pop(ctx), child: const Text('Закрыть'))],
          );
        },
      ),
    );
  } finally {
    cancel.cancel();
  }
}

class LineExplanation extends StatelessWidget {
  const LineExplanation(this.c, this.line, this.reason, {super.key});
  final AnalysisController c;
  final ValidatedLine line;
  final String reason;
  @override
  Widget build(BuildContext context) {
    final level = c.journal.detail;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        ChessText(
          line.formatted(maxPlies: level.plies),
          c,
          line: line,
          notation: true,
          style: AppTheme.notation.copyWith(fontSize: 16),
        ),
        if (level != Detail.brief) ChessText(reason, c, line: line, style: AppTheme.body(15)),
        if (level == Detail.expert) ...[
          Text(
            'Оценка за белых · ${line.score.format()} · глубина ${line.depth}',
            style: AppTheme.body(13, weight: FontWeight.w800),
          ),
          for (final alt
              in c.engineLines
                  .where((l) => l.startFen == line.startFen && !l.isEmpty && l.uci.first != line.uci.first)
                  .take(2))
            ChessText(
              '${alt.score.format()} · ${alt.formatted(maxPlies: 8)}',
              c,
              line: alt,
              notation: true,
              style: AppTheme.body(13),
            ),
        ],
      ],
    );
  }
}
