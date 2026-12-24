import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:phonecam_link/app_settings.dart';
import 'package:phonecam_link/main.dart';

class _Store implements AppearanceStore {
  @override
  Future<String?> read() async => 'system';
  @override
  Future<void> write(String mode) async {}
}

void main() {
  testWidgets(
    'Android navigation surface and button contrast follow Light Dark and System',
    (t) async {
      debugDefaultTargetPlatformOverride = TargetPlatform.android;
      addTearDown(() => debugDefaultTargetPlatformOverride = null);
      final settings = AppSettings(store: _Store());
      await settings.load();
      await t.pumpWidget(
        PhoneCamApp(
          settings: settings,
          home: const Scaffold(body: Text('Theme test')),
        ),
      );
      await t.pumpAndSettle();
      SystemUiOverlayStyle style() => t
          .widget<AnnotatedRegion<SystemUiOverlayStyle>>(
            find.byKey(const ValueKey('android-system-bars')),
          )
          .value;
      for (final mode in [ThemeMode.light, ThemeMode.dark]) {
        await settings.setThemeMode(mode);
        await t.pumpAndSettle();
        final expected = mode == ThemeMode.dark
            ? Brightness.light
            : Brightness.dark;
        expect(style().systemNavigationBarIconBrightness, expected);
        expect(style().systemNavigationBarContrastEnforced, false);
        final theme = Theme.of(t.element(find.text('Theme test')));
        expect(style().systemNavigationBarColor, theme.scaffoldBackgroundColor);
      }
      await settings.setThemeMode(ThemeMode.system);
      t.platformDispatcher.platformBrightnessTestValue = Brightness.light;
      await t.pumpAndSettle();
      expect(style().systemNavigationBarIconBrightness, Brightness.dark);
      t.platformDispatcher.platformBrightnessTestValue = Brightness.dark;
      await t.pumpAndSettle();
      expect(style().systemNavigationBarIconBrightness, Brightness.light);
      t.platformDispatcher.clearPlatformBrightnessTestValue();
      await t.pumpWidget(const SizedBox());
      settings.dispose();
      debugDefaultTargetPlatformOverride = null;
    },
  );
}
