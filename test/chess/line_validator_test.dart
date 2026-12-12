import 'package:chess_lens/core/chess/line_validator.dart';
import 'package:chess_lens/core/engine/engine_models.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

EngineLine _l(List<String> pv, {int id = 1}) =>
    EngineLine(multipv: id, depth: 10, score: const EngineScore.cp(10), pvUci: pv);

void main() {
  test('converts UCI to SAN with move numbers', () {
    final v = LineValidator.validate(startFen: kInitialFEN, line: _l(['e2e4', 'e7e5', 'g1f3', 'b8c6']));
    expect(v.san, ['e4', 'e5', 'Nf3', 'Nc6']);
    expect(v.formatted(), '1. e4 e5 2. Nf3 Nc6');
    expect(v.truncated, isFalse);
    expect(v.fens, hasLength(4));
  });

  test('black to move starts with ellipsis', () {
    const fen = 'r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3';
    final v = LineValidator.validate(startFen: fen, line: _l(['f1b5', 'a7a6', 'b5a4']));
    expect(v.formatted(), '3. Bb5 a6 4. Ba4');
    final black = LineValidator.validate(startFen: v.fens.first, line: _l(['a7a6', 'b5a4']));
    expect(black.formatted(), '3... a6 4. Ba4');
  });

  test('castling in UCI king-two-squares form is accepted', () {
    const fen = 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4';
    final v = LineValidator.validate(startFen: fen, line: _l(['e1g1', 'g8f6']));
    expect(v.san, ['O-O', 'Nf6']);
  });

  test('illegal move truncates the line', () {
    final v = LineValidator.validate(startFen: kInitialFEN, line: _l(['e2e4', 'e7e5', 'e4e5', 'g8f6']));
    expect(v.san, ['e4', 'e5']);
    expect(v.truncated, isTrue);
  });

  test('promotion SAN', () {
    const fen = '8/P6k/8/8/8/8/8/K7 w - - 0 1';
    final v = LineValidator.validate(startFen: fen, line: _l(['a7a8q']));
    expect(v.san.single, 'a8=Q');
  });

  test('validateAll drops empty and duplicate lines', () {
    final out = LineValidator.validateAll(startFen: kInitialFEN, lines: [
      _l(['e2e4', 'e7e5'], id: 1),
      _l(['e2e5'], id: 2), // illegal from the start
      _l(['e2e4', 'c7c5'], id: 3), // same first move as line 1
      _l(['d2d4'], id: 4),
    ]);
    expect(out.map((l) => l.lineId), [1, 4]);
  });

  test('moveLabel', () {
    const fen = 'r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R b KQkq - 2 14';
    expect(SanFormatter.moveLabel(fen, 0), '14...');
    expect(SanFormatter.moveLabel(fen, 1), '15.');
    expect(SanFormatter.moveLabel(fen, 2), '15...');
  });
}
