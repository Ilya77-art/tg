import 'package:material_ui/material_ui.dart';

import '../core/engine/engine_models.dart';

/// Light "notebook" look: paper-grey background, white cards, ink-black
/// outlines and one strong blue. Text in Manrope, big numbers and titles in
/// Unbounded.
abstract final class AppTheme {
  // Palette.
  static const blue = Color(0xFF2438E7);
  static const ink = Color(0xFF111216);
  static const muted = Color(0xFF5A5E6B);
  static const faint = Color(0xFF9A9EAA);
  static const line = Color(0xFFE1E3EA);
  static const grey = Color(0xFFE7E8ED);
  static const peach = Color(0xFFFCE3CB);
  static const orange = Color(0xFFDD8018);
  static const red = Color(0xFFCD3C39);
  static const green = Color(0xFF1F9D55);
  static const surface = Color(0xFFFFFFFF);
  static const background = Color(0xFFF4F5F8);

  // Roles kept from the first version of the app.
  static const accent = blue;
  static const good = green;
  static const bad = red;
  static const info = blue;
  static const warn = orange;

  static const text = 'Manrope';
  static const display = 'Unbounded';

  /// Outline of buttons, tiles and the evaluation bar.
  static const outline = BorderSide(color: ink, width: 2.5);
  static const radius = 20.0;

  static ThemeData light() {
    final scheme = ColorScheme.fromSeed(seedColor: blue, brightness: Brightness.light).copyWith(
      primary: blue,
      onPrimary: Colors.white,
      secondary: blue,
      surface: surface,
      onSurface: ink,
      onSurfaceVariant: muted,
      outline: ink,
      outlineVariant: line,
      error: red,
      surfaceContainerLowest: surface,
      surfaceContainerLow: surface,
      surfaceContainer: surface,
      surfaceContainerHigh: surface,
      surfaceContainerHighest: grey,
    );
    final base = ThemeData(
      useMaterial3: true,
      colorScheme: scheme,
      fontFamily: text,
      scaffoldBackgroundColor: background,
      appBarTheme: const AppBarTheme(
        backgroundColor: background,
        foregroundColor: ink,
        elevation: 0,
        scrolledUnderElevation: 0,
        centerTitle: false,
        titleTextStyle: TextStyle(fontFamily: display, fontWeight: FontWeight.w700, fontSize: 22, color: ink),
      ),
      cardTheme: CardThemeData(
        color: surface,
        elevation: 0,
        margin: const EdgeInsets.symmetric(horizontal: 16, vertical: 6),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(radius)),
      ),
      chipTheme: ChipThemeData(
        backgroundColor: grey,
        selectedColor: blue,
        side: BorderSide.none,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(14)),
        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 8),
        labelStyle: const TextStyle(fontFamily: text, fontSize: 16, fontWeight: FontWeight.w600, color: ink),
        secondaryLabelStyle: const TextStyle(
          fontFamily: text,
          fontSize: 16,
          fontWeight: FontWeight.w700,
          color: Colors.white,
        ),
        checkmarkColor: Colors.white,
      ),
      filledButtonTheme: FilledButtonThemeData(
        style: FilledButton.styleFrom(
          backgroundColor: blue,
          foregroundColor: Colors.white,
          minimumSize: const Size(64, 56),
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(radius)),
          textStyle: const TextStyle(fontFamily: display, fontWeight: FontWeight.w700, fontSize: 17),
        ),
      ),
      outlinedButtonTheme: OutlinedButtonThemeData(
        style: OutlinedButton.styleFrom(
          foregroundColor: ink,
          minimumSize: const Size(56, 52),
          side: outline,
          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(radius)),
          textStyle: const TextStyle(fontFamily: text, fontWeight: FontWeight.w800, fontSize: 17),
        ),
      ),
      textButtonTheme: TextButtonThemeData(
        style: TextButton.styleFrom(
          foregroundColor: blue,
          textStyle: const TextStyle(fontFamily: text, fontWeight: FontWeight.w700, fontSize: 16),
        ),
      ),
      iconButtonTheme: IconButtonThemeData(style: IconButton.styleFrom(foregroundColor: ink)),
      inputDecorationTheme: InputDecorationTheme(
        filled: true,
        fillColor: surface,
        hintStyle: const TextStyle(color: faint, fontWeight: FontWeight.w500),
        contentPadding: const EdgeInsets.symmetric(horizontal: 18, vertical: 16),
        border: OutlineInputBorder(borderRadius: BorderRadius.circular(radius), borderSide: outline),
        enabledBorder: OutlineInputBorder(borderRadius: BorderRadius.circular(radius), borderSide: outline),
        focusedBorder: OutlineInputBorder(
          borderRadius: BorderRadius.circular(radius),
          borderSide: const BorderSide(color: blue, width: 2.5),
        ),
      ),
      bottomSheetTheme: const BottomSheetThemeData(
        backgroundColor: surface,
        surfaceTintColor: Colors.transparent,
        showDragHandle: true,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.vertical(top: Radius.circular(28))),
      ),
      dialogTheme: DialogThemeData(
        backgroundColor: surface,
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(radius)),
      ),
      snackBarTheme: SnackBarThemeData(
        backgroundColor: ink,
        contentTextStyle: const TextStyle(
          fontFamily: text,
          color: Colors.white,
          fontSize: 16,
          fontWeight: FontWeight.w600,
        ),
        actionTextColor: const Color(0xFF9DA8FF),
        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(16)),
      ),
      switchTheme: SwitchThemeData(
        trackColor: WidgetStateProperty.resolveWith((s) => s.contains(WidgetState.selected) ? blue : grey),
        thumbColor: const WidgetStatePropertyAll(Colors.white),
        trackOutlineColor: const WidgetStatePropertyAll(Colors.transparent),
      ),
      dividerTheme: const DividerThemeData(color: line, space: 1),
      listTileTheme: const ListTileThemeData(
        iconColor: ink,
        titleTextStyle: TextStyle(fontFamily: text, fontSize: 18, fontWeight: FontWeight.w700, color: ink),
        subtitleTextStyle: TextStyle(fontFamily: text, fontSize: 15, color: muted),
      ),
      progressIndicatorTheme: const ProgressIndicatorThemeData(color: blue, linearTrackColor: grey),
      iconTheme: const IconThemeData(size: 26, color: ink),
    );
    final sized = Typography.englishLike2021
        .merge(base.textTheme)
        .apply(fontSizeFactor: textScale, fontFamily: text, bodyColor: ink, displayColor: ink);
    return base.copyWith(
      textTheme: sized.copyWith(
        headlineLarge: sized.headlineLarge?.copyWith(fontFamily: display, fontWeight: FontWeight.w700),
        headlineMedium: sized.headlineMedium?.copyWith(fontFamily: display, fontWeight: FontWeight.w700),
        headlineSmall: sized.headlineSmall?.copyWith(fontFamily: display, fontWeight: FontWeight.w700),
        titleLarge: sized.titleLarge?.copyWith(fontFamily: display, fontWeight: FontWeight.w700),
      ),
    );
  }

  /// Text size factor over Material defaults.
  static const textScale = 1.12;

  // Type scale used by the screens.
  static TextStyle big(double size, {Color color = ink, FontWeight weight = FontWeight.w700}) => TextStyle(
    fontFamily: display,
    fontWeight: weight,
    fontSize: size,
    color: color,
    height: 1.1,
    fontFeatures: const [FontFeature.tabularFigures()],
  );

  static TextStyle body(double size, {Color color = ink, FontWeight weight = FontWeight.w500, double height = 1.35}) =>
      TextStyle(fontFamily: text, fontSize: size, color: color, fontWeight: weight, height: height);

  /// Move notation.
  static const notation = TextStyle(
    fontFamily: text,
    fontFeatures: [FontFeature.tabularFigures()],
    fontSize: 19,
    fontWeight: FontWeight.w600,
    height: 1.35,
    color: ink,
  );

  /// Upper-case label above a card title («ХОД 6 · В ПАРТИИ 6. d4»).
  static const overline = TextStyle(
    fontFamily: text,
    fontSize: 14,
    fontWeight: FontWeight.w800,
    letterSpacing: 0.6,
    color: blue,
  );

  /// «+0,71»: evaluation with a decimal comma, as written in Russian.
  static String eval(EngineScore s) => s.format().replaceAll('.', ',');

  /// Pawns with a decimal comma: «0,4».
  static String pawns(int cp) =>
      (cp.abs() / 100).toStringAsFixed(cp.abs() >= 1000 ? 0 : (cp.abs() >= 100 ? 1 : 2)).replaceAll('.', ',');

  static Color scoreColor(int score) {
    if (score >= 75) return blue;
    if (score >= 50) return orange;
    return faint;
  }

  /// Colours of move-assessment glyphs.
  static Color nagColor(int nag) => switch (nag) {
    1 => const Color(0xFF22AC38), // !
    3 => const Color(0xFF168226), // !!
    5 => blue, // !?
    6 => orange, // ?!
    2 => const Color(0xFFE0611B), // ?
    4 => red, // ??
    _ => muted,
  };

  /// Arrow colour of an engine move by how much worse than the best it is.
  static Color arrowFor(int lossCp) => switch (lossCp) {
    <= 25 => const Color(0xDD2438E7),
    <= 120 => const Color(0xDDDD8018),
    _ => const Color(0xCCCD3C39),
  };
}
