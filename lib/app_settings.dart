import 'package:flutter/foundation.dart' show defaultTargetPlatform;
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'app_version.dart';
import 'branding.dart';

abstract interface class AppearanceStore {
  Future<String?> read();
  Future<void> write(String mode);
}

class PlatformAppearanceStore implements AppearanceStore {
  static const channel = MethodChannel('dev.aditusan.takacam/settings');
  @override
  Future<String?> read() => channel.invokeMethod<String>('getThemeMode');
  @override
  Future<void> write(String mode) async {
    await channel.invokeMethod<void>('setThemeMode', {'mode': mode});
  }
}

class AppSettings extends ChangeNotifier {
  AppSettings({AppearanceStore? store})
    : _store = store ?? PlatformAppearanceStore();
  final AppearanceStore _store;
  ThemeMode _mode = ThemeMode.system, _saved = ThemeMode.system;
  Future<void>? _writes;
  int _revision = 0;
  bool loaded = false;
  bool _disposed = false;
  ThemeMode get themeMode => _mode;
  void changed() {
    if (!_disposed) notifyListeners();
  }

  @override
  void dispose() {
    _disposed = true;
    super.dispose();
  }

  Future<void> load() async {
    final revision = _revision;
    try {
      final raw = await _store.read();
      final mode =
          ThemeMode.values.where((m) => m.name == raw).firstOrNull ??
          ThemeMode.system;
      if (revision == _revision) _mode = _saved = mode;
    } on PlatformException {
      // A device without saved preferences starts in System mode.
    } on MissingPluginException {
      // Allows UI-only previews without a native settings host.
    }
    loaded = true;
    changed();
  }

  Future<void> setThemeMode(ThemeMode mode) {
    final revision = ++_revision;
    _mode = mode;
    changed();
    final previous = _writes;
    Future<void> persist() async {
      if (previous != null) {
        try {
          await previous;
        } catch (_) {
          /* Continue after a failed save. */
        }
      }
      await _store.write(mode.name);
      _saved = mode;
    }

    final write = persist().onError((Object error, StackTrace stack) {
      if (revision == _revision) {
        _mode = _saved;
        changed();
      }
      Error.throwWithStackTrace(error, stack);
    });
    _writes = write;
    return write;
  }
}

class SettingsScope extends InheritedNotifier<AppSettings> {
  const SettingsScope({
    super.key,
    required AppSettings settings,
    required super.child,
  }) : super(notifier: settings);
  static AppSettings of(BuildContext context) =>
      context.dependOnInheritedWidgetOfExactType<SettingsScope>()!.notifier!;
}

ThemeData cameraTheme(Brightness brightness) => brandTheme(brightness);

class SettingsButton extends StatelessWidget {
  const SettingsButton({super.key});
  @override
  Widget build(BuildContext context) => IconButton(
    tooltip: 'Settings',
    icon: const Icon(Icons.settings_outlined),
    onPressed: () => Navigator.of(
      context,
    ).push<void>(MaterialPageRoute(builder: (_) => const SettingsScreen())),
  );
}

class SettingsScreen extends StatelessWidget {
  const SettingsScreen({super.key});
  Widget section(
    BuildContext context,
    String title,
    IconData icon,
    Widget child,
  ) => Card(
    child: Padding(
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(
                icon,
                size: 21,
                color: Theme.of(context).colorScheme.primary,
              ),
              const SizedBox(width: 10),
              Expanded(
                child: Text(
                  title,
                  style: const TextStyle(
                    fontWeight: FontWeight.w600,
                    fontSize: 17,
                  ),
                ),
              ),
            ],
          ),
          const SizedBox(height: 20),
          child,
        ],
      ),
    ),
  );
  @override
  Widget build(BuildContext context) {
    final settings = SettingsScope.of(context);
    return Scaffold(
      appBar: AppBar(title: const Text('Settings')),
      body: SafeArea(
        child: Align(
          alignment: Alignment.topCenter,
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 1120),
            child: ListView(
              padding: const EdgeInsets.fromLTRB(18, 18, 18, 32),
              children: [
                const BrandHeader(),
                const SizedBox(height: 12),
                section(
                  context,
                  'Appearance',
                  Icons.palette_outlined,
                  Column(
                    crossAxisAlignment: CrossAxisAlignment.stretch,
                    children: [
                      DropdownButtonFormField<ThemeMode>(
                        key: ValueKey(settings.themeMode),
                        initialValue: settings.themeMode,
                        isExpanded: true,
                        decoration: const InputDecoration(labelText: 'Theme'),
                        items: const [
                          DropdownMenuItem(
                            value: ThemeMode.system,
                            child: Text('System'),
                          ),
                          DropdownMenuItem(
                            value: ThemeMode.light,
                            child: Text('Light'),
                          ),
                          DropdownMenuItem(
                            value: ThemeMode.dark,
                            child: Text('Dark'),
                          ),
                        ],
                        onChanged: (value) async {
                          if (value == null) return;
                          try {
                            await settings.setThemeMode(value);
                          } catch (_) {
                            if (context.mounted) {
                              ScaffoldMessenger.of(context).showSnackBar(
                                const SnackBar(
                                  content: Text(
                                    'Could not save the appearance setting.',
                                  ),
                                ),
                              );
                            }
                          }
                        },
                      ),
                      Padding(
                        padding: const EdgeInsets.fromLTRB(12, 5, 12, 0),
                        child: Text(
                          'System follows your device’s appearance.',
                          style: Theme.of(context).textTheme.bodySmall
                              ?.copyWith(
                                color: Theme.of(
                                  context,
                                ).colorScheme.onSurfaceVariant,
                              ),
                        ),
                      ),
                    ],
                  ),
                ),
                const SizedBox(height: 12),
                const BrandDownloads(),
                const SizedBox(height: 12),
                section(
                  context,
                  'Licences',
                  Icons.description_outlined,
                  OutlinedButton.icon(
                    onPressed: () => showLicensePage(
                      context: context,
                      applicationName: appName,
                      applicationIcon: const BrandLogo(size: 48),
                      applicationVersion: appVersion,
                    ),
                    icon: const Icon(Icons.article_outlined),
                    label: const Text('Open source licences'),
                  ),
                ),
                const BrandFooter(),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

/// Modern Android draws the page behind the navigation buttons. Match both the
/// painted surface and button contrast to the selected app theme.
Widget cameraAppBuilder(BuildContext context, Widget? child) {
  final content = child ?? const SizedBox.shrink();
  if (defaultTargetPlatform != TargetPlatform.android) return content;
  final theme = Theme.of(context);
  final background = theme.scaffoldBackgroundColor;
  return AnnotatedRegion<SystemUiOverlayStyle>(
    key: const ValueKey('android-system-bars'),
    value: SystemUiOverlayStyle(
      systemNavigationBarColor: background,
      systemNavigationBarDividerColor: background,
      systemNavigationBarIconBrightness: theme.brightness == Brightness.dark
          ? Brightness.light
          : Brightness.dark,
      systemNavigationBarContrastEnforced: false,
    ),
    child: ColoredBox(
      color: background,
      child: SafeArea(top: false, left: false, right: false, child: content),
    ),
  );
}
