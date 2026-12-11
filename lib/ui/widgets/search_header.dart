import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/voice/voice_input.dart';
import '../../state/analysis_controller.dart';
import '../theme.dart';
import 'results_view.dart';

/// The search bar that slides in from the top: scope, query (typed or
/// spoken) and example queries for the chosen scope.
class SearchHeader extends StatefulWidget {
  const SearchHeader({
    super.key,
    required this.controller,
    required this.onSubmit,
    required this.onClose,
  });

  final TextEditingController controller;
  final VoidCallback onSubmit;
  final VoidCallback onClose;

  static const examples = {
    SearchScope.engine: [
      'жертва пешки за атаку на короля',
      'сухой эндшпиль с лишней пешкой',
      'избежать размена ферзей и вскрыть центр',
      'форпост для коня',
      'тактика: вилка или связка',
      'вечный шах',
    ],
    SearchScope.game: [
      'где я упустил жертву за атаку?',
      'упущенная вилка или связка',
      'где можно было вскрыть центр',
      'атака меньшинства',
    ],
    SearchScope.masters: [
      'атака на короля',
      'размен ферзей и лучший эндшпиль',
      'жертва качества',
      'атака меньшинства',
    ],
  };

  static const hints = {
    SearchScope.engine: 'Идея в вариантах движка',
    SearchScope.game: 'Поиск по всей партии',
    SearchScope.masters: 'Партии мастеров',
  };

  @override
  State<SearchHeader> createState() => _SearchHeaderState();
}

class _SearchHeaderState extends State<SearchHeader> {
  bool _listening = false;
  VoiceInput? _voice;

  @override
  void dispose() {
    if (_listening) _voice?.stop();
    super.dispose();
  }

  Future<void> _toggleVoice() async {
    final voice = _voice ??= context.read<VoiceInput>();
    if (_listening) {
      await voice.stop();
      if (mounted) setState(() => _listening = false);
      return;
    }
    final messenger = ScaffoldMessenger.of(context);
    if (!await voice.initialize()) {
      messenger.showSnackBar(const SnackBar(content: Text('Распознавание речи недоступно')));
      return;
    }
    if (!mounted) return;
    setState(() => _listening = true);
    await voice.listen(
      onText: (text, isFinal) {
        if (!mounted) return;
        widget.controller.value = TextEditingValue(
          text: text,
          selection: TextSelection.collapsed(offset: text.length),
        );
        if (isFinal) {
          setState(() => _listening = false);
          if (text.trim().isNotEmpty) widget.onSubmit();
        }
      },
      onDone: () {
        if (mounted) setState(() => _listening = false);
      },
    );
  }

  @override
  Widget build(BuildContext context) {
    final c = context.watch<AnalysisController>();
    final scope = c.scope;
    return Material(
      color: Theme.of(context).scaffoldBackgroundColor,
      child: Column(
        mainAxisSize: MainAxisSize.min,
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(6, 6, 2, 2),
            child: Row(
              children: [
                Expanded(
                  child: ValueListenableBuilder<TextEditingValue>(
                    valueListenable: widget.controller,
                    builder: (context, value, _) => TextField(
                      key: const Key('query-field'),
                      controller: widget.controller,
                      autofocus: true,
                      minLines: 1,
                      maxLines: 3,
                      textInputAction: TextInputAction.search,
                      onSubmitted: (_) => widget.onSubmit(),
                      decoration: InputDecoration(
                        isDense: true,
                        hintText: _listening ? 'Говорите…' : SearchHeader.hints[scope],
                        prefixIcon: PopupMenuButton<SearchScope>(
                          key: const Key('scope-menu'),
                          tooltip: 'Где искать',
                          initialValue: scope,
                          icon: Icon(scopeIcon(scope), color: AppTheme.accent),
                          onSelected: c.setScope,
                          itemBuilder: (_) => [
                            for (final s in SearchScope.values)
                              PopupMenuItem(
                                key: Key('scope-${s.name}'),
                                value: s,
                                child: Row(
                                  children: [
                                    Icon(scopeIcon(s), size: 18),
                                    const SizedBox(width: 10),
                                    Text(SearchHeader.hints[s]!),
                                  ],
                                ),
                              ),
                          ],
                        ),
                        suffixIcon: c.searching
                            ? IconButton(
                                tooltip: 'Остановить',
                                icon: const Icon(Icons.stop_circle_outlined),
                                onPressed: c.cancelSearch,
                              )
                            : value.text.trim().isEmpty || _listening
                                ? IconButton(
                                    key: const Key('voice-button'),
                                    tooltip: 'Голосом',
                                    icon: Icon(_listening ? Icons.graphic_eq : Icons.mic_none,
                                        color: _listening ? AppTheme.bad : null),
                                    onPressed: _toggleVoice,
                                  )
                                : IconButton(
                                    key: const Key('search-button'),
                                    tooltip: 'Найти',
                                    icon: const Icon(Icons.arrow_upward),
                                    onPressed: widget.onSubmit,
                                  ),
                      ),
                    ),
                  ),
                ),
                IconButton(
                  key: const Key('close-search'),
                  tooltip: 'Закрыть',
                  visualDensity: VisualDensity.compact,
                  icon: const Icon(Icons.close, size: 20),
                  onPressed: widget.onClose,
                ),
              ],
            ),
          ),
          SizedBox(
            height: 40,
            child: ListView(
              scrollDirection: Axis.horizontal,
              padding: const EdgeInsets.fromLTRB(6, 2, 6, 4),
              children: [
                for (final e in SearchHeader.examples[scope]!)
                  Padding(
                    padding: const EdgeInsets.only(right: 6),
                    child: ActionChip(
                      visualDensity: VisualDensity.compact,
                      label: Text(e),
                      onPressed: () {
                        widget.controller.text = e;
                        widget.onSubmit();
                      },
                    ),
                  ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}
