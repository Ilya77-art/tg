import 'package:material_ui/material_ui.dart';

import '../../state/analysis_controller.dart';
import 'board_view.dart';

/// The mini board of a found line grows into the main board when the line is
/// opened, and shrinks back into its card when it is closed.
class BoardFlight {
  BoardFlight._();

  /// On the main board's box.
  static final boardKey = GlobalKey(debugLabel: 'main-board');

  static final _cards = <int, GlobalKey>{};

  /// On the mini board of the card that shows line [lineId].
  static GlobalKey cardKey(int lineId) => _cards.putIfAbsent(lineId, () => GlobalKey(debugLabel: 'card-$lineId'));

  static const flight = Duration(milliseconds: 320);
  static const fade = Duration(milliseconds: 160);

  static Rect? _rectOf(GlobalKey key) {
    final box = key.currentContext?.findRenderObject();
    if (box is! RenderBox || !box.attached || !box.hasSize) return null;
    return box.localToGlobal(Offset.zero) & box.size;
  }

  static bool _animate(BuildContext context) => !(MediaQuery.maybeDisableAnimationsOf(context) ?? false);

  /// Opens line [lineId] at its final position: the card's board flies to
  /// the main board and the preview opens when it lands.
  static void open(BuildContext context, AnalysisController c, int lineId) {
    final line = c.lineFor(lineId);
    final from = _rectOf(cardKey(lineId));
    final to = _rectOf(boardKey);
    void show() => c.openPreview(lineId, ply: line?.san.length ?? 0);
    if (line == null || from == null || to == null || !_animate(context) || c.previewLineId == lineId) {
      show();
      return;
    }
    _fly(
      context,
      from: from,
      to: to,
      fen: line.endFen,
      lastMove: line.uci.isEmpty ? null : line.uci.last,
      flipped: c.flipped,
      onLanded: show,
    );
  }

  /// Closes the preview; the board shrinks back into its card if the card is
  /// on screen.
  static void close(BuildContext context, AnalysisController c) {
    final id = c.previewLineId;
    final line = id == null ? null : c.lineFor(id);
    final from = _rectOf(boardKey);
    final to = id == null ? null : _rectOf(cardKey(id));
    final fen = c.boardFen;
    c.closePreview();
    if (line == null || from == null || to == null || !_animate(context)) return;
    final screen = MediaQuery.sizeOf(context);
    if (to.bottom < 0 || to.top > screen.height) return;
    _fly(context, from: from, to: to, fen: fen, lastMove: null, flipped: c.flipped);
  }

  static void _fly(
    BuildContext context, {
    required Rect from,
    required Rect to,
    required String fen,
    required String? lastMove,
    required bool flipped,
    VoidCallback? onLanded,
  }) {
    final overlay = Overlay.of(context);
    late final OverlayEntry entry;
    entry = OverlayEntry(
      builder: (_) => _Flight(
        from: from,
        to: to,
        fen: fen,
        lastMove: lastMove,
        flipped: flipped,
        onLanded: onLanded,
        onDone: () => entry.remove(),
      ),
    );
    overlay.insert(entry);
  }
}

class _Flight extends StatefulWidget {
  const _Flight({
    required this.from,
    required this.to,
    required this.fen,
    required this.lastMove,
    required this.flipped,
    required this.onLanded,
    required this.onDone,
  });

  final Rect from;
  final Rect to;
  final String fen;
  final String? lastMove;
  final bool flipped;
  final VoidCallback? onLanded;
  final VoidCallback onDone;

  @override
  State<_Flight> createState() => _FlightState();
}

class _FlightState extends State<_Flight> with SingleTickerProviderStateMixin {
  static final _total = BoardFlight.flight + BoardFlight.fade;
  static final _split = BoardFlight.flight.inMilliseconds / _total.inMilliseconds;

  late final AnimationController _a = AnimationController(vsync: this, duration: _total);
  late final Animation<double> _move = CurvedAnimation(parent: _a, curve: Interval(0, _split, curve: Curves.easeInOutCubic));
  late final Animation<double> _fade = CurvedAnimation(parent: _a, curve: Interval(_split, 1, curve: Curves.easeOut));
  bool _landed = false;

  @override
  void initState() {
    super.initState();
    _a.addListener(() {
      if (!_landed && _a.value >= _split) {
        _landed = true;
        widget.onLanded?.call();
      }
    });
    _a.forward().whenComplete(() {
      if (mounted) widget.onDone();
    });
  }

  @override
  void dispose() {
    _a.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return IgnorePointer(
      child: AnimatedBuilder(
        animation: _a,
        builder: (context, _) {
          final r = Rect.lerp(widget.from, widget.to, _move.value)!;
          return Stack(
            children: [
              Positioned.fromRect(
                rect: r,
                child: Opacity(
                  opacity: 1 - _fade.value,
                  child: DecoratedBox(
                    key: const Key('board-flight'),
                    decoration: BoxDecoration(
                      boxShadow: [
                        BoxShadow(color: Colors.black.withValues(alpha: 0.45 * (1 - _fade.value)), blurRadius: 18),
                      ],
                    ),
                    child: MiniBoard(fen: widget.fen, lastMove: widget.lastMove, flipped: widget.flipped, size: r.width),
                  ),
                ),
              ),
            ],
          );
        },
      ),
    );
  }
}
