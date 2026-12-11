import 'package:chess_lens/core/neural/lc0_network.dart';
import 'package:chess_lens/core/neural/maia.dart';
import 'package:dartchess/dartchess.dart';

import '../matching/matching_fixtures.dart';

String afterEvans(String uci) => Chess.fromSetup(Setup.parseFen(evansFen)).play(Move.parse(uci)!).fen;

/// Italian, 3... Bc5: White's sound moves; after 4. Nc3 and 4. c3, Black's
/// replies (scores are for the side to move, as engines print them).
List<String> noveltyLines(String fen) {
  if (fen == evansFen) {
    return const [
      'info depth 18 multipv 1 score cp 30 pv c2c3 g8f6 d2d4 e5d4 c3d4 c5b4',
      'info depth 18 multipv 2 score cp 25 pv e1g1 g8f6 d2d3 d7d6 c2c3 a7a6',
      'info depth 18 multipv 3 score cp 22 pv d2d3 g8f6 c2c3 d7d6 e1g1 a7a6',
      'info depth 18 multipv 4 score cp 18 pv b1c3 g8f6 d2d3 d7d6 c1g5 h7h6',
      'info depth 18 multipv 5 score cp -5 pv b2b4 c5b4 c2c3 b4a5 d2d4 e5d4',
      'info depth 18 multipv 6 score cp -30 pv h2h3 g8f6 d2d3 d7d6 e1g1 a7a6',
    ];
  }
  if (fen == afterEvans('b1c3')) {
    return const [
      'info depth 14 multipv 1 score cp -18 pv g8f6 d2d3 d7d6',
      'info depth 14 multipv 2 score cp -20 pv d7d6 d2d3 g8f6',
      'info depth 14 multipv 3 score cp -140 pv c6d4 f3e5 d8g5 e5f7',
    ];
  }
  if (fen == afterEvans('c2c3')) {
    return const [
      'info depth 14 multipv 1 score cp -30 pv g8f6 d2d4 e5d4',
      'info depth 14 multipv 2 score cp -100 pv d7d6 d2d4 e5d4',
    ];
  }
  return const [];
}

/// People ~1500: scripted replies; elsewhere the first two legal moves.
Future<HumanMoves?> noveltyHuman(List<String> fens) async {
  final fen = fens.last;
  final pos = Chess.fromSetup(Setup.parseFen(fen));
  final scripted = fen == afterEvans('b1c3')
      ? const [('g8f6', 0.55), ('d7d6', 0.25), ('c6d4', 0.15)]
      : fen == afterEvans('c2c3')
      ? const [('g8f6', 0.6), ('d7d6', 0.25)]
      : [
          for (final e in pos.legalMoves.entries.where((e) => e.value.isNotEmpty).take(2))
            (NormalMove(from: e.key, to: e.value.squares.first).uci, 0.4),
        ];
  return HumanMoves.fromPrediction(
    MaiaLevel.r1500,
    fen,
    Lc0Prediction(policy: scripted, wdl: null, q: 0, whiteToMove: pos.turn == Side.white),
  );
}

/// The explorer's answer for masters: 12 000 games, nobody played 4. Nc3.
const noveltyMastersJson = {
  'white': 5000,
  'draws': 3500,
  'black': 3500,
  'moves': [
    {'uci': 'c2c3', 'san': 'c3', 'white': 2100, 'draws': 1500, 'black': 1400},
    {'uci': 'e1g1', 'san': 'O-O', 'white': 1200, 'draws': 1000, 'black': 800},
    {'uci': 'd2d3', 'san': 'd3', 'white': 1000, 'draws': 800, 'black': 700},
    {'uci': 'b2b4', 'san': 'b4', 'white': 400, 'draws': 150, 'black': 350},
  ],
  'topGames': <Object>[],
  'opening': {'eco': 'C50', 'name': 'Italian Game: Giuoco Piano'},
};
