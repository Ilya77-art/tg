// How well an on-device model turns free wording into a search plan, with
// the REAL model through llama.cpp. Used to choose the models offered in
// the app:
//
//   QWEN_GGUF=/path/model.gguf QWEN_SPEC=qwen3_4b [PLAN_MODE=full] \
//   flutter test test/e2e/local_model_planning_test.dart --tags e2e
//
// PLAN_MODE=full asks with the position and the annotated moves (the
// cloud prompt); by default the short call the app makes on the device,
// the query alone.
@Tags(['e2e'])
library;

import 'dart:io';

import 'package:chess_lens/core/features/position_feature_extractor.dart';
import 'package:chess_lens/core/llm/local_qwen_provider.dart';
import 'package:chess_lens/core/llm/qwen_model_catalog.dart';
import 'package:chess_lens/core/search/move_facts.dart';
import 'package:chess_lens/core/search/search_plan.dart';
import 'package:dartchess/dartchess.dart' hide File;
import 'package:flutter_test/flutter_test.dart';

final _gguf = Platform.environment['QWEN_GGUF'];
final _spec = QwenModelSpec.byName(Platform.environment['QWEN_SPEC']) ?? QwenModelSpec.qwen3_4b;
final _full = Platform.environment['PLAN_MODE'] == 'full';

// ignore: avoid_print
void _log(Object o) => print(o);

const _evans = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';
const _rook = '8/R4pk1/6p1/7p/4PP1P/5KP1/2r5/8 w - - 0 40';
const _carlsbad = 'r1bq1rk1/pp1nbppp/2p1pn2/3p4/3P4/2NBPN2/PP3PPP/R2Q1RK1 w - - 0 9';

/// (position, wording the rule parser does not understand, acceptable
/// themes — at least one must be chosen, themes that must not be chosen).
const _cases = <(String, String, Set<String>, Set<String>)>[
  (
    _evans,
    'хочу ворваться к королю, не жалея материала',
    {'king_attack', 'piece_sacrifice', 'pawn_sacrifice', 'sacrifice'},
    {'quiet'},
  ),
  (_evans, 'поменять королев', {'queens_traded', 'simplification'}, {'queens_kept'}),
  (_rook, 'провести пешку в дамки', {'passed_pawn', 'promotion'}, {}),
  (_carlsbad, 'надвинуть пешки на ферзевом фланге против большинства соперника', {'minority_attack', 'pawn_storm'}, {}),
  (_carlsbad, 'поставить коня туда, откуда его пешкой не выгнать', {'outpost', 'weak_squares'}, {}),
  (
    _evans,
    'никакой тактики, просто тихо развиваться',
    {'quiet', 'castles', 'prophylaxis'},
    {'sharp', 'piece_sacrifice', 'pawn_sacrifice', 'sacrifice', 'king_attack'},
  ),
  (_evans, 'напасть сразу на две фигуры', {'fork'}, {}),
  (_rook, 'увести короля вперёд, пусть сам идёт в бой', {'king_walk'}, {}),
  (_carlsbad, 'чтобы у соперника остался слон, запертый своими пешками', {'bad_bishop'}, {}),
  (
    _carlsbad,
    'разменять всё и спокойно сделать ничью',
    {'simplification', 'queens_traded', 'equal'},
    {'sharp', 'king_attack'},
  ),
  // Written later, before the prompt was changed: the motifs added to the
  // parser and wordings the first ten do not cover.
  (_evans, 'ударить по двум целям одновременно', {'fork', 'double_check'}, {}),
  (_evans, 'выиграть фигуру, которую соперник оставил без охраны', {'hanging_piece', 'material_advantage'}, {}),
  (_evans, 'шах, после которого открывается удар другой фигуры', {'discovered_attack', 'double_check'}, {}),
  (_rook, 'отрезать короля и довести пешку до последней горизонтали', {'promotion', 'passed_pawn'}, {}),
  (
    _carlsbad,
    'ничего не отдавать, играть надёжно',
    {'quiet', 'prophylaxis', 'own_king_safe'},
    {'sacrifice', 'piece_sacrifice', 'pawn_sacrifice', 'sharp', 'king_attack'},
  ),
  (_carlsbad, 'запереть чужого коня так, чтобы ему некуда было уйти', {'trapped_piece'}, {}),
];

/// Held out: written after the short prompt was first measured and before
/// its glossary was written; measured once.
const _holdout = <(String, String, Set<String>, Set<String>)>[
  (_carlsbad, 'держать ферзей на доске и играть на атаку', {'queens_kept', 'king_attack'}, {'queens_traded'}),
  (_rook, 'пусть пешка бежит в ферзи', {'promotion', 'passed_pawn'}, {}),
  (_evans, 'отдать пешку, чтобы быстрее развить фигуры', {'pawn_sacrifice', 'sacrifice', 'initiative'}, {'quiet'}),
  (_carlsbad, 'устроить штурм пешками на короля', {'pawn_storm', 'king_attack'}, {}),
  (_evans, 'объявлять шах за шахом', {'checks', 'perpetual'}, {}),
  (_carlsbad, 'чтобы у противника появились дыры в позиции', {'weak_squares'}, {}),
  (_rook, 'просто удержать ничью', {'equal', 'fortress'}, {'sharp', 'king_attack'}),
  (_evans, 'чтобы моя фигура держала под ударом сразу короля и ладью', {'fork'}, {}),
  (_carlsbad, 'занять ладьями открытую линию', {'open_file', 'file_opened'}, {}),
  (_evans, 'обменять ладью на коня или слона ради инициативы', {'exchange_sacrifice', 'sacrifice'}, {}),
];

/// Ideas added with their own themes later (a king kept in the centre,
/// development, space…), in wording the rule parser does not read, so the
/// model has to: written before the model was run with the new glossary.
const _newIdeas = <(String, String, Set<String>, Set<String>)>[
  (_evans, 'не позволить чёрному королю спрятаться', {'king_in_center', 'king_attack'}, {}),
  (_carlsbad, 'вывести всё и соединить ладьи', {'development', 'castles'}, {}),
  (_carlsbad, 'сжать соперника пешками, чтобы ему некуда было ходить', {'space'}, {}),
  (_carlsbad, 'поставить фигуры поближе к середине доски', {'centralization'}, {}),
  (_rook, 'загнать своего короля так, чтобы у него не было ходов, и спастись', {'stalemate', 'equal'}, {}),
  (_evans, 'ненадолго расстаться с фигурой', {'temporary_sacrifice', 'piece_sacrifice', 'sacrifice'}, {}),
  (_evans, 'чтобы у соперника пешка отстала и стала мишенью', {'backward_pawn', 'weak_squares'}, {}),
  (_evans, 'открыть дорогу слону на королевский фланг', {'diagonal_opened'}, {}),
];

/// Fresh: written after the three sets above were seen with the new
/// glossary and before it was reworded; for an honest before/after.
const _fresh = <(String, String, Set<String>, Set<String>)>[
  (_carlsbad, 'перевести коня на поле, где его не прогнать', {'outpost', 'weak_squares'}, {}),
  (_evans, 'забрать то, что плохо лежит', {'hanging_piece', 'material_advantage'}, {}),
  (_rook, 'сделать из пешки ферзя', {'promotion', 'passed_pawn'}, {}),
  (_evans, 'пусть чёрный король так и останется посередине', {'king_in_center', 'king_attack'}, {}),
  (_evans, 'сначала отдать, потом забрать с лихвой', {'temporary_sacrifice', 'sacrifice', 'pawn_sacrifice', 'piece_sacrifice'}, {'quiet'}),
  (_carlsbad, 'избавиться от ладей обеих сторон', {'rook_trade', 'simplification'}, {}),
  (_evans, 'быстрее вывести коней и слонов', {'development'}, {}),
  (_carlsbad, 'запереть соперника, пусть задыхается без места', {'space'}, {}),
  (_carlsbad, 'не трогать ничего и ждать ошибки соперника', {'quiet', 'prophylaxis'}, {'sacrifice', 'sharp', 'king_attack'}),
  (_evans, 'зацепиться за поле в центре и не отпускать', {'outpost', 'centralization', 'weak_squares'}, {}),
];

void main() {
  test(
    '${_spec.title}: free wording → themes and moves',
    () async {
      final model = LocalQwenProvider(
        spec: _spec,
        modelPath: () async => _gguf,
        seed: int.tryParse(Platform.environment['QWEN_SEED'] ?? '') ?? 7,
      );
      const extractor = PositionFeatureExtractor();
      var hits = 0, wrong = 0, chosen = 0, onTopic = 0, heldHits = 0, heldWrong = 0, newHits = 0, freshHits = 0, freshWrong = 0;
      final times = <int>[];
      for (final (k, (fen, query, want, forbid)) in [..._cases, ..._holdout, ..._newIdeas, ..._fresh].indexed) {
        final late = k >= _cases.length + _holdout.length + _newIdeas.length;
        final fresh = k >= _cases.length + _holdout.length && !late;
        final held = k >= _cases.length && !fresh && !late;
        final pos = Chess.fromSetup(Setup.parseFen(fen));
        final facts = MoveFactsAnalyzer.all(pos);
        final sw = Stopwatch()..start();
        final text = _full
            ? await model.generateJson(
                system: SearchPlanner.system(compact: true),
                user: SearchPlanner.user(query: query, context: extractor.context(fen), moves: facts, compact: true),
                schema: SearchPlanner.schema([for (final f in facts) f.san]),
                maxTokens: 160,
              )
            : await model.generateJson(
                system: SearchPlanner.meaningSystem(),
                user: SearchPlanner.meaningUser(query),
                schema: SearchPlanner.meaningSchema(),
                maxTokens: 90,
              );
        times.add(sw.elapsedMilliseconds);
        final p = SearchPlanner.parse(text, {for (final f in facts) f.san: f.uci});
        final ok = p.themes.any(want.contains);
        final bad = p.themes.any(forbid.contains);
        if (late) {
          if (ok) freshHits++;
          if (bad) freshWrong++;
        } else if (fresh) {
          if (ok) newHits++;
        } else if (held) {
          if (ok) heldHits++;
          if (bad) heldWrong++;
        } else {
          if (ok) hits++;
          if (bad) wrong++;
          chosen += p.themes.length;
          onTopic += p.themes.where(want.contains).length;
        }
        _log(
          '${held ? 'H ' : (fresh ? 'N ' : (late ? 'F ' : ''))}${ok ? '✓' : '✗'}${bad ? '!' : ' '} «$query» → «${p.meaning}» themes=${p.themes} avoid=${p.avoid} '
          'file=${p.file} moves=${p.moves.length} (${sw.elapsedMilliseconds} ms)',
        );
      }
      // The first call also loads the model.
      final avg = times.skip(1).reduce((a, b) => a + b) ~/ (times.length - 1);
      final precision = chosen == 0 ? 0 : (onTopic * 100 / chosen).round();
      _log(
        '${_spec.title} (${_full ? 'full prompt' : 'meaning only'}): $hits/${_cases.length} understood, '
        '$wrong contradictions, $precision% of chosen themes on topic, avg $avg ms after the first; '
        'held out: $heldHits/${_holdout.length} understood, $heldWrong contradictions; '
        'new ideas: $newHits/${_newIdeas.length}; fresh: $freshHits/${_fresh.length}, $freshWrong contradictions',
      );
      await model.dispose();
      expect(hits, greaterThanOrEqualTo(1));
    },
    skip: _gguf == null ? 'set QWEN_GGUF and QWEN_SPEC to run' : false,
    timeout: const Timeout(Duration(minutes: 20)),
  );
}
