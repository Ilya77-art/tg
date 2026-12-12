import 'package:dartchess/dartchess.dart';

/// Move assessment glyphs (PGN NAGs 1–6) in the order they are offered.
abstract final class Nag {
  static const good = 1, mistake = 2, brilliant = 3, blunder = 4, interesting = 5, dubious = 6;
  static const all = [good, brilliant, interesting, dubious, mistake, blunder];

  static String symbol(int nag) => switch (nag) {
        good => '!',
        mistake => '?',
        brilliant => '!!',
        blunder => '??',
        interesting => '!?',
        dubious => '?!',
        _ => '',
      };

  static bool isMoveAssessment(int nag) => nag >= 1 && nag <= 6;
}

/// One node of the game tree. The root holds the start position and no move.
class MoveNode {
  MoveNode._root(this.fen)
      : uci = '',
        san = '',
        parent = null,
        ply = 0;

  MoveNode._child({required MoveNode this.parent, required this.uci, required this.san, required this.fen})
      : ply = parent.ply + 1;

  /// The move leading to this node (empty for the root).
  final String uci;
  final String san;

  /// Position after [uci] (the start position for the root).
  final String fen;
  final MoveNode? parent;

  /// Half-moves from the root.
  final int ply;

  /// Continuations; `children.first` is the main one.
  final List<MoveNode> children = [];
  String? comment;
  final List<int> nags = [];

  bool get isRoot => parent == null;

  /// Move-assessment glyph (`!`, `?!`…) or `null`.
  int? get assessment => nags.where(Nag.isMoveAssessment).firstOrNull;

  /// First moves of every variation starting here, main one first.
  MoveNode? get next => children.firstOrNull;

  /// Whether this node lies on the main line of the whole game.
  bool get isMainline {
    MoveNode n = this;
    while (n.parent != null) {
      if (!identical(n.parent!.children.first, n)) return false;
      n = n.parent!;
    }
    return true;
  }

  /// `true` if this node is not the first child of its parent.
  bool get startsVariation => parent != null && !identical(parent!.children.first, this);
}

/// Game with variations, comments and move-assessment glyphs.
///
/// Positions are validated by dartchess when moves are added; a PGN branch
/// with an illegal move is cut at that move.
class GameTree {
  GameTree([String rootFen = kInitialFEN]) : root = MoveNode._root(rootFen);

  final MoveNode root;
  final Map<String, String> headers = {};

  String get rootFen => root.fen;

  Position positionAt(MoveNode n) => Chess.fromSetup(Setup.parseFen(n.fen));

  /// Plays [move] after [parent]: returns the existing child for that move
  /// or appends a new one (a new variation if [parent] already continues).
  MoveNode? addMove(MoveNode parent, Move move) {
    final pos = positionAt(parent);
    if (!pos.isLegal(move)) return null;
    final (next, san) = pos.makeSan(move);
    // Compared by position: castling arrives as e1g1 (engine, board) or
    // e1h1 (dartchess, PGN) and is the same move.
    final existing = parent.children.where((c) => c.fen == next.fen).firstOrNull;
    if (existing != null) return existing;
    final child = MoveNode._child(parent: parent, uci: standardUci(pos, move), san: san, fen: next.fen);
    parent.children.add(child);
    return child;
  }

  /// UCI as engines write it: castling is the king's two-square move.
  static String standardUci(Position pos, Move move) {
    if (move is! NormalMove) return move.uci;
    final king = pos.board.kingOf(pos.turn);
    if (king != move.from) return move.uci;
    final rook = pos.normalizeMove(move).to;
    final piece = pos.board.pieceAt(rook);
    if (piece == null || piece.role != Role.rook || piece.color != pos.turn) return move.uci;
    final file = rook.file > move.from.file ? 6 : 2;
    return NormalMove(from: move.from, to: Square.fromCoords(File(file), move.from.rank)).uci;
  }

  /// Adds the UCI moves after [from], reusing existing nodes. Returns the
  /// last node reached (or [from] if the first move is illegal).
  MoveNode addLine(MoveNode from, Iterable<String> uci) {
    var n = from;
    for (final u in uci) {
      final m = Move.parse(u);
      if (m == null) break;
      final child = addMove(n, m);
      if (child == null) break;
      n = child;
    }
    return n;
  }

  /// Nodes from the first move to [n] (the root is not included).
  List<MoveNode> pathTo(MoveNode n) {
    final out = <MoveNode>[];
    MoveNode? cur = n;
    while (cur != null && !cur.isRoot) {
      out.add(cur);
      cur = cur.parent;
    }
    return out.reversed.toList();
  }

  /// Main line from the first move.
  List<MoveNode> mainline() {
    final out = <MoveNode>[];
    var n = root;
    while (n.children.isNotEmpty) {
      n = n.children.first;
      out.add(n);
    }
    return out;
  }

  /// Last node reached by following main continuations from [n].
  MoveNode endOfLine(MoveNode n) {
    var cur = n;
    while (cur.children.isNotEmpty) {
      cur = cur.children.first;
    }
    return cur;
  }

  /// Makes the variation containing [n] the main continuation at the
  /// nearest branching point above it.
  void promote(MoveNode n) {
    MoveNode? cur = n;
    while (cur != null && cur.parent != null) {
      final siblings = cur.parent!.children;
      if (!identical(siblings.first, cur)) {
        siblings
          ..remove(cur)
          ..insert(0, cur);
        return;
      }
      cur = cur.parent;
    }
  }

  /// Removes [n] and everything after it. Returns the parent.
  MoveNode delete(MoveNode n) {
    final p = n.parent;
    if (p == null) return n;
    p.children.remove(n);
    return p;
  }

  void setNag(MoveNode n, int? nag) {
    n.nags.removeWhere(Nag.isMoveAssessment);
    if (nag != null) n.nags.insert(0, nag);
  }

  // ------------------------------------------------------------------ PGN

  /// Parses a PGN with variations, comments and NAGs.
  ///
  /// A move that cannot be played drops its branch. With [strict] (a game
  /// the user has just pasted) a main line move that cannot be played is an
  /// error naming it, and so is a text with no moves and no position: it is
  /// neither a game nor a position.
  static GameTree fromPgn(String pgn, {bool strict = false}) {
    final game = PgnGame.parsePgn(pgn);
    final start = PgnGame.startingPosition(game.headers);
    final tree = GameTree(start.fen);
    for (final e in game.headers.entries) {
      if (e.key != 'FEN' && e.key != 'SetUp') tree.headers[e.key] = e.value;
    }
    if (strict && game.moves.children.isEmpty && !game.headers.containsKey('FEN')) {
      throw const FormatException('Не похоже ни на FEN, ни на PGN');
    }
    void walk(PgnNode<PgnNodeData> src, MoveNode dst, {required bool main}) {
      for (final (i, child) in src.children.indexed) {
        final pos = tree.positionAt(dst);
        final move = pos.parseSan(child.data.san);
        if (move == null && strict && main && i == 0) {
          final no = '${pos.fullmoves}${pos.turn == Side.white ? '.' : '...'}';
          throw FormatException('Ход $no ${child.data.san} невозможен в этой позиции — проверьте PGN');
        }
        if (move == null) continue;
        final node = tree.addMove(dst, move);
        if (node == null) continue;
        final comments = [...?child.data.startingComments, ...?child.data.comments]
            .map((c) => PgnComment.fromPgn(c).text?.trim() ?? '')
            .where((c) => c.isNotEmpty)
            .toList();
        if (comments.isNotEmpty) node.comment = comments.join(' ');
        for (final nag in child.data.nags ?? const <int>[]) {
          if (!node.nags.contains(nag)) node.nags.add(nag);
        }
        walk(child, node, main: main && i == 0);
      }
    }

    walk(game.moves, tree.root, main: true);
    if (tree.root.children.isEmpty && game.moves.children.isNotEmpty) {
      throw FormatException('Не удалось разобрать ход «${game.moves.children.first.data.san}»');
    }
    return tree;
  }

  /// Exports the whole tree as PGN.
  String toPgn() {
    final headers = <String, String>{...PgnGame.defaultHeaders(), ...this.headers};
    if (rootFen != kInitialFEN) {
      headers['SetUp'] = '1';
      headers['FEN'] = rootFen;
    }
    final root = PgnNode<PgnNodeData>();
    void walk(MoveNode src, PgnNode<PgnNodeData> dst) {
      for (final c in src.children) {
        final node = PgnChildNode(PgnNodeData(
          san: c.san,
          comments: c.comment == null || c.comment!.isEmpty ? null : [c.comment!],
          nags: c.nags.isEmpty ? null : [...c.nags],
        ));
        dst.children.add(node);
        walk(c, node);
      }
    }

    walk(this.root, root);
    return PgnGame(headers: headers, moves: root, comments: const []).makePgn();
  }
}
