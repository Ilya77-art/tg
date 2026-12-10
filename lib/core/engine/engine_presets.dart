import 'engine_models.dart';

/// Ready-made UCI parameter sets shown in the settings screen.
enum EnginePreset {
  batterySaver('Экономия батареи', 'Быстрый неглубокий расчёт, 1 поток'),
  balanced('Баланс', 'Оптимально для большинства телефонов'),
  deep('Глубокий анализ', 'Максимум потоков и глубины, заметный расход батареи'),
  custom('Свои параметры', 'MultiPV, глубина, потоки и хеш задаются вручную');

  const EnginePreset(this.title, this.description);

  final String title;
  final String description;

  /// Builds the config for this preset. [cores] is the number of logical
  /// processors of the device (Platform.numberOfProcessors).
  EngineConfig config({required int cores, EngineConfig? custom}) {
    final c = cores < 1 ? 1 : cores;
    switch (this) {
      case EnginePreset.batterySaver:
        return const EngineConfig(threads: 1, hashMb: 16, multiPv: 8, depth: 14);
      case EnginePreset.balanced:
        return EngineConfig(
          threads: c >= 4 ? 2 : 1,
          hashMb: 64,
          multiPv: 10,
          depth: 18,
        );
      case EnginePreset.deep:
        return EngineConfig(
          // leave one core for the UI thread / LLM
          threads: (c - 1).clamp(1, 8),
          hashMb: 256,
          multiPv: 15,
          depth: 22,
        );
      case EnginePreset.custom:
        return custom ?? EnginePreset.balanced.config(cores: c);
    }
  }
}

/// Bounds for user-adjustable values.
abstract final class EngineLimits {
  static const minMultiPv = 8;
  static const maxMultiPv = 15;
  static const minDepth = 8;
  static const maxDepth = 30;
  static const minMovetimeMs = 500;
  static const maxMovetimeMs = 60000;
  static const hashOptionsMb = [16, 32, 64, 128, 256, 512];
}
