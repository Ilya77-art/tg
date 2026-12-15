import 'dart:convert';
import 'dart:io' show File;

import 'package:dartchess/dartchess.dart';
import 'package:file_selector/file_selector.dart' as picker;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../state/analysis_controller.dart';

/// FEN / PGN import & export.
class PositionInputSheet extends StatefulWidget {
  const PositionInputSheet({super.key});

  static Future<void> openFile(BuildContext context) async {
    final c = context.read<AnalysisController>();
    final position = c.current;
    try {
      final file = await picker.openFile(acceptedTypeGroups: const [
        picker.XTypeGroup(label: 'Шахматная партия или позиция', extensions: ['pgn', 'fen', 'txt']),
      ]);
      if (file == null || !context.mounted) return;
      if (await file.length() > 5 * 1024 * 1024) {
        throw const FormatException('Выберите файл с одной партией до 5 МБ.');
      }
      final input = utf8.decode(await file.readAsBytes());
      if (!context.mounted) return;
      if (c.current != position) throw const FormatException('Позиция изменилась. Откройте файл заново.');
      final error = c.startNewAnalysis(input);
      if (error != null) throw FormatException(error);
    } catch (e) {
      if (!context.mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(
        e is FormatException ? e.message : 'Не удалось прочитать файл. Выберите PGN или FEN в UTF-8.',
      )));
    }
  }

  static Future<void> saveFile(BuildContext context) async {
    final c = context.read<AnalysisController>();
    final ext = c.hasMoves ? 'pgn' : 'fen';
    final data = c.hasMoves ? c.pgn : c.fen;
    try {
      final location = await picker.getSaveLocation(
        suggestedName: 'ChessLens.$ext',
        acceptedTypeGroups: [picker.XTypeGroup(label: ext.toUpperCase(), extensions: [ext])],
      );
      if (location == null) return;
      await File(location.path).writeAsString(data, flush: true);
      if (context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text('Сохранено в ${location.path}')));
      }
    } catch (_) {
      if (context.mounted) {
        ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('Не удалось сохранить файл.')));
      }
    }
  }

  static Future<void> show(BuildContext context) {
    final c = context.read<AnalysisController>();
    return showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (_) => ChangeNotifierProvider.value(
        value: c,
        child: Builder(
          builder: (ctx) => Padding(
            padding: EdgeInsets.only(bottom: MediaQuery.viewInsetsOf(ctx).bottom),
            child: const SingleChildScrollView(child: PositionInputSheet()),
          ),
        ),
      ),
    );
  }

  @override
  State<PositionInputSheet> createState() => _PositionInputSheetState();
}

class _PositionInputSheetState extends State<PositionInputSheet> {
  final _text = TextEditingController();
  String? _error;

  static const _samples = {
    'Начальная позиция': kInitialFEN,
    'Гамбит Эванса (ход белых)': 'r1bqk1nr/pppp1ppp/2n5/2b1p3/2B1P3/5N2/PPPP1PPP/RNBQK2R w KQkq - 4 4',
    'Сицилианская, атака Рихтера–Раузера':
        'r1bqkb1r/pp2pppp/2np1n2/6B1/3NP3/2N5/PPP2PPP/R2QKB1R b KQkq - 5 6',
    'Изолятор (защита Тарраша)': 'r1bq1rk1/pp2bppp/2n2n2/3p2B1/3N4/2N3P1/PP2PPBP/R2Q1RK1 b - - 0 10',
    'Ладейный эндшпиль': '8/R4pk1/6p1/7p/4PP1P/5KP1/2r5/8 w - - 0 40',
  };

  @override
  void dispose() {
    _text.dispose();
    super.dispose();
  }

  /// A completely new analysis of what was pasted (see
  /// [AnalysisController.startNewAnalysis]).
  void _start([String? input]) {
    final c = context.read<AnalysisController>();
    final err = c.startNewAnalysis(input ?? _text.text);
    if (err != null) {
      setState(() => _error = err);
    } else {
      Navigator.of(context).pop();
    }
  }

  @override
  Widget build(BuildContext context) {
    final c = context.read<AnalysisController>();
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 16),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          TextField(
            key: const Key('fen-field'),
            controller: _text,
            minLines: 2,
            maxLines: 6,
            decoration: InputDecoration(
              hintText: 'FEN или PGN (с вариантами и комментариями)',
              errorText: _error,
              suffixIcon: IconButton(
                tooltip: 'Вставить из буфера',
                icon: const Icon(Icons.content_paste),
                onPressed: () async {
                  final data = await Clipboard.getData(Clipboard.kTextPlain);
                  final text = data?.text;
                  if (text == null || !mounted) return;
                  setState(() {
                    _text.text = text;
                    _error = null;
                  });
                },
              ),
            ),
          ),
          const SizedBox(height: 8),
          Wrap(
            spacing: 6,
            runSpacing: 6,
            children: [
              for (final e in _samples.entries)
                ActionChip(
                  label: Text(e.key),
                  onPressed: () => _start(e.value),
                ),
            ],
          ),
          const SizedBox(height: 12),
          Wrap(
            spacing: 4,
            children: [
              TextButton.icon(
                icon: const Icon(Icons.copy, size: 18),
                label: const Text('FEN'),
                onPressed: () {
                  Clipboard.setData(ClipboardData(text: c.fen));
                  ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('FEN скопирован')));
                },
              ),
              if (c.hasMoves)
                TextButton.icon(
                  icon: const Icon(Icons.copy_all, size: 18),
                  label: const Text('PGN'),
                  onPressed: () {
                    Clipboard.setData(ClipboardData(text: c.pgn));
                    ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('PGN скопирован')));
                  },
                ),
            ],
          ),
          const SizedBox(height: 4),
          FilledButton.icon(
            key: const Key('load-position'),
            onPressed: _start,
            icon: const Icon(Icons.restart_alt),
            label: const Text('Начать новый анализ'),
          ),
          Padding(
            padding: const EdgeInsets.only(top: 6),
            child: Text(
              'Прежняя партия, результаты поиска и память движка сбрасываются; вернуть партию можно кнопкой «Отменить».',
              textAlign: TextAlign.center,
              style: Theme.of(context).textTheme.bodySmall,
            ),
          ),
        ],
      ),
    );
  }
}
