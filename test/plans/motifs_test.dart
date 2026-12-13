import 'package:chess_lens/core/features/motifs.dart';
import 'package:chess_lens/core/masters/championship_data.dart';
import 'package:chess_lens/core/matching/query_intents.dart';
import 'package:chess_lens/core/search/search_plan.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('catalogue phrases are unambiguous and every identifier is unique', () {
    expect(SearchPlanner.themes.toSet().length, greaterThanOrEqualTo(300));
    final missed = <String>[];
    for (final e in Motifs.labels.entries) {
      final result = QueryIntentParser.parse(e.value);
      if (result.length != 1 || result.single.id != e.key || result.single.negated) missed.add('${e.key}: $result');
    }
    expect(missed, isEmpty);
  });

  test('check board detectors against legal championship positions', () {
    final observed = <String>{};
    for (final game in championshipGames) {
      Position p = Chess.initial;
      final moves = game.$6.split(' ');
      for (final (i,u) in moves.indexed) {
        final m=Move.parse(u)! as NormalMove;
        final a=p.play(m);
        observed.addAll(Motifs.read(a,p.turn));
        observed.addAll(Motifs.events(p,m,a));
        if (i%10==0) observed.addAll(Motifs.replay(p.fen,moves.skip(i).take(12).toList()));
        p=a;
      }
    }
    print('catalogue: witnessed ${observed.length}, missing ${Motifs.labels.keys.toSet().difference(observed)}');
    expect(observed.difference(Motifs.labels.keys.toSet()), isEmpty);
    expect(observed.length, greaterThan(140));
  },timeout: const Timeout(Duration(minutes: 2)));
}
