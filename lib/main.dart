import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import 'package:flutter/foundation.dart'
    show LicenseRegistry, LicenseEntryWithLineBreaks;
import 'stable.dart' as stable;
import 'app_settings.dart';
import 'experimental/home.dart' as advanced;
export 'stable.dart' show PhoneCamApp;

Future<void> main() async {
  WidgetsFlutterBinding.ensureInitialized();
  LicenseRegistry.addLicense(() async* {
    yield LicenseEntryWithLineBreaks([
      'TakaCam and Windows virtual camera',
    ], await rootBundle.loadString('THIRD_PARTY_NOTICES.md'));
  });
  final settings = AppSettings();
  await settings.load();
  runApp(
    stable.PhoneCamApp(
      home: const ExperienceHost(),
      settings: settings,
      showLaunch: true,
    ),
  );
}

/// Each network transport opts in separately. ADB always uses the standard
/// backend. Internal channel names stay compatible with previous builds.
class ExperienceHost extends StatefulWidget {
  const ExperienceHost({super.key});

  @override
  State<ExperienceHost> createState() => _ExperienceHostState();
}

class _ExperienceHostState extends State<ExperienceHost> {
  static const _channel = MethodChannel('com.adityavarma.phonecam/control');
  final _advancedTransports = <String>{};
  String _transport = Platform.isAndroid ? 'wifi' : 'adb';
  bool _advanced = false;
  bool _switching = false;
  bool _restoring = true;

  bool _networkTransport(String mode) => mode == 'wifi' || mode == 'wifiDirect';

  @override
  void initState() {
    super.initState();
    _restoreActiveExperience();
  }

  Future<void> _restoreActiveExperience() async {
    try {
      final state = await _channel.invokeMapMethod<String, dynamic>(
        'getExperience',
      );
      if (mounted && state != null) {
        final enabled = state['experimental'] == true;
        final mode =
            '${state['transport'] ?? (enabled ? 'wifiDirect' : _transport)}';
        setState(() {
          if (mode == 'adb' || _networkTransport(mode)) _transport = mode;
          _advanced = enabled && _networkTransport(_transport);
          if (_advanced) _advancedTransports.add(_transport);
        });
      }
    } on PlatformException {
      // A fresh launch uses the standard implementation.
    } on MissingPluginException {
      // Allows layout previews without native plugins.
    } finally {
      if (mounted) setState(() => _restoring = false);
    }
  }

  Future<void> _selectTransport(String mode) async {
    if (_switching || _restoring || mode == _transport) return;
    await _activate(mode, _advancedTransports.contains(mode));
  }

  Future<void> _switchExperience() async {
    if (_switching || _restoring || !_networkTransport(_transport)) return;
    final enabled = !_advanced;
    final transportTitle = _transport == 'wifi' ? 'Wi-Fi' : 'Wi-Fi Direct';
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(
          enabled
              ? 'Enable Advanced mode for $transportTitle?'
              : 'Use standard mode for $transportTitle?',
        ),
        content: Text(
          'Enable Advanced mode on both phone and PC for device discovery and multiple streams. '
          'Switching stops current streams and closes or leaves any app-managed Wi-Fi Direct group. '
          'Your normal Wi-Fi connection stays connected. This choice applies only to $transportTitle.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('Cancel'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: Text(enabled ? 'Enable advanced mode' : 'Use standard mode'),
          ),
        ],
      ),
    );
    if (confirmed != true || !mounted) return;
    await _activate(_transport, enabled);
  }

  Future<void> _activate(String mode, bool enabled) async {
    setState(() => _switching = true);
    var nativeAdvanced = _advanced;
    try {
      // A network change disposes the old roster/sessions before allocating the
      // next backend, so a Direct group cannot leak into the LAN roster.
      if (_advanced && (!enabled || mode != _transport)) {
        await _channel.invokeMethod<void>('setExperimentalEnabled', {
          'enabled': false,
          'mode': mode,
        });
        nativeAdvanced = false;
      }
      if (enabled && !nativeAdvanced) {
        await _channel.invokeMethod<void>('setExperimentalEnabled', {
          'enabled': true,
          'mode': mode,
        });
        nativeAdvanced = true;
      }
      if (!enabled && !_advanced && Platform.isAndroid) {
        await _channel.invokeMethod<void>('setExperimentalEnabled', {
          'enabled': false,
          'mode': mode,
        });
      }
      if (!mounted) return;
      setState(() {
        _transport = mode;
        _advanced = nativeAdvanced;
        if (enabled) {
          _advancedTransports.add(mode);
        } else {
          _advancedTransports.remove(mode);
        }
      });
    } on PlatformException catch (error) {
      if (mounted) {
        // If teardown succeeded but activation failed, show the actual standard
        // backend rather than an advanced screen with a disposed native channel.
        setState(() => _advanced = nativeAdvanced);
        ScaffoldMessenger.of(
          context,
        ).showSnackBar(SnackBar(content: Text(error.message ?? error.code)));
      }
    } on MissingPluginException {
      if (mounted) {
        setState(() => _advanced = nativeAdvanced);
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text('Advanced mode is unavailable in this build.'),
          ),
        );
      }
    } finally {
      if (mounted) setState(() => _switching = false);
    }
  }

  @override
  Widget build(BuildContext context) => Stack(
    children: [
      if (!_restoring && _advanced)
        advanced.HomeScreen(
          key: const ValueKey('advanced'),
          transport: _transport,
          onTransportChanged: _selectTransport,
          onSwitchExperience: _switchExperience,
        )
      else if (!_restoring)
        stable.HomeScreen(
          key: const ValueKey('stable'),
          transport: _transport,
          onTransportChanged: _selectTransport,
          onSwitchExperience: _switchExperience,
        ),
      if (_switching || _restoring) ...[
        const ModalBarrier(dismissible: false, color: Colors.black54),
        Center(
          child: Card(
            child: Padding(
              padding: const EdgeInsets.all(24),
              child: Text(
                _restoring
                    ? 'Restoring connection state…'
                    : 'Switching connection mode…',
              ),
            ),
          ),
        ),
      ],
    ],
  );
}
