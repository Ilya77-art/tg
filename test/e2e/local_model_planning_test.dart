// How well an on-device model turns free wording into a search plan, with
// the REAL model through llama.cpp. Used to choose the models offered in
// the app:
//
//   QWEN_GGUF=/path/model.gguf QWEN_SPEC=qwen3_4b \
//   flutter test test/e2e/local_model_planning_test.dart --tags e2e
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

// ignore: avoid_print
void _log(Object o) => print(o);

const _evans = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';
const _rook = '8/R4pk1/6p1/7p/4PP1P/5KP1/2r5/8 w - - 0 40';
const _carlsbad = 'r1bq1rk1/pp1nbppp/2p1pn2/3p4/3P4/2NBPN2/PP3PPP/R2Q1RK1 w - - 0 9';

/// (position, wording the rule parser does not understand, acceptable
/// themes — at least one must be chosen, themes that must not be chosen).
const _cases = <(String, String, Set<String>, Set<String>)>[
  (_evans, 'хочу ворваться к королю, не жалея материала', {'king_attack', 'piece_sacrifice', 'pawn_sacrifice', 'sacrifice'}, {'quiet'}),
  (_evans, 'поменять королев', {'queens_traded', 'simplification'}, {'queens_kept'}),
  (_rook, 'провести пешку в дамки', {'passed_pawn', 'promotion'}, {}),
  (_carlsbad, 'надвинуть пешки на ферзевом фланге против большинства соперника', {'minority_attack', 'pawn_storm'}, {}),
  (_carlsbad, 'поставить коня туда, откуда его пешкой не выгнать', {'outpost', 'weak_squares'}, {}),
  (_evans, 'никакой тактики, просто тихо развиваться', {'quiet', 'castles', 'prophylaxis'},
      {'sharp', 'piece_sacrifice', 'pawn_sacrifice', 'sacrifice', 'king_attack'}),
  (_evans, 'напасть сразу на две фигуры', {'fork'}, {}),
  (_rook, 'увести короля вперёд, пусть сам идёт в бой', {'king_walk'}, {}),
  (_carlsbad, 'чтобы у соперника остался слон, запертый своими пешками', {'bad_bishop'}, {}),
  (_carlsbad, 'разменять всё и спокойно сделать ничью', {'simplification', 'queens_traded', 'equal'}, {'sharp', 'king_attack'}),
];

void main() {
  test('${_spec.title}: free wording → themes and moves', () async {
    final model = LocalQwenProvider(spec: _spec, modelPath: () async => _gguf);
    const extractor = PositionFeatureExtractor();
    var hits = 0, wrong = 0, chosen = 0, onTopic = 0;
    final times = <int>[];
    for (final (fen, query, want, forbid) in _cases) {
      final pos = Chess.fromSetup(Setup.parseFen(fen));
      final facts = MoveFactsAnalyzer.all(pos);
      final sw = Stopwatch()..start();
      final text = await model.generateJson(
        system: SearchPlanner.system(compact: true),
        user: SearchPlanner.user(query: query, context: extractor.context(fen), moves: facts, compact: true),
        schema: SearchPlanner.schema([for (final f in facts) f.san]),
        maxTokens: 160,
      );
      times.add(sw.elapsedMilliseconds);
      final p = SearchPlanner.parse(text, {for (final f in facts) f.san: f.uci});
      final ok = p.themes.any(want.contains);
      final bad = p.themes.any(forbid.contains);
      if (ok) hits++;
      if (bad) wrong++;
      chosen += p.themes.length;
      onTopic += p.themes.where(want.contains).length;
      _log('${ok ? '✓' : '✗'}${bad ? '!' : ' '} «$query» → «${p.meaning}» themes=${p.themes} avoid=${p.avoid} '
          'file=${p.file} moves=${p.moves.length} (${sw.elapsedMilliseconds} ms)');
    }
    final avg = times.reduce((a, b) => a + b) ~/ times.length;
    final precision = chosen == 0 ? 0 : (onTopic * 100 / chosen).round();
    _log('${_spec.title}: $hits/${_cases.length} understood, $wrong contradictions, '
        '$precision% of chosen themes on topic, avg $avg ms');
    await model.dispose();
    expect(hits, greaterThanOrEqualTo(1));
  }, skip: _gguf == null ? 'set QWEN_GGUF and QWEN_SPEC to run' : false, timeout: const Timeout(Duration(minutes: 20)));
}
