import 'package:chessground/chessground.dart';
import 'package:dartchess/dartchess.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../state/analysis_controller.dart';
import '../theme.dart';

/// Interactive chessboard (lichess `chessground`) bound to
/// [AnalysisController]. While a line is previewed the board is read-only and
/// shows the next move of the line as an arrow.
class BoardView extends StatefulWidget {
  const BoardView({super.key, required this.size});

  final double size;

  @override
  State<BoardView> createState() => _BoardViewState();
}

class _BoardViewState extends State<BoardView> {
  late final AnalysisController _c;
  late final ChessboardController _board;
  String? _fen;
  String? _lastMove;
  bool? _interactive;

  @override
  void initState() {
    super.initState();
    _c = context.read<AnalysisController>();
    _board = ChessboardController(game: _game());
    _remember();
    _c.addListener(_sync);
  }

  void _remember() {
    _fen = _c.boardFen;
    _lastMove = _c.boardLastMove;
    _interactive = _c.previewLine == null;
  }

  GameData _game() {
    final pos = Chess.fromSetup(Setup.parseFen(_c.boardFen));
    final interactive = _c.previewLine == null;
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
    final changed =
        _fen != _c.boardFen || _lastMove != _c.boardLastMove || _interactive != (_c.previewLine == null);
    if (changed) {
      final jump = _fen != _c.boardFen && _lastMove == _c.boardLastMove;
      _board.updatePosition(_game(), animate: !jump, resetPremove: true);
      _remember();
    }
    if (mounted) setState(() {});
  }

  @override
  void dispose() {
    _c.removeListener(_sync);
    _board.dispose();
    super.dispose();
  }

  Set<Shape> _shapes() {
    final shapes = <Shape>{};
    final next = _c.previewNextMove;
    if (next != null) {
      final m = Move.parse(next);
      if (m is NormalMove && m.from != m.to) {
        shapes.add(Arrow(color: AppTheme.accent.withValues(alpha: 0.85), orig: m.from, dest: m.to));
      }
    } else if (_c.previewLine == null && _c.engineLines.isNotEmpty) {
      final best = Move.parse(_c.engineLines.first.uci.first);
      if (best is NormalMove && best.from != best.to) {
        shapes.add(Arrow(color: AppTheme.good.withValues(alpha: 0.55), orig: best.from, dest: best.to, scale: 0.8));
      }
    }
    return shapes;
  }

  @override
  Widget build(BuildContext context) {
    return Chessboard(
      size: widget.size,
      controller: _board,
      orientation: _c.flipped ? Side.black : Side.white,
      settings: const ChessboardSettings(
        colorScheme: ChessboardColorScheme.blue,
        pieceAssets: PieceSet.meridaAssets,
        enablePremoves: false,
        animationDuration: Duration(milliseconds: 180),
      ),
      shapes: _shapes(),
      onMove: (move, {viaDragAndDrop}) => _c.playMove(move),
    );
  }
}
