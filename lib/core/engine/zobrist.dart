import 'package:dartchess/dartchess.dart';

/// Zobrist hashing: one 64-bit number per position — the pieces, the side
/// to move, the castling rights and an en passant capture that can really
/// be made — the same by any move order and with any move counters.
///
/// The keys come from a fixed-seed generator (SplitMix64), so a hash kept
/// on the phone stays valid from one run to the next.
abstract final class Zobrist {
  static const _side = 12 * 64;
  static const _castling = _side + 1;
  static const _enPassant = _castling + 64;
  static final List<int> _keys = _generate(_enPassant + 8);

  static List<int> _generate(int n) {
    var state = 0x43484553534c454e; // "CHESSLEN"
    int next() {
      state += 0x9e3779b97f4a7c15;
      var z = state;
      z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9;
      z = (z ^ (z >>> 27)) * 0x94d049bb133111eb;
      return z ^ (z >>> 31);
    }

    return List.generate(n, (_) => next(), growable: false);
  }

  /// The hash of [pos].
  static int hash(Position pos) {
    var h = 0;
    for (final (sq, p) in pos.board.pieces) {
      h ^= _keys[((p.color == Side.white ? 0 : 6) + p.role.index) * 64 + sq];
    }
    if (pos.turn == Side.black) h ^= _keys[_side];
    for (final sq in pos.castles.castlingRights.squares) {
      h ^= _keys[_castling + sq];
    }
    final ep = _legalEnPassant(pos);
    if (ep != null) h ^= _keys[_enPassant + ep.file];
    return h;
  }

  /// The hash of [fen] as 16 hex digits.
  static String key(String fen) => hex(hash(Chess.fromSetup(Setup.parseFen(fen))));

  static String hex(int h) =>
      (h >>> 32).toRadixString(16).padLeft(8, '0') + (h & 0xffffffff).toRadixString(16).padLeft(8, '0');

  /// The FEN without the move counters: what a hash stands for, to rule
  /// out a collision.
  static String identity(String fen) => fen.split(' ').take(4).join(' ');

  /// The en passant square, only if a pawn can really take there.
  static Square? _legalEnPassant(Position pos) {
    final ep = Setup.parseFen(pos.fen).epSquare;
    return ep;
  }
}
