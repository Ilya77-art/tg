import 'package:material_ui/material_ui.dart';

/// Dark "analysis workstation" look inspired by desktop database programs:
/// graphite surfaces, amber accent for engine/AI highlights.
abstract final class AppTheme {
  static const accent = Color(0xFFE0A526);
  static const good = Color(0xFF5DBB63);
  static const bad = Color(0xFFE5534B);
  static const info = Color(0xFF58A6FF);
  static const surface = Color(0xFF1B1F26);
  static const background = Color(0xFF13161B);

  static ThemeData dark() {
    final scheme = ColorScheme.fromSeed(
      seedColor: accent,
      brightness: Brightness.dark,
      surface: surface,
    ).copyWith(primary: accent, secondary: info, error: bad);
    return ThemeData(
      useMaterial3: true,
      colorScheme: scheme,
      scaffoldBackgroundColor: background,
      appBarTheme: const AppBarTheme(
        backgroundColor: background,
        elevation: 0,
        centerTitle: false,
      ),
      cardTheme: CardThemeData(
        color: surface,
        elevation: 0,
        margin: const EdgeInsets.symmetric(horizontal: 12, vertical: 5),
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(12),
          side: BorderSide(color: Colors.white.withValues(alpha: 0.06)),
        ),
      ),
      chipTheme: ChipThemeData(
        side: BorderSide(color: Colors.white.withValues(alpha: 0.12)),
        labelStyle: const TextStyle(fontSize: 12),
        padding: const EdgeInsets.symmetric(horizontal: 4),
      ),
      inputDecorationTheme: InputDecorationTheme(
        filled: true,
        fillColor: surface,
        border: OutlineInputBorder(
          borderRadius: BorderRadius.circular(12),
          borderSide: BorderSide.none,
        ),
      ),
      dividerTheme: DividerThemeData(color: Colors.white.withValues(alpha: 0.07), space: 1),
    );
  }

  /// Monospace-like style for move notation.
  static const notation = TextStyle(
    fontFeatures: [FontFeature.tabularFigures()],
    fontSize: 13.5,
    height: 1.35,
  );

  static Color scoreColor(int score) {
    if (score >= 75) return good;
    if (score >= 50) return accent;
    return Colors.blueGrey.shade300;
  }

  /// Colours of move-assessment glyphs (lichess convention).
  static Color nagColor(int nag) => switch (nag) {
        1 => const Color(0xFF22AC38), // !
        3 => const Color(0xFF168226), // !!
        5 => const Color(0xFFEA45D8), // !?
        6 => const Color(0xFF56B4E9), // ?!
        2 => const Color(0xFFE69F00), // ?
        4 => const Color(0xFFDF5353), // ??
        _ => Colors.white70,
      };
}
