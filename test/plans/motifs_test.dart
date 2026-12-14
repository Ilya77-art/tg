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
      final result = QueryIntentParser.parse(e.value).where((q)=>q.weight>=.5).toList();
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
    // Rare endgames and special moves absent from the bundled games.
    const extra = {
      'queen_three': ('3q2k1/8/8/8/8/8/8/1NB1K1N1 w - - 0 1',''),
      'queen_pawn_end': ('3q2k1/8/8/8/8/8/P7/3Q2K1 w - - 0 1',''),
      'bishop_pawn_end': ('6k1/8/8/8/8/8/P7/2B3K1 w - - 0 1',''),
      'bn_mate': ('6k1/8/8/8/8/8/8/1NB3K1 w - - 0 1',''),
      'two_knights_end': ('6k1/8/8/8/8/8/8/1N2K1N1 w - - 0 1',''),
      'king_discover': ('4k3/8/8/8/8/8/4K3/4R3 w - - 0 1','e2d2'),
      'castle_check': ('5k2/8/8/8/8/8/8/4K2R w K - 0 1','e1g1'),
      'promote_capture': ('1r4k1/P7/8/8/8/8/8/6K1 w - - 0 1','a7b8q'),
      'en_check': ('8/4k3/8/3pP3/8/8/8/6K1 w - d6 0 2','e5d6'),
    };
    for(final e in extra.entries) {
      final (fen,uci)=e.value;
      final found=Motifs.replay(fen,[if(uci.isNotEmpty) uci]);
      expect(found,contains(e.key),reason:e.key);
      observed.addAll(found);
    }
    expect(Motifs.labels.keys.toSet().difference(observed),isEmpty);
    print('catalogue: ${observed.length} new IDs witnessed including constructed positions');
  },timeout: const Timeout(Duration(minutes: 2)));
}
