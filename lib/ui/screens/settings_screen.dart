import 'package:material_ui/material_ui.dart';
import 'package:provider/provider.dart';

import '../../core/llm/gemini_provider.dart';
import '../../core/llm/llm_provider.dart';
import '../../core/llm/qwen_model_catalog.dart';
import '../../core/settings/app_settings.dart';
import '../../core/masters/lichess_masters.dart';
import '../../core/neural/maia.dart';
import '../../core/settings/secure_key_store.dart';
import '../../state/analysis_controller.dart';
import '../../state/llm_registry.dart';
import '../../state/maia_manager.dart';
import '../../state/model_manager.dart';
import '../theme.dart';

class SettingsScreen extends StatelessWidget {
  const SettingsScreen({super.key});

  @override
  Widget build(BuildContext context) {
    final s = context.watch<AppSettings>();
    return Scaffold(
      appBar: AppBar(title: const Text('Настройки')),
      body: ListView(
        padding: const EdgeInsets.only(bottom: 32),
        children: [
          const _Header('Языковая модель'),
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 16),
            child: SegmentedButton<LlmMode>(
              segments: const [
                ButtonSegment(value: LlmMode.localQwen, icon: Icon(Icons.phone_android), label: Text('На телефоне')),
                ButtonSegment(value: LlmMode.gemini, icon: Icon(Icons.cloud_outlined), label: Text('Gemini')),
                ButtonSegment(value: LlmMode.off, icon: Icon(Icons.rule), label: Text('Без LLM')),
              ],
              selected: {s.llmMode},
              onSelectionChanged: (v) => s.setLlmMode(v.first),
            ),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 8, 16, 4),
            child: Text(switch (s.llmMode) {
              LlmMode.localQwen => 'Оффлайн: квантованная модель работает на телефоне через llama.cpp. Она превращает запрос в задание для Stockfish: какие темы искать и какие ходы проверить. Интернет не нужен после загрузки.',
              LlmMode.gemini => 'Облако: ранжирование и объяснения делает Gemini API по вашему ключу. В сеть уходят только запрос и признаки вариантов (FEN и ходы), Stockfish считает локально.',
              LlmMode.off => 'Варианты ранжируются детерминированно по признакам позиции — быстро и без модели, но объяснения шаблонные.',
            }, style: Theme.of(context).textTheme.bodySmall?.copyWith(color: AppTheme.muted)),
          ),
          if (s.llmMode == LlmMode.localQwen) const _QwenSection(),
          if (s.llmMode == LlmMode.gemini) const _GeminiSection(),
          const _Header('Результаты поиска'),
          _SliderTile(title: 'Сценариев в выдаче', value: s.maxResults, min: 3, max: 8, onChanged: s.setMaxResults),
          if (s.llmMode == LlmMode.localQwen)
            _SliderTile(
              title: 'Кандидатов для локальной модели',
              subtitle: 'Меньше — быстрее ответ на слабом телефоне',
              value: s.localCandidates,
              min: 3,
              max: 12,
              onChanged: s.setLocalCandidates,
            ),
          const _Header('Разбор партии'),
          SwitchListTile(
            key: const Key('game-review-toggle'),
            title: const Text('Разбирать партию в фоне'),
            subtitle: const Text(
              'Когда Stockfish свободен, он один раз считает каждую позицию главной линии: график оценки, точность, '
              'пометки ?!, ? и ??, мгновенный поиск по партии. Останавливается, как только движок нужен для другого.',
            ),
            value: s.gameReview,
            onChanged: s.setGameReview,
          ),
          const _Header('Ходы людей (Maia)'),
          const _MaiaSection(),
          const _Header('Онлайн-данные lichess'),
          SwitchListTile(
            key: const Key('cloud-eval-toggle'),
            title: const Text('Облачная оценка'),
            subtitle: const Text(
              'Готовые глубокие линии из облака lichess, если позицию там уже считали — мгновенно и без нагрузки на телефон. Позиция (FEN) отправляется на lichess.org.',
            ),
            value: s.cloudEval,
            onChanged: s.setCloudEval,
          ),
          SwitchListTile(
            key: const Key('tablebase-toggle'),
            title: const Text('Таблицы эндшпиля'),
            subtitle: const Text(
              'Точный результат при 7 фигурах и меньше, с проверкой «крепостей». Позиция отправляется на tablebase.lichess.ovh.',
            ),
            value: s.tablebase,
            onChanged: s.setTablebase,
          ),
          const _Header('База мастеров lichess'),
          const _LichessSection(),
        ],
      ),
    );
  }
}

class _Header extends StatelessWidget {
  const _Header(this.text);
  final String text;

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.fromLTRB(16, 20, 16, 8),
    child: Text(
      text.toUpperCase(),
      style: Theme.of(context).textTheme.labelMedium?.copyWith(color: AppTheme.accent, letterSpacing: 1.1),
    ),
  );
}

class _QwenSection extends StatelessWidget {
  const _QwenSection();

  @override
  Widget build(BuildContext context) {
    final s = context.watch<AppSettings>();
    final models = context.watch<ModelManager>();
    return RadioGroup<QwenModelSpec>(
      groupValue: s.qwenModel,
      onChanged: (v) => s.setQwenModel(v!),
      child: Column(
        children: [
          for (final spec in QwenModelSpec.values)
            _ModelTile(spec: spec, state: models.stateOf(spec), selected: s.qwenModel == spec),
        ],
      ),
    );
  }
}

class _ModelTile extends StatelessWidget {
  const _ModelTile({required this.spec, required this.state, required this.selected});
  final QwenModelSpec spec;
  final ModelState state;
  final bool selected;

  @override
  Widget build(BuildContext context) {
    final models = context.read<ModelManager>();
    final t = Theme.of(context).textTheme;
    final p = state.progress;
    return Card(
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(AppTheme.radius),
        side: selected ? const BorderSide(color: AppTheme.blue, width: 2.5) : BorderSide.none,
      ),
      child: Padding(
        padding: const EdgeInsets.all(12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Row(
              children: [
                Radio<QwenModelSpec>(value: spec),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(spec.title, style: t.titleSmall),
                      Text(spec.subtitle, style: t.bodySmall?.copyWith(color: AppTheme.muted)),
                    ],
                  ),
                ),
                if (state.installed) const Icon(Icons.check_circle, color: AppTheme.good),
              ],
            ),
            if (p != null) ...[
              const SizedBox(height: 8),
              LinearProgressIndicator(value: p.verifying ? null : p.fraction),
              const SizedBox(height: 4),
              Text(
                p.verifying
                    ? 'Проверка контрольной суммы SHA-256…'
                    : '${(p.received / 1048576).toStringAsFixed(0)} / ${(p.total / 1048576).toStringAsFixed(0)} МБ',
                style: t.labelSmall,
              ),
            ],
            if (state.error != null)
              Padding(
                padding: const EdgeInsets.only(top: 6),
                child: Text(state.error!, style: t.bodySmall?.copyWith(color: AppTheme.bad)),
              ),
            const SizedBox(height: 4),
            Wrap(
              alignment: WrapAlignment.end,
              spacing: 8,
              runSpacing: 4,
              children: [
                if (state.downloading)
                  TextButton(onPressed: () => models.cancel(spec), child: const Text('Пауза'))
                else if (!state.installed)
                  FilledButton.tonalIcon(
                    onPressed: () => models.download(spec),
                    icon: const Icon(Icons.download, size: 18),
                    label: Text(
                      state.partialBytes > 0
                          ? 'Продолжить (${(state.partialBytes * 100 / spec.sizeBytes).round()}%)'
                          : 'Скачать ${spec.sizeLabel}',
                    ),
                  ),
                if (state.installed || state.partialBytes > 0)
                  TextButton(
                    onPressed: state.downloading ? null : () => models.delete(spec),
                    child: const Text('Удалить'),
                  ),
              ],
            ),
          ],
        ),
      ),
    );
  }
}

class _GeminiSection extends StatefulWidget {
  const _GeminiSection();

  @override
  State<_GeminiSection> createState() => _GeminiSectionState();
}

class _GeminiSectionState extends State<_GeminiSection> {
  final _key = TextEditingController();
  bool _hasKey = false;
  bool _obscure = true;
  bool _busy = false;
  String? _message;
  bool _ok = false;

  @override
  void initState() {
    super.initState();
    context.read<ApiKeyStore>().readGeminiKey().then((k) {
      if (mounted) setState(() => _hasKey = k != null);
    });
  }

  @override
  void dispose() {
    _key.dispose();
    super.dispose();
  }

  Future<void> _save() async {
    final key = _key.text.trim();
    if (key.isEmpty) return;
    setState(() {
      _busy = true;
      _message = null;
    });
    final s = context.read<AppSettings>();
    final store = context.read<ApiKeyStore>();
    final error = await GeminiProvider(apiKey: () async => key, model: s.geminiModel).verifyKey(key);
    if (error == null) {
      await store.writeGeminiKey(key);
      _key.clear();
    }
    if (!mounted) return;
    setState(() {
      _busy = false;
      _ok = error == null;
      _hasKey = _hasKey || error == null;
      _message = error ?? 'Ключ проверен и сохранён в защищённом хранилище';
    });
    if (mounted) context.read<LlmRegistry>().refresh();
  }

  Future<void> _delete() async {
    await context.read<ApiKeyStore>().deleteGeminiKey();
    setState(() {
      _hasKey = false;
      _message = 'Ключ удалён';
      _ok = true;
    });
  }

  @override
  Widget build(BuildContext context) {
    final s = context.watch<AppSettings>();
    final t = Theme.of(context).textTheme;
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 8, 16, 0),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          DropdownButtonFormField<String>(
            isExpanded: true,
            initialValue: GeminiProvider.knownModels.contains(s.geminiModel) ? s.geminiModel : null,
            decoration: const InputDecoration(
              labelText: 'Быстрая модель',
              helperText: 'Разбирает запрос, выбирает инструмент, ранжирует варианты',
            ),
            items: [for (final m in GeminiProvider.knownModels) DropdownMenuItem(value: m, child: Text(m))],
            onChanged: (v) => s.setGeminiModel(v!),
          ),
          const SizedBox(height: 12),
          DropdownButtonFormField<String>(
            key: const Key('reasoning-model'),
            isExpanded: true,
            initialValue: s.reasoningModel.isEmpty || GeminiProvider.knownModels.contains(s.reasoningModel)
                ? s.reasoningModel
                : null,
            decoration: const InputDecoration(
              labelText: 'Рассуждающая модель',
              helperText: 'Пишет короткий ответ над карточками; ответ сверяется с данными движка',
            ),
            items: [
              for (final m in GeminiProvider.knownModels) DropdownMenuItem(value: m, child: Text('$m · думает')),
              const DropdownMenuItem(value: '', child: Text('Не писать ответ')),
            ],
            onChanged: (v) => s.setReasoningModel(v ?? ''),
          ),
          SwitchListTile(
            key: const Key('agent-routing'),
            contentPadding: EdgeInsets.zero,
            value: s.agentRouting,
            onChanged: s.setAgentRouting,
            title: const Text('Модель выбирает инструмент'),
            subtitle: const Text(
              'Вызов функций: варианты, «почему нельзя», планы, новинки, мастера. '
              'Явные запросы разбирают правила — без модели.',
            ),
          ),
          const SizedBox(height: 4),
          Row(
            children: [
              Icon(_hasKey ? Icons.lock : Icons.lock_open, size: 16, color: _hasKey ? AppTheme.good : AppTheme.faint),
              const SizedBox(width: 6),
              Expanded(
                child: Text(_hasKey ? 'Ключ сохранён (Keystore/Keychain)' : 'Ключ не задан', style: t.bodySmall),
              ),
              if (_hasKey) TextButton(onPressed: _delete, child: const Text('Удалить ключ')),
            ],
          ),
          const SizedBox(height: 6),
          TextField(
            key: const Key('gemini-key-field'),
            controller: _key,
            obscureText: _obscure,
            autocorrect: false,
            enableSuggestions: false,
            decoration: InputDecoration(
              labelText: _hasKey ? 'Заменить API-ключ' : 'API-ключ Google AI Studio',
              suffixIcon: IconButton(
                icon: Icon(_obscure ? Icons.visibility : Icons.visibility_off),
                onPressed: () => setState(() => _obscure = !_obscure),
              ),
            ),
          ),
          const SizedBox(height: 8),
          FilledButton(
            key: const Key('gemini-save'),
            onPressed: _busy ? null : _save,
            child: _busy
                ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                : const Text('Проверить и сохранить'),
          ),
          if (_message != null)
            Padding(
              padding: const EdgeInsets.only(top: 6),
              child: Text(_message!, style: t.bodySmall?.copyWith(color: _ok ? AppTheme.good : AppTheme.bad)),
            ),
        ],
      ),
    );
  }
}

class _LichessSection extends StatefulWidget {
  const _LichessSection();

  @override
  State<_LichessSection> createState() => _LichessSectionState();
}

class _LichessSectionState extends State<_LichessSection> {
  final _token = TextEditingController();
  bool _hasToken = false;
  bool _busy = false;
  String? _message;
  bool _ok = false;

  @override
  void initState() {
    super.initState();
    context.read<ApiKeyStore>().readLichessToken().then((t) {
      if (mounted) setState(() => _hasToken = t != null && t.isNotEmpty);
    });
  }

  @override
  void dispose() {
    _token.dispose();
    super.dispose();
  }

  Future<void> _save() async {
    final t = _token.text.trim();
    if (t.isEmpty) return;
    final client = context.read<AnalysisController>().masters;
    final store = context.read<ApiKeyStore>();
    setState(() {
      _busy = true;
      _message = null;
    });
    String? error;
    String? user;
    try {
      user = await client?.verifyToken(t);
    } on MastersException catch (e) {
      error = e.message;
    }
    if (error == null) {
      await store.writeLichessToken(t);
      _token.clear();
    }
    if (!mounted) return;
    setState(() {
      _busy = false;
      _ok = error == null;
      _hasToken = _hasToken || error == null;
      _message = error ?? (user == null ? 'Токен сохранён' : 'Токен $user сохранён');
    });
  }

  Future<void> _delete() async {
    await context.read<ApiKeyStore>().deleteLichessToken();
    setState(() {
      _hasToken = false;
      _ok = true;
      _message = 'Токен удалён';
    });
  }

  @override
  Widget build(BuildContext context) {
    final t = Theme.of(context).textTheme;
    return Padding(
      padding: const EdgeInsets.fromLTRB(16, 0, 16, 0),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          Text(
            'Поиск по партиям мастеров идёт через lichess и требует личного токена (lichess.org → '
            'Настройки → API-токены, права не нужны). Токен хранится в Keystore/Keychain.',
            style: t.bodySmall?.copyWith(color: AppTheme.muted),
          ),
          Row(
            children: [
              Icon(
                _hasToken ? Icons.lock : Icons.lock_open,
                size: 16,
                color: _hasToken ? AppTheme.good : AppTheme.faint,
              ),
              const SizedBox(width: 6),
              Expanded(child: Text(_hasToken ? 'Токен сохранён' : 'Токен не задан', style: t.bodySmall)),
              if (_hasToken) TextButton(onPressed: _delete, child: const Text('Удалить')),
            ],
          ),
          TextField(
            key: const Key('lichess-token-field'),
            controller: _token,
            obscureText: true,
            autocorrect: false,
            enableSuggestions: false,
            decoration: InputDecoration(labelText: _hasToken ? 'Заменить токен' : 'Токен lichess'),
          ),
          const SizedBox(height: 8),
          FilledButton(
            key: const Key('lichess-save'),
            onPressed: _busy ? null : _save,
            child: _busy
                ? const SizedBox(width: 16, height: 16, child: CircularProgressIndicator(strokeWidth: 2))
                : const Text('Проверить и сохранить'),
          ),
          if (_message != null)
            Padding(
              padding: const EdgeInsets.only(top: 6),
              child: Text(_message!, style: t.bodySmall?.copyWith(color: _ok ? AppTheme.good : AppTheme.bad)),
            ),
        ],
      ),
    );
  }
}

class _SliderTile extends StatelessWidget {
  const _SliderTile({
    required this.title,
    required this.value,
    required this.min,
    required this.max,
    required this.onChanged,
    this.subtitle,
  });

  final String title;
  final String? subtitle;
  final int value;
  final int min;
  final int max;
  final ValueChanged<int> onChanged;

  @override
  Widget build(BuildContext context) {
    final v = value.clamp(min, max);
    return ListTile(
      title: Row(
        children: [
          Expanded(child: Text(title)),
          Text(
            '$v',
            style: const TextStyle(fontWeight: FontWeight.w700, color: AppTheme.accent),
          ),
        ],
      ),
      subtitle: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          if (subtitle != null) Text(subtitle!, style: Theme.of(context).textTheme.bodySmall),
          Slider(
            value: v.toDouble(),
            min: min.toDouble(),
            max: max.toDouble(),
            divisions: max - min,
            onChanged: (d) => onChanged(d.round()),
          ),
        ],
      ),
    );
  }
}

/// The Maia network: on/off, the rating, and the weights on the phone.
class _MaiaSection extends StatelessWidget {
  const _MaiaSection();

  @override
  Widget build(BuildContext context) {
    final s = context.watch<AppSettings>();
    final maia = context.watch<MaiaManager?>();
    final t = Theme.of(context).textTheme;
    final level = MaiaLevel.nearest(s.maiaRating);
    final installed = maia?.isInstalled(level) ?? false;
    final downloading = maia?.downloading == level;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        SwitchListTile(
          key: const Key('human-moves-toggle'),
          title: const Text('Показывать ходы людей'),
          subtitle: const Text(
            'Нейросеть Maia (обучена на партиях lichess) подсказывает, что сыграл бы человек выбранного рейтинга: '
            'под линиями движка, в разборе ошибки и в сравнении планов. Считает на телефоне.',
          ),
          value: s.humanMoves,
          onChanged: s.setHumanMoves,
        ),
        if (s.humanMoves) ...[
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 4, 16, 0),
            child: Text('Рейтинг', style: t.titleSmall),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(12, 6, 12, 0),
            child: Wrap(
              spacing: 6,
              runSpacing: 6,
              children: [
                for (final l in MaiaLevel.values)
                  ChoiceChip(
                    key: Key('maia-${l.rating}'),
                    label: Text('${l.rating}'),
                    selected: l == level,
                    avatar: (maia?.isInstalled(l) ?? false) && l != level
                        ? const Icon(Icons.download_done, size: 16)
                        : null,
                    onSelected: (_) => s.setMaiaRating(l.rating),
                  ),
              ],
            ),
          ),
          if (maia != null)
            Padding(
              padding: const EdgeInsets.fromLTRB(16, 10, 16, 0),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  if (downloading) ...[LinearProgressIndicator(value: maia.progress), const SizedBox(height: 4)],
                  Row(
                    children: [
                      Expanded(
                        child: Text(
                          installed
                              ? 'Maia ${level.rating} на телефоне (${(level.sizeBytes / 1048576).toStringAsFixed(1)} МБ).'
                              : downloading
                              ? 'Загружаю Maia ${level.rating}…'
                              : 'Сеть скачается при первом использовании: ${(level.sizeBytes / 1048576).toStringAsFixed(1)} МБ с GitHub.',
                          key: const Key('maia-status'),
                          style: t.bodySmall?.copyWith(color: AppTheme.muted),
                        ),
                      ),
                      if (downloading)
                        TextButton(onPressed: maia.cancelDownload, child: const Text('Отмена'))
                      else if (!installed)
                        TextButton(
                          key: const Key('maia-download'),
                          onPressed: () => maia.download(level),
                          child: const Text('Скачать'),
                        )
                      else
                        TextButton(
                          key: const Key('maia-delete'),
                          onPressed: () => maia.delete(level),
                          child: const Text('Удалить'),
                        ),
                    ],
                  ),
                  if (maia.error != null) Text(maia.error!, style: t.bodySmall?.copyWith(color: AppTheme.bad)),
                  const SizedBox(height: 4),
                  Text(
                    'Веса: ${MaiaLevel.source}. Скачиваются с github.com/CSSLab/maia-chess и проверяются по SHA-256.',
                    style: t.labelSmall?.copyWith(color: AppTheme.faint),
                  ),
                ],
              ),
            ),
        ],
      ],
    );
  }
}
