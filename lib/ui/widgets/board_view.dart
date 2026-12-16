import 'dart:async';

import 'package:chessground/chessground.dart';
import 'package:dartchess/dartchess.dart';
import 'package:flutter/services.dart';
import 'package:flutter/gestures.dart' show kSecondaryMouseButton;
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/chess/game_tree.dart';
import '../../core/engine/engine_models.dart';
import '../../core/features/position_delta.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';

/// Interactive chessboard (lichess `chessground`) bound to
/// [AnalysisController].
///
/// Gestures on top of the board:
/// * swipe left/right — next/previous move (of the game or the previewed
///   line); starts on a square without a piece that could be moved;
/// * long press and drag — draw an arrow (release on the same square for a
///   circle; drawing the same shape again removes it);
/// * drag down from such a square — [onPullDown] (opens the search).
class BoardView extends StatefulWidget {
  const BoardView({super.key, required this.size, this.onPullDown, this.hideHints=false});
  final bool hideHints;

  final double size;
  final VoidCallback? onPullDown;

  static const _light = Color(0xFFEEF0F5);
  static const _dark = Color(0xFF8B99B6);

  /// Paper-blue squares, a yellow last move, Merida pieces.
  static const colors = ChessboardColorScheme(
    lightSquare: _light,
    darkSquare: _dark,
    background: SolidColorChessboardBackground(lightSquare: _light, darkSquare: _dark),
    whiteCoordBackground: SolidColorChessboardBackground(lightSquare: _light, darkSquare: _dark, coordinates: true),
    blackCoordBackground: SolidColorChessboardBackground(
      lightSquare: _light,
      darkSquare: _dark,
      coordinates: true,
      orientation: Side.black,
    ),
    lastMove: HighlightDetails(solidColor: Color(0x8CF7CF32)),
    selected: HighlightDetails(solidColor: Color(0x662438E7)),
    validMoves: Color(0x552438E7),
    validPremoves: Color(0x40203085),
  );

  static const settings = ChessboardSettings(
    colorScheme: colors,
    pieceAssets: PieceSet.meridaAssets,
    enablePremoves: false,
    animationDuration: Duration(milliseconds: 180),
  );

  @override
  State<BoardView> createState() => _BoardViewState();
}

class _BoardViewState extends State<BoardView> {
  late final AnalysisController _c;
  late final ChessboardController _board;
  String? _fen;
  String? _lastMove;
  bool? _interactive;

  // gesture state
  Offset? _down;
  Square? _downSquare;
  bool _swipeAllowed = false;
  bool _pulled = false;
  Timer? _longPress;
  bool _drawing = false;
  Square? _drawDest;
  final Set<Shape> _userShapes = {};
  String? _shapesFen;

  static const _shapeColor = Color(0xCC15781B);

  @override
  void initState() {
    super.initState();
    _c = context.read<AnalysisController>();
    _board = ChessboardController(game: _game());
    _remember();
    _c.addListener(_sync);
  }

  bool get _isInteractive => _c.previewLine == null && !_drawing;

  void _remember() {
    _fen = _c.boardFen;
    _lastMove = _c.boardLastMove;
    _interactive = _isInteractive;
  }

  GameData _game() {
    final pos = Chess.fromSetup(Setup.parseFen(_c.boardFen));
    final interactive = _isInteractive;
    final last = _c.boardLastMove;
    return GameData(
      fen: pos.fen,
      lastMove: last == null ? null : Move.parse(last),
      playerSide: interactive ? PlayerSide.both : PlayerSide.none,
      sideToMove: pos.turn,
      validMoves: interactive ? makeLegalMoves(pos) : const {},
      kingSquareInCheck: pos.isCheck ? pos.board.kingOf(pos.turn) : null,
    );
  }

  void _sync() {
    final changed = _fen != _c.boardFen || _lastMove != _c.boardLastMove || _interactive != _isInteractive;
    if (changed) {
      final jump = _fen != _c.boardFen && _lastMove == _c.boardLastMove;
      _board.updatePosition(_game(), animate: !jump, resetPremove: true);
      _remember();
    }
    if (_shapesFen != _c.boardFen) {
      _userShapes.clear();
      _shapesFen = _c.boardFen;
    }
    if (mounted) setState(() {});
  }

  @override
  void dispose() {
    _longPress?.cancel();
    _c.removeListener(_sync);
    _board.dispose();
    super.dispose();
  }

  // --------------------------------------------------------------- gestures

  Square? _squareAt(Offset local) {
    final sq = widget.size / 8;
    final col = (local.dx / sq).floor(), row = (local.dy / sq).floor();
    if (col < 0 || col > 7 || row < 0 || row > 7) return null;
    final white = !_c.flipped;
    return Square.fromCoords(File(white ? col : 7 - col), Rank(white ? 7 - row : row));
  }

  bool _movableAt(Square sq) {
    if (_c.previewLine != null) return false;
    final pos = Chess.fromSetup(Setup.parseFen(_c.boardFen));
    final p = pos.board.pieceAt(sq);
    return p != null && p.color == pos.turn;
  }

  void _onDown(PointerDownEvent e) {
    _down = e.localPosition;
    _downSquare = _squareAt(e.localPosition);
    _pulled = false;
    final sq = _downSquare;
    _swipeAllowed = sq != null && !_movableAt(sq);
    _longPress?.cancel();
    if (sq != null && e.buttons == kSecondaryMouseButton) {
      setState(() {
        _drawing = true;
        _drawDest = sq;
      });
      _sync();
      return;
    }
    if (sq != null) {
      _longPress = Timer(const Duration(milliseconds: 380), () {
        if (!mounted || _down == null) return;
        HapticFeedback.selectionClick();
        setState(() {
          _drawing = true;
          _drawDest = sq;
        });
        _sync();
      });
    }
  }

  void _onMove(PointerMoveEvent e) {
    final d = _down;
    if (d == null) return;
    final delta = e.localPosition - d;
    if (_drawing) {
      final sq = _squareAt(e.localPosition);
      if (sq != null && sq != _drawDest) setState(() => _drawDest = sq);
      return;
    }
    if (delta.distance > 10) _longPress?.cancel();
    if (_swipeAllowed && !_pulled && delta.dy > 70 && delta.dy > delta.dx.abs() * 2) {
      _pulled = true;
      widget.onPullDown?.call();
    }
  }

  void _onUp(PointerUpEvent e) {
    _longPress?.cancel();
    final d = _down;
    _down = null;
    if (_drawing) {
      final orig = _downSquare;
      final dest = _drawDest;
      setState(() {
        _drawing = false;
        _drawDest = null;
        if (orig != null && dest != null) {
          final Shape shape = orig == dest
              ? Circle(color: _shapeColor, orig: orig)
              : Arrow(color: _shapeColor, orig: orig, dest: dest);
          if (!_userShapes.remove(shape)) _userShapes.add(shape);
          _shapesFen = _c.boardFen;
        }
      });
      _sync();
      return;
    }
    if (d == null || !_swipeAllowed || _pulled) return;
    final delta = e.localPosition - d;
    if (delta.dx.abs() < widget.size * 0.18 || delta.dx.abs() < delta.dy.abs() * 1.5) return;
    final next = delta.dx < 0;
    if (_c.previewLine != null) {
      _c.previewStep(next ? 1 : -1);
    } else {
      next ? _c.forward() : _c.back();
    }
  }

  void _onCancel(PointerCancelEvent e) {
    _longPress?.cancel();
    _down = null;
    if (_drawing) {
      setState(() {
        _drawing = false;
        _drawDest = null;
      });
      _sync();
    }
  }

  // ----------------------------------------------------------------- shapes

  Set<Shape> _shapes() {
    final shapes = <Shape>{..._userShapes};
    final orig = _downSquare, dest = _drawDest;
    if (_drawing && orig != null && dest != null) {
      shapes.add(
        orig == dest
            ? Circle(color: _shapeColor, orig: orig, scale: 0.8)
            : Arrow(color: _shapeColor, orig: orig, dest: dest, scale: 0.8),
      );
    }
    if (widget.hideHints) return shapes;
    final next = _c.previewNextMove;
    final plan = _c.previewPlanArrows;
    if (plan.isNotEmpty) {
      shapes.addAll(planArrows(plan));
    } else if (next != null) {
      final m = Move.parse(next);
      if (m is NormalMove && m.from != m.to) {
        shapes.add(Arrow(color: const Color(0xDD2438E7), orig: m.from, dest: m.to));
      }
    } else if (_c.previewLine == null && _c.engineOn && _c.engineLines.isNotEmpty && _userShapes.isEmpty) {
      shapes.addAll(engineArrows([for (final l in _c.engineLines) (l.uci.first, l.score)], fen: _c.fen));
    }
    shapes.addAll(BoardViewKeySquares.circles(_c.previewKeySquares));
    return shapes;
  }

  /// The moves of a plan, the first one strongest.
  static List<Arrow> planArrows(List<String> moves) => [
    for (var i = 0; i < moves.length; i++)
      if (Move.parse(moves[i]) case final NormalMove m when m.from != m.to)
        Arrow(
          color: Color.fromARGB((0xE6 - i * 0x22).clamp(0x60, 0xE6), 0x24, 0x38, 0xE7),
          orig: m.from,
          dest: m.to,
          scale: (0.95 - i * 0.12).clamp(0.5, 0.95),
        ),
  ];

  /// One arrow per engine line: colour by how much worse than the best the
  /// move is, thickness by its rank.
  static List<Arrow> engineArrows(List<(String, EngineScore)> moves, {required String fen}) {
    if (moves.isEmpty) return const [];
    final white = Setup.parseFen(fen).turn == Side.white;
    int pov(EngineScore s) => white ? s.sortValue : -s.sortValue;
    final best = pov(moves.first.$2);
    final out = <Arrow>[];
    // One arrow per square and direction: d2-d3 under d2-d4 is noise.
    final seen = <(Square, int, int)>{};
    for (var i = 0; i < moves.length; i++) {
      final m = Move.parse(moves[i].$1);
      if (m is! NormalMove || m.from == m.to) continue;
      final df = m.to.file - m.from.file, dr = m.to.rank - m.from.rank;
      final g = df.abs().gcd(dr.abs());
      if (!seen.add((m.from, df ~/ g, dr ~/ g))) continue;
      final loss = best - pov(moves[i].$2);
      out.add(
        Arrow(color: AppTheme.arrowFor(loss), orig: m.from, dest: m.to, scale: (0.95 - i * 0.12).clamp(0.4, 0.95)),
      );
    }
    return out;
  }

  Map<Square, Annotation> _annotations() {
    if (_c.previewLine != null) return const {};
    final n = _c.current;
    final nag = n.assessment;
    if (n.isRoot || nag == null) return const {};
    final m = Move.parse(n.uci);
    if (m is! NormalMove) return const {};
    return {m.to: Annotation(symbol: Nag.symbol(nag), color: AppTheme.nagColor(nag))};
  }

  @override
  Widget build(BuildContext context) {
    return Listener(
      behavior: HitTestBehavior.translucent,
      onPointerDown: _onDown,
      onPointerMove: _onMove,
      onPointerUp: _onUp,
      onPointerCancel: _onCancel,
      child: Chessboard(
        size: widget.size,
        controller: _board,
        orientation: _c.flipped ? Side.black : Side.white,
        settings: BoardView.settings,
        shapes: _shapes(),
        annotations: _annotations(),
        onMove: (move, {viaDragAndDrop}) {
          if (!_drawing) _c.playMove(move);
        },
      ),
    );
  }
}

/// Small non-interactive board for result cards.
class MiniBoard extends StatelessWidget {
  const MiniBoard({
    super.key,
    required this.fen,
    this.lastMove,
    this.size = 108,
    this.flipped = false,
    this.arrow,
    this.arrows = const [],
    this.keySquares = const [],
    this.radius = 12,
  });

  final String fen;
  final double radius;
  final String? lastMove;
  final String? arrow;

  /// A plan's moves, drawn like on the main board.
  final List<String> arrows;
  final List<KeySquare> keySquares;
  final double size;
  final bool flipped;

  @override
  Widget build(BuildContext context) {
    final a = arrow == null ? null : Move.parse(arrow!);
    return ClipRRect(
      borderRadius: BorderRadius.circular(radius),
      child: StaticChessboard(
        size: size,
        orientation: flipped ? Side.black : Side.white,
        fen: fen,
        lastMove: lastMove == null ? null : Move.parse(lastMove!),
        settings: StaticChessboardSettings.fromBoardSettings(BoardView.settings).copyWith(enableCoordinates: false),
        shapes: {
          if (a is NormalMove && a.from != a.to) Arrow(color: const Color(0xE62438E7), orig: a.from, dest: a.to),
          ..._BoardViewState.planArrows(arrows),
          ...BoardViewKeySquares.circles(keySquares),
        },
      ),
    );
  }
}

abstract final class BoardViewKeySquares {
  /// What a line changed, as circles: blue — an outpost won, green — a new
  /// passed pawn, red — a weak square or a weak pawn.
  static List<Circle> circles(List<KeySquare> squares) {
    final seen = <Square>{};
    return [
      for (final k in squares)
        if (seen.add(k.square))
          Circle(
            color: switch (k.kind) {
              'outpost' => const Color(0xCC2438E7),
              'passed' => const Color(0xCC1F9D55),
              _ => const Color(0xCCCD3C39),
            },
            orig: k.square,
            scale: 0.7,
          ),
    ];
  }
}
