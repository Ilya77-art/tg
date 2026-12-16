import 'package:material_ui/material_ui.dart';
import '../../state/study_log.dart';

enum DeskTool { plans, search, book, study, coach }

/// Scope of the board window. Modal routes and phones use normal navigation.
class DesktopHost extends InheritedWidget {
  const DesktopHost({super.key, required this.present, required this.close, required this.focusBoard,
      required this.active, this.compare, this.question, this.detail=Detail.coach, required super.child});
  final void Function(DeskTool, Widget) present;
  final VoidCallback close, focusBoard;
  final DeskTool? active;
  final TextEditingController? question;
  final Detail detail;
  final void Function(Widget?)? compare;

  static DesktopHost? of(BuildContext context) => context.dependOnInheritedWidgetOfExactType<DesktopHost>();
  static DesktopHost? read(BuildContext context) => context.getInheritedWidgetOfExactType<DesktopHost>();

  @override
  bool updateShouldNotify(DesktopHost oldWidget) => oldWidget.active != active || oldWidget.detail!=detail;

  static Future<void> open(BuildContext context, DeskTool tool, Widget panel) async {
    final host = read(context);
    if (host != null) {
      host.present(tool, panel);
    } else {
      await Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => panel));
    }
  }
}
