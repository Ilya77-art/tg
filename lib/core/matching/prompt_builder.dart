import 'dart:convert';

import '../features/position_features.dart';
import 'feature_narrator.dart';

class BuiltPrompt {
  const BuiltPrompt(this.system, this.user);
  final String system;
  final String user;
}

/// Builds the prompts for scenario ranking and detailed explanations.
///
/// The model never sees raw engine output: it only gets the validated SAN
/// and the deterministic features, and is told to ground every statement in
/// them. Keys stay in English (stable for small models), prose is Russian.
abstract final class PromptBuilder {
  static const _glossary = '''
Словарь признаков (tags):
pawn_sacrifice/exchange_sacrifice/piece_sacrifice/queen_sacrifice — жертва стороны, которая ходит; temporary_sacrifice — материал потом возвращается; opponent_sacrifice — жертвует соперник;
king_attack — атака на короля соперника; pawn_storm — пешечный штурм; enemy_king_in_center — король соперника в центре; own_king_exposed — свой король ослаблен; castles — рокировка в варианте;
queens_traded — размен ферзей; queens_kept — ферзи остаются; simplification — 2+ размена; endgame — к концу варианта эндшпиль;
center_opened — вскрытие центра; file_opened/open_X_file — вскрывается вертикаль X; passed_pawn_created — появилась проходная; isolated_pawn/doubled_pawns — слабости;
extra_pawn — лишняя пешка у стороны, которая ходит; material_advantage/material_deficit — перевес/недостаток материала;
quiet — спокойная игра без тактики; sharp — острая тактическая игра; pin/fork/checks/forced_exchanges/promotion/mate — тактические мотивы;
outpost — конь/слон на форпосте; weak_squares — у соперника появились слабые поля; enemy_bad_bishop/bad_bishop — плохой слон у соперника/у себя; opposite_bishops — разноцветные слоны;
minority_attack — атака меньшинства; king_walk — поход короля в эндшпиле; prophylaxis — профилактический ход, снимающий угрозу; perpetual — вечный шах; fortress — защита без материала;
winning/equal/worse — оценка для стороны, которая ходит; best_line — лучший вариант движка.
eval/eval_cp — оценка Stockfish с точки зрения белых (+ лучше белым); loss_cp/eval_loss_vs_best_cp — насколько вариант хуже лучшего.''';

  static String systemRanking({required bool compact}) => '''
Ты — шахматный тренер-аналитик в приложении в стиле ChessBase. Тебе дают запрос пользователя на естественном языке и список вариантов Stockfish с признаками, которые посчитал детерминированный код.

Правила:
1. Используй ТОЛЬКО переданные данные. Не придумывай ходы, не считай варианты сам, не меняй оценки. Ходы цитируй ровно так, как в поле "moves".
2. line_id бери только из списка вариантов.
3. relevance_score (0–100) — насколько вариант соответствует запросу пользователя: 90+ точное совпадение по всем пунктам запроса, 60–89 совпадает основная идея, 30–59 частично, ниже 30 не включай.
4. Учитывай оценку: если вариант заметно хуже лучшего (loss_cp > 150), снижай балл и упомяни риск.
5. Для «или» достаточно одного мотива, для «и» проверь оба. Не включай варианты, нарушающие явный запрет. «Без ферзей» означает убрать ферзей, «без размена ферзей» — сохранить. Учитывай сторону хода, указанную фигуру, вертикаль и число ходов до мата.
6. title — твоё название сценария до 60 символов по-русски (не повторяй запрос дословно). explanation — 1–3 твоих предложения по-русски: почему вариант подходит, со ссылкой на конкретные ходы ЭТОГО варианта и признаки (жертва, вскрытие линии, безопасность короля, пешечная структура, тактика).
7. Поле summary у каждого варианта — проверенное кодом краткое описание; опирайся на него и на tags.
8. Отсортируй matches по убыванию relevance_score. Ответ — строго JSON по схеме, без markdown и без текста вокруг.
${compact ? '' : '\n$_glossary'}''';

  static BuiltPrompt ranking({
    required String query,
    required PositionContext context,
    required List<LineProfile> lines,
    required int maxResults,
    required bool compact,
  }) {
    final profiles = [
      for (final l in lines)
        {
          'line_id': l.lineId,
          // A grounded one-line description: small local models match the
          // query against it far more reliably than against raw features.
          'summary': '${FeatureNarrator.title(l)}; ${FeatureNarrator.evalVerdict(l)}',
          ...(compact ? l.toCompactJson() : l.toJson()),
        },
    ];
    final user = StringBuffer()
      ..writeln('Запрос пользователя: «${_sanitize(query)}»')
      ..writeln()
      ..writeln('Исходная позиция: ${jsonEncode(context.toJson())}')
      ..writeln()
      ..writeln(lines.any((l) => l.origin != null)
          ? 'Фрагменты партий мастеров (${lines.length}; поле game — партия, eval — оценка Stockfish в конце фрагмента, '
              'loss_cp — отставание от лучшего фрагмента):'
          : 'Варианты движка (${lines.length}):')
      ..writeln(jsonEncode(profiles))
      ..writeln()
      ..writeln('Верни объект JSON с массивом matches (не более $maxResults элементов); '
          'у каждого элемента поля line_id, relevance_score, title, explanation — '
          'заполни их своими словами по правилам выше.');
    if (compact) {
      user
        ..writeln(_compactGlossary)
        ..writeln('Пиши коротко: title до 60 символов, explanation 1–2 предложения (до 250 символов).');
    }
    return BuiltPrompt(systemRanking(compact: compact), user.toString());
  }

  static const _compactGlossary =
      'Подсказка: eval — оценка с точки зрения белых; tags описывают вариант для стороны, которая ходит '
      '(pawn_sacrifice — жертва пешки, king_attack — атака на короля, queens_traded — размен ферзей, '
      'center_opened — вскрытие центра, open_f_file — вскрыта вертикаль f, endgame — эндшпиль, '
      'extra_pawn — лишняя пешка, quiet — спокойно, sharp — остро).';

  static BuiltPrompt explanation({
    required String query,
    required PositionContext context,
    required LineProfile line,
    required bool compact,
  }) {
    final system = '''
Ты — шахматный тренер. Объясни выбранный вариант Stockfish ученику по-русски, 4–6 предложений.
Опирайся только на переданные ходы и признаки, не придумывай новые ходы и не меняй оценку.
Расскажи: в чём идея первого хода, что происходит с материалом и королями, как меняется пешечная структура, какие тактические мотивы есть и чем вариант отвечает на запрос пользователя. Без markdown.''';
    final user = 'Запрос пользователя: «${_sanitize(query)}»\n'
        'Позиция: ${jsonEncode(context.toJson())}\n'
        'Вариант: ${jsonEncode(compact ? line.toCompactJson() : line.toJson())}';
    return BuiltPrompt(system, user);
  }

  /// Keeps the user's text from breaking out of the quoted block.
  static String _sanitize(String q) {
    final t = q.replaceAll(RegExp(r'[«»\u0000-\u001f]'), ' ').trim();
    return t.length > 400 ? t.substring(0, 400) : t;
  }
}
