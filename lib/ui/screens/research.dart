part of 'analysis_screen.dart';

Future<void> _research(BuildContext context, AnalysisController c) async {
  final log = c.journal;
  await log.ready;
  if (!context.mounted) return;
  final showModes = DesktopHost.read(context) == null;
  var filter = '', query = '';
  final result = await showDialog<(StudyNote, ValidatedLine?)>(
    context: context,
    builder: (ctx) => StatefulBuilder(
      builder: (ctx, refresh) {
        final items = log.notes
            .where(
              (n) =>
                  (filter == '' ||
                      filter == 'Закреплено' && n.pinned ||
                      filter == 'Отвергнуто' && n.rejected ||
                      filter == 'Эта позиция' && GameReview.keyOf(n.fen) == GameReview.keyOf(c.fen)) &&
                  [
                    n.title,
                    n.answer,
                    n.comment,
                    for (final l in n.lines) l.formatted(),
                  ].join(' ').toLowerCase().contains(query),
            )
            .toList();
        Future<void> save() async {
          await log.save();
          if (ctx.mounted) refresh(() {});
        }

        Future<void> edit(StudyNote? item) async {
          var comment = item?.comment ?? '';
          final text = await showDialog<String>(
            context: ctx,
            builder: (box) => AlertDialog(
              title: const Text('Мой комментарий'),
              content: TextFormField(
                initialValue: comment,
                autofocus: true,
                maxLines: 4,
                onChanged: (s) => comment = s,
              ),
              actions: [
                TextButton(onPressed: () => Navigator.pop(box), child: const Text('Отмена')),
                FilledButton(onPressed: () => Navigator.pop(box, comment.trim()), child: const Text('Сохранить')),
              ],
            ),
          );
          if (text == null || !ctx.mounted || (item == null && text.isEmpty)) return;
          final n = item ?? _bookmark(c);
          n.comment = text;
          await save();
        }

        return Dialog(
          insetPadding: const EdgeInsets.all(12),
          child: SizedBox(
            width: 740,
            height: 740,
            child: Padding(
              padding: const EdgeInsets.all(14),
              child: Column(
                children: [
                  Row(
                    children: [
                      Expanded(child: Text('Исследования', style: AppTheme.big(17))),
                      IconButton(
                        tooltip: 'Закрепить с комментарием',
                        icon: const Icon(Icons.note_add_outlined),
                        onPressed: () => edit(null),
                      ),
                      IconButton(
                        onPressed: () => Navigator.pop(ctx),
                        icon: const Icon(Icons.close),
                        tooltip: 'Закрыть',
                      ),
                    ],
                  ),
                  if (showModes)
                    SingleChildScrollView(scrollDirection:Axis.horizontal,child:Row(children:[
                      for(final d in Detail.values)
                        ChoiceChip(label:Text(d.label),selected:log.detail==d,
                            onSelected:(_){c.setDetail(d);refresh((){});}),
                    ])),
                  if (log.failed)
                    const Text('Журнал не удалось прочитать или сохранить. Изменения могут быть потеряны.'),
                  TextField(
                    onChanged: (s) => refresh(() => query = s.trim().toLowerCase()),
                    decoration: const InputDecoration(
                      isDense: true,
                      hintText: 'Вопрос, ход или заметка',
                      prefixIcon: Icon(Icons.search),
                    ),
                  ),
                  SingleChildScrollView(scrollDirection:Axis.horizontal,child:Wrap(
                    spacing: 6,
                    children: [
                      for (final f in ['Эта позиция', 'Закреплено', 'Отвергнуто'])
                        FilterChip(
                          selected: filter == f,
                          label: Text(f),
                          onSelected: (v) => refresh(() => filter = v ? f : ''),
                        ),
                    ],
                  )),
                  if (items.isEmpty)
                    const Expanded(child: Center(child: Text('Здесь появятся вопросы и сохранённые позиции.')))
                  else
                    Expanded(
                      child: ListView.builder(
                        itemCount: items.length,
                        itemBuilder: (_, i) {
                          final n = items[i], time = n.time;
                          return ExpansionTile(
                            key: ObjectKey(n),
                            initiallyExpanded: i == 0,
                            title: Text(n.title, style: AppTheme.body(15, weight: FontWeight.w800)),
                            subtitle: Text(
                              [
                                '${time.day}.${time.month}.${time.year}',
                                if (n.pinned) 'Закреплено',
                                if (n.rejected) 'Отвергнуто',
                                if (n.comment.isNotEmpty) n.comment,
                              ].join(' · '),
                            ),
                            children: [
                              Row(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  MiniBoard(
                                    fen: n.ply > 0 && n.lines.isNotEmpty && n.ply <= n.lines.first.fens.length
                                        ? n.lines.first.fens[n.ply - 1]
                                        : n.fen,
                                    flipped: c.flipped,
                                    size: 86,
                                  ),
                                  const SizedBox(width: 8),
                                  Expanded(
                                    child: Text(
                                      n.answer.isEmpty ? 'Запись позиции' : n.answer,
                                      style: AppTheme.body(14),
                                    ),
                                  ),
                                ],
                              ),
                              for (final line in n.lines)
                                ListTile(
                                  dense: true,
                                  title: Text(line.formatted(maxPlies: 10)),
                                  trailing: Text(line.score.format()),
                                  onTap: () => Navigator.pop(ctx, (n, line)),
                                ),
                              Wrap(
                                children: [
                                  TextButton(
                                    onPressed: () => Navigator.pop(ctx, (n, null)),
                                    child: const Text('Продолжить'),
                                  ),
                                  IconButton(
                                    tooltip: 'Закрепить',
                                    onPressed: () {
                                      n.pinned = !n.pinned;
                                      save();
                                    },
                                    icon: Icon(n.pinned ? Icons.push_pin : Icons.push_pin_outlined),
                                  ),
                                  IconButton(
                                    tooltip: 'Комментарий',
                                    onPressed: () => edit(n),
                                    icon: const Icon(Icons.edit_note),
                                  ),
                                  TextButton(
                                    onPressed: () {
                                      n.rejected = !n.rejected;
                                      save();
                                    },
                                    child: Text(n.rejected ? 'Вернуть идею' : 'Отвергнуть'),
                                  ),
                                  IconButton(
                                    tooltip: 'Удалить запись',
                                    icon: const Icon(Icons.delete_outline),
                                    onPressed: () async {
                                      final yes = await showDialog<bool>(
                                        context: ctx,
                                        builder: (box) => AlertDialog(
                                          title: const Text('Удалить запись из журнала?'),
                                          actions: [
                                            TextButton(
                                              onPressed: () => Navigator.pop(box),
                                              child: const Text('Отмена'),
                                            ),
                                            TextButton(
                                              onPressed: () => Navigator.pop(box, true),
                                              child: const Text('Удалить'),
                                            ),
                                          ],
                                        ),
                                      );
                                      if (yes == true) {
                                        log.notes.remove(n);
                                        await save();
                                      }
                                    },
                                  ),
                                ],
                              ),
                            ],
                          );
                        },
                      ),
                    ),
                ],
              ),
            ),
          ),
        );
      },
    ),
  );
  if (result == null || !context.mounted) return;
  try {
    c.resumeNote(result.$1, line: result.$2);
  } catch (_) {
    ScaffoldMessenger.of(context).showSnackBar(const SnackBar(content: Text('Не удалось восстановить позицию.')));
  }
}

StudyNote _bookmark(AnalysisController c) => c.remember(
  c.gameLabel ?? c.opening?.title ?? 'Позиция',
  lines: [if (c.previewLine case final l?) l],
  ply: c.previewPly,
  pinned: true,
);
