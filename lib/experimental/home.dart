import '../camera_workspace.dart';
import 'dart:async';

import '../camera_settings.dart';

import 'package:flutter/foundation.dart';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:qr_flutter/qr_flutter.dart';

import '../advanced_mode_control.dart';
import '../branding.dart';
import '../app_settings.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const PhoneCamApp());
}

class PhoneCamApp extends StatefulWidget {
  const PhoneCamApp({
    super.key,
    this.home,
    this.settings,
    this.showLaunch = false,
  });
  final Widget? home;
  final AppSettings? settings;
  final bool showLaunch;
  @override
  State<PhoneCamApp> createState() => _PhoneCamAppState();
}

class _PhoneCamAppState extends State<PhoneCamApp> {
  late final settings = widget.settings ?? AppSettings();
  @override
  void initState() {
    super.initState();
    if (!settings.loaded) unawaited(settings.load());
  }

  @override
  void dispose() {
    if (widget.settings == null) settings.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final page = widget.home ?? const HomeScreen();
    return SettingsScope(
      settings: settings,
      child: ListenableBuilder(
        listenable: settings,
        builder: (context, _) => MaterialApp(
          title: appName,
          debugShowCheckedModeBanner: false,
          theme: cameraTheme(Brightness.light),
          darkTheme: cameraTheme(Brightness.dark),
          themeMode: settings.themeMode,
          builder: cameraAppBuilder,
          home: widget.showLaunch ? BrandLaunch(child: page) : page,
        ),
      ),
    );
  }
}

class NativeBridge {
  static const _channel = MethodChannel(
    'com.adityavarma.phonecam/experimental',
  );

  Future<Map<String, dynamic>> invoke(
    String method, [
    Map<String, dynamic>? arguments,
  ]) async {
    final value = await _channel.invokeMethod<dynamic>(method, arguments);
    if (value is Map) {
      if (value['ok'] == false) {
        throw PlatformException(
          code: 'camera_settings',
          message: '${value['error'] ?? 'Settings rejected'}',
        );
      }
      return value.map((key, value) => MapEntry('$key', value));
    }
    return <String, dynamic>{'ok': value == true};
  }

  Future<List<Map<String, dynamic>>> list(String method) async {
    final value = await _channel.invokeMethod<dynamic>(method);
    if (value is! List) return const [];
    return value
        .whereType<Map>()
        .map((entry) => entry.map((key, value) => MapEntry('$key', value)))
        .toList();
  }
}

enum LinkMode { adb, wifi, wifiDirect }

extension LinkModeUi on LinkMode {
  String get title => switch (this) {
    LinkMode.adb => 'USB · ADB',
    LinkMode.wifi => 'Wi-Fi',
    LinkMode.wifiDirect => 'Wi-Fi Direct',
  };

  String get nativeValue => name;
}

enum WifiDirectRole { pcHost, androidHost }

extension WifiDirectRoleUi on WifiDirectRole {
  String get nativeValue => switch (this) {
    WifiDirectRole.pcHost => 'pcHost',
    WifiDirectRole.androidHost => 'androidHost',
  };
}

enum StreamOrientation {
  landscape,
  portraitRight,
  landscapeFlipped,
  portraitLeft,
}

extension StreamOrientationUi on StreamOrientation {
  String get title => switch (this) {
    StreamOrientation.landscape => 'Landscape',
    StreamOrientation.portraitRight => 'Portrait · right',
    StreamOrientation.landscapeFlipped => 'Landscape · flipped',
    StreamOrientation.portraitLeft => 'Portrait · left',
  };
}

class HomeScreen extends StatefulWidget {
  const HomeScreen({
    super.key,
    this.onSwitchExperience,
    this.transport,
    this.onTransportChanged,
  });
  final Future<void> Function()? onSwitchExperience;
  final String? transport;
  final Future<void> Function(String)? onTransportChanged;

  @override
  State<HomeScreen> createState() => _HomeScreenState();
}

class _HomeScreenState extends State<HomeScreen> {
  static const _resolutions = <String, String>{
    '1280x720': 'HD · 720p',
    '1920x1080': 'FHD · 1080p',
    '3840x2160': 'UHD · 2160p',
  };
  static const _frameRates = [24, 30, 60, 120];
  static const _bitrates = [4, 6, 8, 10, 12, 16, 24, 32, 50];

  final _bridge = NativeBridge();
  final _hostController = TextEditingController(text: 'auto');
  final _directSsidController = TextEditingController();
  final _directPassphraseController = TextEditingController();
  Timer? _poll;
  bool _refreshInProgress = false;
  bool _settingsApplying = false;
  bool _pipelineApplying = false;
  bool get _settingsLocked => _settingsApplying || _pipelineApplying;
  int _settingsRevision = 0;
  int _contextGeneration = 0;
  bool _groupRefreshInProgress = false;
  bool _groupRosterLoaded = false;
  String? _actionError;
  bool _manualGroupRefresh = false;
  bool _busy = false;
  bool _experienceSwitchInProgress = false;
  bool _wifiDirectPreparing = false;
  bool _wifiDirectActive = false;
  bool? _wifiDirectSupported;
  bool _running = false;
  bool _connected = false;
  bool _mirror = false;
  String _status = 'Ready';
  String _settingsNotice = '';
  String _address = '—';
  String _cameraId = '';
  String _focusMode = 'continuous';
  String _decoderId = 'auto';
  String _wifiDirectStatus = 'Wi-Fi Direct inactive';
  DateTime _lastGroupRefresh = DateTime.fromMillisecondsSinceEpoch(0);
  final Set<String> _groupDeviceActions = <String>{};
  String? _selectedGroupCameraAddress;
  LinkMode _mode = LinkMode.wifiDirect;
  WifiDirectRole _wifiDirectRole = WifiDirectRole.pcHost;
  StreamOrientation _orientation = StreamOrientation.landscape;
  int _width = 1920;
  int _height = 1080;
  int _bitrate = 6;
  int _fps = 30;
  int _frames = 0;
  int _kbps = 0;
  List<Map<String, dynamic>> _cameras = const [];
  List<Map<String, dynamic>> _decoders = const [];
  List<Map<String, dynamic>> _groupDevices = const [];

  bool get _android => defaultTargetPlatform == TargetPlatform.android;
  bool get _active => _android ? _running : _connected;
  String get _profileToken => '${_width}x$_height@$_fps';

  @override
  void initState() {
    super.initState();
    if (_android) {
      _mode = LinkMode.wifiDirect;
      _wifiDirectRole = WifiDirectRole.androidHost;
    }
    if (widget.transport != null) {
      _mode = LinkMode.values.firstWhere(
        (mode) => mode.name == widget.transport,
      );
      _hostController.text = _mode == LinkMode.adb ? '127.0.0.1' : 'auto';
    }
    _refresh();
    _poll = Timer.periodic(const Duration(seconds: 2), (_) => _refresh());
  }

  @override
  void didUpdateWidget(covariant HomeScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.transport != null && widget.transport != oldWidget.transport) {
      _mode = LinkMode.values.firstWhere(
        (mode) => mode.name == widget.transport,
      );
      _hostController.text = _mode == LinkMode.adb ? '127.0.0.1' : 'auto';
      _contextGeneration++;
      _groupRefreshInProgress = false;
      _manualGroupRefresh = false;
      _groupDevices = const [];
      _groupRosterLoaded = false;
      _selectedGroupCameraAddress = null;
      _lastGroupRefresh = DateTime.fromMillisecondsSinceEpoch(0);
      unawaited(_refresh());
    }
  }

  Future<void> _switchExperience() async {
    final switchExperience = widget.onSwitchExperience;
    if (switchExperience == null || _busy) return;
    _poll?.cancel();
    setState(() => _experienceSwitchInProgress = true);
    try {
      await switchExperience();
    } finally {
      if (mounted) {
        setState(() => _experienceSwitchInProgress = false);
        _poll = Timer.periodic(const Duration(seconds: 2), (_) => _refresh());
      }
    }
  }

  @override
  void dispose() {
    _poll?.cancel();
    _hostController.dispose();
    _directSsidController.dispose();
    _directPassphraseController.dispose();
    super.dispose();
  }

  Future<void> _refresh() async {
    if (_settingsApplying ||
        _refreshInProgress ||
        _busy ||
        _experienceSwitchInProgress) {
      return;
    }
    _refreshInProgress = true;
    final settingsRevision = _settingsRevision;
    final generation = _contextGeneration;
    try {
      final state = await _bridge.invoke('getState', {
        'mode': _mode.nativeValue,
      });
      final cameras = await _bridge.list('listCameras');
      final decoders = !_android && _decoders.isEmpty
          ? await _bridge.list('listDecoders')
          : _decoders;
      if (!mounted ||
          settingsRevision != _settingsRevision ||
          _settingsApplying ||
          generation != _contextGeneration) {
        return;
      }
      setState(() {
        _cameras = CameraProfile.explicitCameras(cameras);
        _decoders = decoders;
        _running = state['running'] == true;
        _pipelineApplying =
            state['settingsApplying'] == true &&
            (_android ? state['running'] == true : state['connected'] == true);
        _connected = state['connected'] == true;
        _settingsNotice = '${state['settingsNotice'] ?? ''}';
        if (_android && _running) {
          final activeMode = '${state['mode'] ?? ''}';
          _mode = LinkMode.values.firstWhere(
            (value) => value.nativeValue == activeMode,
            orElse: () => _mode,
          );
        }
        _status = '${state['status'] ?? (_active ? 'Streaming' : 'Ready')}';
        _address = '${state['address'] ?? '—'}';
        _frames = (state['frames'] as num?)?.toInt() ?? 0;
        _kbps = (state['kbps'] as num?)?.toInt() ?? 0;
        _wifiDirectStatus =
            '${state['wifiDirectStatus'] ?? 'Wi-Fi Direct inactive'}';
        _wifiDirectActive = state['wifiDirectActive'] == true;
        if (_android &&
            (state['wifiDirectRole'] == 'pcHost' ||
                state['wifiDirectRole'] == 'androidHost')) {
          _wifiDirectRole = state['wifiDirectRole'] == 'pcHost'
              ? WifiDirectRole.pcHost
              : WifiDirectRole.androidHost;
        }
        if (state.containsKey('wifiDirectSupported')) {
          _wifiDirectSupported = state['wifiDirectSupported'] as bool?;
        }
        final ssid = '${state['wifiDirectSsid'] ?? ''}';
        final passphrase = '${state['wifiDirectPassphrase'] ?? ''}';
        final ownsDisplayedCredentials =
            (_android && _wifiDirectRole == WifiDirectRole.androidHost) ||
            (!_android && _wifiDirectRole == WifiDirectRole.pcHost);
        if (ownsDisplayedCredentials) {
          if (ssid.isNotEmpty) _directSsidController.text = ssid;
          if (passphrase.isNotEmpty) {
            _directPassphraseController.text = passphrase;
          }
        }
        if (_active) {
          _width = (state['width'] as num?)?.toInt() ?? _width;
          _height = (state['height'] as num?)?.toInt() ?? _height;
          _fps = (state['fps'] as num?)?.toInt() ?? _fps;
          _bitrate =
              ((state['bitrate'] as num?)?.toInt() ?? _bitrate * 1000000) ~/
              1000000;
          _mirror = state['mirror'] == true;
          final orientation = '${state['orientation'] ?? ''}';
          _orientation = StreamOrientation.values.firstWhere(
            (value) => value.name == orientation,
            orElse: () => _orientation,
          );
        }
        final selected = '${state['cameraId'] ?? ''}';
        if (_active && selected.isNotEmpty) _cameraId = selected;
        _selectDefaultCameraIfNeeded();
        _normalizeSettings();
      });
      if (_mode == LinkMode.wifi ||
          (_mode == LinkMode.wifiDirect && _wifiDirectActive)) {
        unawaited(_refreshGroupDevices());
      }
    } on PlatformException catch (error) {
      if (mounted) setState(() => _actionError = error.message ?? error.code);
    } on MissingPluginException {
      if (mounted) setState(() => _status = 'Native bridge unavailable');
    } finally {
      _refreshInProgress = false;
    }
  }

  List<Map<String, dynamic>> _mapList(dynamic value) {
    if (value is! List) return const [];
    return value
        .whereType<Map>()
        .map((entry) => entry.map((key, value) => MapEntry('$key', value)))
        .toList();
  }

  bool get _ownsWifiDirectGroup =>
      (_android && _wifiDirectRole == WifiDirectRole.androidHost) ||
      (!_android && _wifiDirectRole == WifiDirectRole.pcHost);

  Future<void> _refreshGroupDevices({bool force = false}) async {
    if ((_mode != LinkMode.wifi && _mode != LinkMode.wifiDirect) ||
        (_mode == LinkMode.wifiDirect && !_wifiDirectActive) ||
        _groupRefreshInProgress ||
        _experienceSwitchInProgress ||
        _busy) {
      return;
    }
    final now = DateTime.now();
    if (!force && now.difference(_lastGroupRefresh).inSeconds < 6) {
      return;
    }
    _lastGroupRefresh = now;
    final generation = _contextGeneration;
    if (mounted) {
      setState(() {
        _groupRefreshInProgress = true;
        _manualGroupRefresh = force;
      });
    }
    try {
      final response = await _bridge.invoke('discoverGroupDevices', {
        'mode': _mode.nativeValue,
        'groupId': _mode == LinkMode.wifi
            ? '@phonecam-lan'
            : _directSsidController.text.trim(),
        'groupOwner': _mode == LinkMode.wifiDirect && _ownsWifiDirectGroup,
        'controlPort': 27183,
        'videoPort': 27184,
        'width': _width,
        'height': _height,
        'bitrate': _bitrate * 1000000,
        'fps': _fps,
        'orientation': _orientation.name,
        'mirror': _mirror,
        'decoderId': _decoderId,
        'wifiDirectRole': _wifiDirectRole.nativeValue,
        'wifiDirectSsid': _directSsidController.text.trim(),
        'wifiDirectPassphrase': _directPassphraseController.text,
      });
      final devices = _mapList(response['devices']);
      if (!mounted || generation != _contextGeneration) return;
      setState(() {
        _groupDevices = devices;
        _groupRosterLoaded = true;
        if (!_android) {
          for (final device in devices) {
            if (device['selected'] == true) {
              _selectedGroupCameraAddress = '${device['address'] ?? ''}';
              break;
            }
          }
        }
      });
    } on PlatformException catch (error) {
      if (mounted) setState(() => _actionError = error.message ?? error.code);
    } finally {
      if (mounted && generation == _contextGeneration) {
        setState(() {
          _groupRefreshInProgress = false;
          _manualGroupRefresh = false;
        });
      }
    }
  }

  void _selectDefaultCameraIfNeeded() {
    if (_cameras.isEmpty ||
        _cameras.any((camera) => '${camera['id']}' == _cameraId)) {
      return;
    }
    final usable = _cameras
        .where((camera) => CameraProfile.fromCamera(camera).isNotEmpty)
        .toList();
    if (usable.isEmpty) return;
    final rear = usable.where((camera) => camera['facing'] == 'rear');
    final choices = rear.isNotEmpty ? rear : usable;
    final preferred = choices.reduce((a, b) {
      final aScale = ((a['opticalScale'] as num?)?.toDouble() ?? 1.0);
      final bScale = ((b['opticalScale'] as num?)?.toDouble() ?? 1.0);
      return (aScale - 1).abs() <= (bScale - 1).abs() ? a : b;
    });
    _cameraId = '${preferred['id']}';
  }

  Map<String, dynamic>? get _selectedCamera {
    for (final camera in _cameras) {
      if ('${camera['id']}' == _cameraId) return camera;
    }
    return null;
  }

  List<CameraProfile> get _profiles =>
      CameraProfile.fromCamera(_selectedCamera);

  bool get _profileSupported => _selectedCamera == null
      ? _cameras.isEmpty
      : _profiles.any((profile) => profile.token == _profileToken);

  Map<String, String> get _availableResolutions {
    if (_selectedCamera == null) return _resolutions;
    final sizes = _profiles.map((mode) => mode.size).toSet();
    return {
      for (final entry in _resolutions.entries)
        if (sizes.contains(entry.key)) entry.key: entry.value,
    };
  }

  List<int> get _availableFrameRates => _selectedCamera == null
      ? _frameRates
      : (_profiles
            .where((m) => m.width == _width && m.height == _height)
            .map((m) => m.fps)
            .toSet()
            .toList()
          ..sort());

  void _normalizeSettings() {
    final selected = CameraProfile.select(_profiles, _width, _height, _fps);
    if (selected == null) return;
    if (selected.token != _profileToken) {
      _status =
          'Adjusted to ${selected.width} × ${selected.height} at ${selected.fps} fps for this lens';
      _width = selected.width;
      _height = selected.height;
      _fps = selected.fps;
    }
  }

  Future<void> _startOrConnect() async {
    if (_android && !_profileSupported) {
      setState(() {
        _status = 'Selected lens does not support $_profileToken';
      });
      return;
    }
    if (_busy) return;
    var refreshAfter = false;
    setState(() {
      _busy = true;
      _status = _android ? 'Starting camera…' : 'Connecting…';
    });
    try {
      final result = await _bridge.invoke(_android ? 'start' : 'connect', {
        'mode': _mode.nativeValue,
        'host': _hostController.text.trim(),
        'controlPort': 27183,
        'videoPort': 27184,
        'width': _width,
        'height': _height,
        'bitrate': _bitrate * 1000000,
        'fps': _fps,
        'cameraId': _cameraId,
        'orientation': _orientation.name,
        'mirror': _mirror,
        'decoderId': _decoderId,
        'wifiDirectRole': _wifiDirectRole.nativeValue,
        'wifiDirectSsid': _directSsidController.text.trim(),
        'wifiDirectPassphrase': _directPassphraseController.text,
      });
      if (!mounted) return;
      setState(() => _status = '${result['message'] ?? 'Starting…'}');
      refreshAfter = true;
    } on PlatformException catch (error) {
      if (mounted) setState(() => _actionError = error.message ?? error.code);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
    if (refreshAfter) await _refresh();
  }

  Future<void> _stopOrDisconnect() async {
    setState(() => _busy = true);
    try {
      await _bridge.invoke(_android ? 'stop' : 'disconnect');
      await _refresh();
    } on PlatformException catch (error) {
      if (mounted) setState(() => _actionError = error.message ?? error.code);
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _prepareTransport({bool recreate = false}) async {
    if (mounted) setState(() => _wifiDirectPreparing = true);
    try {
      final result = await _bridge
          .invoke('prepareTransport', {
            'mode': _mode.nativeValue,
            'recreate': recreate,
            'wifiDirectRole': _wifiDirectRole.nativeValue,
            'wifiDirectSsid': _directSsidController.text.trim(),
            'wifiDirectPassphrase': _directPassphraseController.text,
          })
          .timeout(
            Duration(
              seconds:
                  !_android && _wifiDirectRole == WifiDirectRole.androidHost
                  ? 35
                  : 8,
            ),
          );
      if (mounted) {
        setState(() => _status = '${result['message'] ?? 'Transport ready'}');
        unawaited(_refresh());
        unawaited(_refreshGroupDevices(force: true));
      }
    } on TimeoutException {
      if (mounted) {
        setState(() {
          _status = 'Windows took too long to start the Wi-Fi Direct check';
          _wifiDirectStatus = _status;
        });
      }
    } on PlatformException catch (error) {
      if (mounted) setState(() => _actionError = error.message ?? error.code);
    } finally {
      if (mounted) setState(() => _wifiDirectPreparing = false);
    }
  }

  Future<void> _scanPcWifiDirectQr() async {
    if (mounted) setState(() => _wifiDirectPreparing = true);
    try {
      final result = await _bridge.invoke('scanWifiDirectQr');
      if (mounted) {
        setState(() {
          _status = '${result['message'] ?? 'Connected to the PC group'}';
          _wifiDirectStatus = _status;
          _wifiDirectActive = result['ok'] == true;
        });
        unawaited(_refreshGroupDevices(force: true));
      }
    } on PlatformException catch (error) {
      if (mounted) setState(() => _actionError = error.message ?? error.code);
    } finally {
      if (mounted) setState(() => _wifiDirectPreparing = false);
    }
  }

  Future<void> _leaveWifiDirectGroup() async {
    if (_wifiDirectPreparing) return;
    setState(() => _wifiDirectPreparing = true);
    try {
      final result = await _bridge.invoke('leaveWifiDirectGroup', {
        'mode': _mode.nativeValue,
        'groupId': _mode == LinkMode.wifi
            ? '@phonecam-lan'
            : _directSsidController.text.trim(),
        'groupOwner': _mode == LinkMode.wifiDirect && _ownsWifiDirectGroup,
      });
      if (mounted) {
        setState(() {
          _status = '${result['message'] ?? 'Left Wi-Fi Direct group'}';
          _wifiDirectActive = false;
          _groupDevices = const [];
          _groupRosterLoaded = false;
          _selectedGroupCameraAddress = null;
          _directSsidController.clear();
          _directPassphraseController.clear();
        });
      }
    } on PlatformException catch (error) {
      if (mounted) setState(() => _actionError = error.message ?? error.code);
    } finally {
      if (mounted) setState(() => _wifiDirectPreparing = false);
    }
  }

  Map<String, dynamic> _groupStreamArguments(Map<String, dynamic> device) => {
    'mode': _mode.nativeValue,
    'deviceId': '${device['deviceId'] ?? ''}',
    'address': '${device['address'] ?? ''}',
    'controlPort': 27183,
    'videoPort': 27184,
    'width': _width,
    'height': _height,
    'bitrate': _bitrate * 1000000,
    'fps': _fps,
    'orientation': _orientation.name,
    'mirror': _mirror,
    'decoderId': _decoderId,
    'wifiDirectRole': _wifiDirectRole.nativeValue,
    'wifiDirectSsid': _directSsidController.text.trim(),
    'wifiDirectPassphrase': _directPassphraseController.text,
  };

  Future<void> _connectGroupDevice(Map<String, dynamic> device) async {
    final address = '${device['address'] ?? ''}';
    if (address.isEmpty || _groupDeviceActions.contains(address)) return;
    setState(() {
      _groupDeviceActions.add(address);
      _actionError = null;
    });
    try {
      final result = await _bridge.invoke(
        'connectGroupDevice',
        _groupStreamArguments(device),
      );
      if (mounted) {
        setState(() {
          _status = '${result['message'] ?? 'Stream connected'}';
          if (!_android && _selectedGroupCameraAddress == null) {
            _selectedGroupCameraAddress = address;
          }
        });
      }
      await _refreshGroupDevices(force: true);
      await _refresh();
    } on PlatformException catch (error) {
      if (mounted) setState(() => _actionError = error.message ?? error.code);
    } finally {
      if (mounted) setState(() => _groupDeviceActions.remove(address));
    }
  }

  Future<void> _disconnectGroupDevice(Map<String, dynamic> device) async {
    final address = '${device['address'] ?? ''}';
    if (address.isEmpty || _groupDeviceActions.contains(address)) return;
    setState(() {
      _groupDeviceActions.add(address);
      _actionError = null;
    });
    try {
      final result = await _bridge.invoke(
        'disconnectGroupDevice',
        _groupStreamArguments(device),
      );
      if (mounted) {
        setState(() {
          _status = '${result['message'] ?? 'Stream disconnected'}';
          if (_selectedGroupCameraAddress == address) {
            _selectedGroupCameraAddress = null;
          }
        });
      }
      await _refreshGroupDevices(force: true);
      await _refresh();
    } on PlatformException catch (error) {
      if (mounted) setState(() => _actionError = error.message ?? error.code);
    } finally {
      if (mounted) setState(() => _groupDeviceActions.remove(address));
    }
  }

  Future<void> _selectGroupCamera(Map<String, dynamic> device) async {
    if (_android) return;
    final address = '${device['address'] ?? ''}';
    try {
      await _bridge.invoke('selectGroupDevice', {'address': address});
      if (mounted) {
        setState(() {
          _selectedGroupCameraAddress = address;
          _status =
              '${device['name'] ?? 'Phone'} selected for controls and virtual camera output';
        });
      }
      await _refreshGroupDevices(force: true);
      await _refresh();
    } on PlatformException catch (error) {
      if (mounted) setState(() => _actionError = error.message ?? error.code);
    }
  }

  String _wifiQrEscape(String value) => value.replaceAllMapped(
    RegExp(r'([\\;,:"])'),
    (match) => '\\${match.group(1)}',
  );

  String get _wifiDirectQrPayload =>
      'WIFI:T:WPA;S:${_wifiQrEscape(_directSsidController.text.trim())};'
      'P:${_wifiQrEscape(_directPassphraseController.text)};;';

  Future<void> _copyDirectCredentials() async {
    final ssid = _directSsidController.text.trim();
    final passphrase = _directPassphraseController.text;
    if (ssid.isEmpty || passphrase.isEmpty) return;
    await Clipboard.setData(
      ClipboardData(text: 'SSID: $ssid\nPassphrase: $passphrase'),
    );
    if (mounted) setState(() => _status = 'Wi-Fi Direct credentials copied');
  }

  void _acceptSettings(Map<String, dynamic> state) {
    _pipelineApplying = state['settingsApplying'] == true;
    _settingsNotice = '${state['settingsNotice'] ?? ''}';
    _bitrate =
        ((state['bitrate'] as num?)?.toInt() ?? _bitrate * 1000000) ~/ 1000000;
    _mirror = state['mirror'] as bool? ?? _mirror;
    _orientation = StreamOrientation.values.firstWhere(
      (value) => value.name == state['orientation'],
      orElse: () => _orientation,
    );

    _width = (state['width'] as num?)?.toInt() ?? _width;
    _height = (state['height'] as num?)?.toInt() ?? _height;
    _fps = (state['fps'] as num?)?.toInt() ?? _fps;
    final selected = '${state['cameraId'] ?? ''}';
    if (selected.isNotEmpty) _cameraId = selected;
    _normalizeSettings();
  }

  Future<void> _applyConfig() async {
    if (_settingsLocked) return;
    _settingsRevision++;
    setState(() => _normalizeSettings());
    if (!_active) return;
    if (_android && !_profileSupported) {
      setState(() => _status = 'Selected lens does not support $_profileToken');
      return;
    }
    setState(() {
      _settingsApplying = true;
      _actionError = '';
    });
    String? settingsError;
    try {
      final response = await _bridge.invoke('setStreamConfig', {
        'width': _width,
        'height': _height,
        'fps': _fps,
        'bitrate': _bitrate * 1000000,
        'orientation': _orientation.name,
        'mirror': _mirror,
      });
      if (mounted) {
        setState(() {
          _acceptSettings(response);
          _status = 'Applying stream settings…';
        });
      }
    } on PlatformException catch (error) {
      settingsError = error.message ?? error.code;
    } finally {
      if (mounted) {
        setState(() => _settingsApplying = false);
        await _refresh();
        if (mounted && settingsError != null) {
          setState(() => _actionError = settingsError!);
        }
      }
    }
  }

  Future<void> _setCamera(String? value) async {
    if (value == null || _settingsLocked) return;
    _settingsRevision++;
    setState(() {
      _cameraId = value;
      _normalizeSettings();
    });
    if (!_active) return;
    setState(() {
      _settingsApplying = true;
      _actionError = '';
    });
    String? settingsError;
    try {
      final response = await _bridge.invoke('setCamera', {'cameraId': value});
      if (mounted) setState(() => _acceptSettings(response));
    } on PlatformException catch (error) {
      settingsError = error.message ?? error.code;
    } finally {
      if (mounted) {
        setState(() => _settingsApplying = false);
        await _refresh();
        if (mounted && settingsError != null) {
          setState(() => _actionError = settingsError!);
        }
      }
    }
  }

  Future<void> _setFocus(String value) async {
    if (_settingsLocked) return;
    try {
      if (_active) await _bridge.invoke('setFocusMode', {'mode': value});
      if (mounted) setState(() => _focusMode = value);
    } on PlatformException catch (error) {
      if (mounted) setState(() => _status = error.message ?? error.code);
    }
  }

  Future<void> _focusCenter() async {
    if (_settingsLocked) return;
    try {
      await _bridge.invoke('tapFocus', {'x': 0.5, 'y': 0.5});
      if (mounted) setState(() => _status = 'Focusing at centre');
    } on PlatformException catch (error) {
      if (mounted) setState(() => _status = error.message ?? error.code);
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        titleSpacing: 16,
        title: const BrandTitle(),
        actions: [
          const SettingsButton(),
          Padding(
            padding: const EdgeInsets.only(right: 16),
            child: Center(child: _StatusPill(active: _active)),
          ),
        ],
      ),
      body: CameraWorkspace(
        banner: _actionError == null
            ? null
            : MaterialBanner(
                content: Text(_actionError!),
                actions: [
                  TextButton(
                    onPressed: () => setState(() => _actionError = null),
                    child: const Text('Dismiss'),
                  ),
                ],
              ),
        status: _hero(),
        connection: _connectionCard(),
        controls: _cameraCard(),
        quality: _qualityCard(),
      ),
    );
  }

  Widget _hero() {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(20),
        child: LayoutBuilder(
          builder: (context, constraints) {
            final narrow = constraints.maxWidth < 520;
            final icon = Container(
              width: 54,
              height: 54,
              decoration: BoxDecoration(
                color: _active
                    ? Theme.of(context).colorScheme.secondaryContainer
                    : Theme.of(context).colorScheme.surfaceContainerHighest,
                borderRadius: BorderRadius.circular(16),
              ),
              child: Icon(
                _active ? Icons.sensors_rounded : Icons.link_rounded,
                size: 30,
              ),
            );
            final text = Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(_status, style: Theme.of(context).textTheme.titleLarge),
                const SizedBox(height: 4),
                Text(
                  _android
                      ? (_running
                            ? 'Listening on $_address · ports 27183 / 27184'
                            : 'Start once; the camera service can continue in the background.')
                      : (_connected
                            ? '$_frames frames · $_kbps kb/s'
                            : 'Connect the phone to start the Windows virtual camera.'),
                  style: TextStyle(
                    color: Theme.of(context).colorScheme.onSurfaceVariant,
                  ),
                ),
              ],
            );
            final groupDeviceControls =
                !_android &&
                (_mode == LinkMode.wifi || _mode == LinkMode.wifiDirect);
            final action = FilledButton.icon(
              onPressed: _busy || groupDeviceControls
                  ? null
                  : (_active ? _stopOrDisconnect : _startOrConnect),
              icon: _busy
                  ? const SizedBox(
                      width: 18,
                      height: 18,
                      child: CircularProgressIndicator(strokeWidth: 2),
                    )
                  : Icon(
                      _active ? Icons.stop_rounded : Icons.play_arrow_rounded,
                    ),
              label: Text(
                groupDeviceControls
                    ? (_active ? 'Manage streams below' : 'Choose phone below')
                    : _active
                    ? (_android ? 'Stop service' : 'Disconnect')
                    : (_android ? 'Start camera' : 'Connect'),
              ),
            );
            if (narrow) {
              return Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  Align(alignment: Alignment.centerLeft, child: icon),
                  const SizedBox(height: 14),
                  text,
                  const SizedBox(height: 18),
                  action,
                ],
              );
            }
            return Row(
              children: [
                icon,
                const SizedBox(width: 16),
                Expanded(child: text),
                const SizedBox(width: 12),
                action,
              ],
            );
          },
        ),
      ),
    );
  }

  Widget _connectionCard() {
    final networkMode = _mode == LinkMode.wifi || _mode == LinkMode.wifiDirect;
    return _Panel(
      title: 'Connection',
      icon: Icons.cable_rounded,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          DropdownButtonFormField<LinkMode>(
            key: ValueKey(
              'transport-${_mode.name}-${_active ? 'active' : 'idle'}',
            ),
            isExpanded: true,
            initialValue: _mode,
            decoration: const InputDecoration(labelText: 'Transport'),
            items: LinkMode.values
                .map(
                  (mode) =>
                      DropdownMenuItem(value: mode, child: Text(mode.title)),
                )
                .toList(),
            onChanged:
                _active ||
                    _busy ||
                    _wifiDirectPreparing ||
                    _experienceSwitchInProgress
                ? null
                : (value) {
                    if (widget.onTransportChanged != null) {
                      unawaited(widget.onTransportChanged!(value!.name));
                      return;
                    }
                    setState(() {
                      _mode = value!;
                      _selectedGroupCameraAddress = null;
                      _groupDevices = const [];
                      _groupRosterLoaded = false;
                      if (_mode == LinkMode.adb) {
                        _hostController.text = '127.0.0.1';
                      }
                      if (_mode == LinkMode.wifi ||
                          _mode == LinkMode.wifiDirect) {
                        _hostController.text = 'auto';
                      }
                    });
                  },
          ),
          if (_mode == LinkMode.wifi || _mode == LinkMode.wifiDirect) ...[
            const SizedBox(height: 14),
            AdvancedModeControl(
              key: ValueKey('advanced-mode-${_mode.name}'),
              enabled: true,
              busy:
                  _busy ||
                  _wifiDirectPreparing ||
                  _experienceSwitchInProgress ||
                  _groupDeviceActions.isNotEmpty,
              onChanged: widget.onSwitchExperience == null
                  ? null
                  : _switchExperience,
            ),
          ],
          if (_mode == LinkMode.wifiDirect) ...[
            const SizedBox(height: 14),
            SegmentedButton<WifiDirectRole>(
              segments: _android
                  ? const [
                      ButtonSegment(
                        value: WifiDirectRole.androidHost,
                        icon: Icon(Icons.wifi_tethering_rounded),
                        label: Text('Create group'),
                      ),
                      ButtonSegment(
                        value: WifiDirectRole.pcHost,
                        icon: Icon(Icons.qr_code_scanner_rounded),
                        label: Text('Scan PC QR'),
                      ),
                    ]
                  : const [
                      ButtonSegment(
                        value: WifiDirectRole.pcHost,
                        icon: Icon(Icons.qr_code_2_rounded),
                        label: Text('Create on this PC'),
                      ),
                      ButtonSegment(
                        value: WifiDirectRole.androidHost,
                        icon: Icon(Icons.login_rounded),
                        label: Text('Join Android group'),
                      ),
                    ],
              selected: {_wifiDirectRole},
              onSelectionChanged: _active || _wifiDirectPreparing
                  ? null
                  : (selection) {
                      setState(() {
                        _wifiDirectRole = selection.first;
                        _wifiDirectStatus = 'Wi-Fi Direct inactive';
                        _selectedGroupCameraAddress = null;
                        _groupDevices = const [];
                        _groupRosterLoaded = false;
                        if (!_android &&
                            _wifiDirectRole == WifiDirectRole.androidHost) {
                          // PC-hosted credentials belong to the other role.
                          // Clear them once and then leave manual edits alone.
                          _directSsidController.clear();
                          _directPassphraseController.clear();
                        }
                      });
                    },
            ),
            const SizedBox(height: 14),
            if (_android && _wifiDirectRole == WifiDirectRole.pcHost) ...[
              Text(
                'Scan the QR displayed by TakaCam on the PC. Android will ask you to approve the local Wi-Fi connection.',
                style: TextStyle(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
              const SizedBox(height: 12),
              FilledButton.icon(
                onPressed: _wifiDirectPreparing ? null : _scanPcWifiDirectQr,
                icon: _wifiDirectPreparing
                    ? const SizedBox(
                        width: 16,
                        height: 16,
                        child: CircularProgressIndicator(strokeWidth: 2),
                      )
                    : const Icon(Icons.camera_alt_rounded),
                label: const Text('Open camera and scan QR'),
              ),
              const SizedBox(height: 10),
              Text(
                _wifiDirectStatus,
                style: TextStyle(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
            ] else if (!_android &&
                _wifiDirectRole == WifiDirectRole.pcHost) ...[
              Text(
                _wifiDirectStatus,
                style: TextStyle(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
              if (_wifiDirectSupported == false) ...[
                const SizedBox(height: 8),
                const Text(
                  'Use “Join Android group” on this PC and “Create group” on Android instead.',
                ),
              ],
              if (_wifiDirectActive &&
                  _directSsidController.text.isNotEmpty &&
                  _directPassphraseController.text.isNotEmpty) ...[
                const SizedBox(height: 14),
                Center(
                  child: Container(
                    color: Colors.white,
                    padding: const EdgeInsets.all(12),
                    child: QrImageView(
                      data: _wifiDirectQrPayload,
                      size: 230,
                      backgroundColor: Colors.white,
                    ),
                  ),
                ),
                const SizedBox(height: 10),
                SelectableText(
                  'SSID: ${_directSsidController.text}\nPassphrase: ${_directPassphraseController.text}',
                  textAlign: TextAlign.center,
                ),
              ],
              const SizedBox(height: 12),
              Wrap(
                spacing: 10,
                runSpacing: 8,
                children: [
                  FilledButton.icon(
                    onPressed: _wifiDirectPreparing || _wifiDirectActive
                        ? null
                        : () => _prepareTransport(recreate: true),
                    icon: const Icon(Icons.wifi_tethering_rounded),
                    label: const Text('Check and create group'),
                  ),
                ],
              ),
            ] else ...[
              TextField(
                controller: _directSsidController,
                readOnly: _android,
                enabled: !_connected,
                decoration: const InputDecoration(
                  labelText: 'Wi-Fi Direct SSID',
                ),
              ),
              const SizedBox(height: 12),
              TextField(
                controller: _directPassphraseController,
                readOnly: _android,
                enabled: !_connected,
                decoration: const InputDecoration(
                  labelText: 'Wi-Fi Direct passphrase',
                ),
              ),
              const SizedBox(height: 8),
              Text(
                _android
                    ? '$_wifiDirectStatus\nCreate the group here, then enter these credentials in the Windows app.'
                    : 'Enter the SSID and passphrase shown by Android, then click Connect.',
                style: TextStyle(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
              if (_android) ...[
                const SizedBox(height: 12),
                Wrap(
                  spacing: 10,
                  runSpacing: 8,
                  children: [
                    FilledButton.icon(
                      onPressed: _wifiDirectPreparing
                          ? null
                          : () => _prepareTransport(recreate: true),
                      icon: _wifiDirectPreparing
                          ? const SizedBox(
                              width: 16,
                              height: 16,
                              child: CircularProgressIndicator(strokeWidth: 2),
                            )
                          : const Icon(Icons.wifi_tethering_rounded),
                      label: const Text('Create group'),
                    ),
                    OutlinedButton.icon(
                      onPressed: _wifiDirectPreparing
                          ? null
                          : _prepareTransport,
                      icon: const Icon(Icons.refresh_rounded),
                      label: const Text('Refresh'),
                    ),
                    OutlinedButton.icon(
                      onPressed:
                          _directSsidController.text.isEmpty ||
                              _directPassphraseController.text.isEmpty
                          ? null
                          : _copyDirectCredentials,
                      icon: const Icon(Icons.copy_rounded),
                      label: const Text('Copy'),
                    ),
                  ],
                ),
              ] else ...[
                const SizedBox(height: 12),
                FilledButton.icon(
                  onPressed:
                      _wifiDirectPreparing ||
                          _directSsidController.text.trim().isEmpty ||
                          _directPassphraseController.text.length < 8
                      ? null
                      : _prepareTransport,
                  icon: _wifiDirectPreparing
                      ? const SizedBox(
                          width: 16,
                          height: 16,
                          child: CircularProgressIndicator(strokeWidth: 2),
                        )
                      : const Icon(Icons.login_rounded),
                  label: const Text('Join group'),
                ),
              ],
            ],
            if (_wifiDirectActive) ...[
              const SizedBox(height: 16),
              _groupDevicesView(),
              const SizedBox(height: 10),
              Align(
                alignment: Alignment.centerLeft,
                child: OutlinedButton.icon(
                  onPressed: _wifiDirectPreparing
                      ? null
                      : _leaveWifiDirectGroup,
                  icon: Icon(
                    _ownsWifiDirectGroup
                        ? Icons.stop_circle_outlined
                        : Icons.logout_rounded,
                  ),
                  label: Text(
                    _ownsWifiDirectGroup ? 'Close group' : 'Leave group',
                  ),
                ),
              ),
            ],
          ],
          if (_mode == LinkMode.wifi) ...[
            const SizedBox(height: 16),
            _groupDevicesView(),
          ],
          if (_mode == LinkMode.adb) ...[
            const SizedBox(height: 14),
            Text(
              'ADB requires USB debugging and an authorized PC. It forwards the local ports automatically.',
              style: TextStyle(
                color: Theme.of(context).colorScheme.onSurfaceVariant,
              ),
            ),
          ],
          if (_android && networkMode) ...[
            const SizedBox(height: 14),
            Text('PC address: $_address'),
          ],
        ],
      ),
    );
  }

  Widget _groupDevicesView() {
    return DecoratedBox(
      decoration: BoxDecoration(
        color: Theme.of(context).colorScheme.surfaceContainerHigh,
        borderRadius: BorderRadius.circular(12),
        border: Border.all(color: Theme.of(context).colorScheme.outlineVariant),
      ),
      child: Padding(
        padding: const EdgeInsets.all(12),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              children: [
                Expanded(
                  child: Text(
                    _mode == LinkMode.wifi
                        ? 'TakaCam devices on this network'
                        : 'TakaCam devices in this group',
                    style: const TextStyle(fontWeight: FontWeight.w600),
                  ),
                ),
                IconButton(
                  tooltip: _mode == LinkMode.wifi
                      ? 'Refresh network devices'
                      : 'Refresh group devices',
                  onPressed: _groupRefreshInProgress || _busy
                      ? null
                      : () => _refreshGroupDevices(force: true),
                  icon: _manualGroupRefresh
                      ? const SizedBox(
                          width: 18,
                          height: 18,
                          child: CircularProgressIndicator(strokeWidth: 2),
                        )
                      : const Icon(Icons.refresh_rounded),
                ),
              ],
            ),
            Text(
              _mode == LinkMode.wifi
                  ? 'Compatible PhoneCam apps with Advanced mode enabled on this local network appear here, even before their cameras start. Disconnect stream keeps the device on Wi-Fi.'
                  : 'Only compatible PhoneCam apps already joined to this Wi-Fi Direct group appear here. Stream controls do not remove devices from the group.',
              style: TextStyle(
                color: Theme.of(context).colorScheme.onSurfaceVariant,
              ),
            ),
            const SizedBox(height: 8),
            if (!_groupRosterLoaded && _groupDevices.isEmpty)
              Text(
                _mode == LinkMode.wifi
                    ? 'Checking this network…'
                    : 'Checking this group…',
                style: TextStyle(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              )
            else if (_groupDevices.isEmpty)
              Text(
                _mode == LinkMode.wifi
                    ? 'No compatible PhoneCam device responded on this network. Enable Advanced mode on the other devices too.'
                    : 'No compatible PhoneCam device responded in this group.',
                style: TextStyle(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              )
            else
              ..._groupDevices.map((device) {
                final address = '${device['address'] ?? ''}';
                final deviceType = '${device['deviceType'] ?? 'pc'}';
                final isPhone = deviceType == 'phone';
                final isSelf = device['self'] == true;
                final streaming = device['streaming'] == true;
                final streamingAnywhere =
                    device['streamingAnywhere'] == true || streaming;
                final cameraReady = device['cameraReady'] == true;
                final streamingPeerCount =
                    (device['streamingPeerCount'] as num?)?.toInt() ?? 0;
                final selected =
                    device['selected'] == true ||
                    (address.isNotEmpty &&
                        address == _selectedGroupCameraAddress);
                final actionBusy = _groupDeviceActions.contains(address);
                final canManagePhoneStream =
                    !_android && isPhone && device['canSendCamera'] == true;
                final canDisconnectReceiver =
                    _android &&
                    !isPhone &&
                    device['canReceiveCamera'] == true &&
                    streaming;
                final activity = isPhone
                    ? streaming
                          ? (_android
                                ? 'Camera is streaming'
                                : 'Streaming to this PC')
                          : streamingAnywhere
                          ? 'Streaming to another PC'
                          : cameraReady
                          ? 'Camera available'
                          : 'Camera stopped'
                    : streaming
                    ? (_android
                          ? 'Receiving this camera'
                          : 'Receiving a camera from this PC')
                    : streamingAnywhere
                    ? 'Receiving another camera'
                    : 'Not streaming';
                return ListTile(
                  contentPadding: EdgeInsets.zero,
                  leading: Icon(
                    isPhone ? Icons.smartphone_rounded : Icons.computer_rounded,
                  ),
                  title: Text(
                    '${device['name'] ?? (isPhone ? 'Android phone' : 'Windows PC')}${isSelf ? ' · This device' : ''}',
                  ),
                  subtitle: Text(
                    [
                      isPhone ? 'Phone' : 'PC',
                      if (_mode == LinkMode.wifiDirect &&
                          device['groupOwner'] == true)
                        'Group creator',
                      activity,
                      if (isSelf && isPhone && streamingPeerCount > 0)
                        '$streamingPeerCount connected PC${streamingPeerCount == 1 ? '' : 's'}',
                      if (selected) 'Selected camera',
                      if (address.isNotEmpty) address,
                    ].join(' · '),
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                  ),
                  trailing:
                      isSelf ||
                          (!canManagePhoneStream && !canDisconnectReceiver)
                      ? null
                      : actionBusy
                      ? const SizedBox(
                          width: 20,
                          height: 20,
                          child: CircularProgressIndicator(strokeWidth: 2),
                        )
                      : Wrap(
                          spacing: 6,
                          children: [
                            if (canManagePhoneStream && streaming && !selected)
                              TextButton(
                                onPressed: () => _selectGroupCamera(device),
                                child: const Text('Select camera'),
                              ),
                            if (streaming)
                              OutlinedButton(
                                onPressed: () => _disconnectGroupDevice(device),
                                child: const Text('Disconnect stream'),
                              )
                            else if (canManagePhoneStream)
                              FilledButton(
                                onPressed: cameraReady
                                    ? () => _connectGroupDevice(device)
                                    : null,
                                child: Text(
                                  cameraReady
                                      ? 'Connect camera'
                                      : 'Camera stopped',
                                ),
                              ),
                          ],
                        ),
                );
              }),
          ],
        ),
      ),
    );
  }

  String? get _selectedGroupPhoneName {
    final selectedPhone = _groupDevices
        .cast<Map<String, dynamic>?>()
        .firstWhere(
          (device) =>
              !_android &&
              '${device?['address'] ?? ''}' == _selectedGroupCameraAddress,
          orElse: () => null,
        );
    return selectedPhone == null
        ? null
        : '${selectedPhone['name'] ?? 'Selected phone'}';
  }

  Widget _cameraCard() {
    final ids = _cameras.map((camera) => '${camera['id']}').toSet();
    final selected = ids.contains(_cameraId) ? _cameraId : null;
    final selectedPhoneName = _selectedGroupPhoneName;
    final controlsTitle = selectedPhoneName == null
        ? 'Camera controls'
        : 'Camera controls · $selectedPhoneName';
    return _Panel(
      title: controlsTitle,
      icon: Icons.tune_rounded,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          if (_settingsNotice.isNotEmpty)
            Padding(
              padding: const EdgeInsets.only(bottom: 12),
              child: Text(_settingsNotice),
            ),
          DropdownButtonFormField<String>(
            key: ValueKey('camera-${selected ?? 'none'}'),
            isExpanded: true,
            initialValue: selected,
            decoration: const InputDecoration(labelText: 'Lens'),
            items: _cameras.map((camera) {
              return DropdownMenuItem<String>(
                enabled: CameraProfile.fromCamera(camera).isNotEmpty,
                value: '${camera['id']}',
                child: Text('${camera['name'] ?? camera['id']}'),
              );
            }).toList(),
            onChanged: _settingsLocked ? null : _setCamera,
          ),
          const SizedBox(height: 14),
          DropdownButtonFormField<String>(
            isExpanded: true,
            initialValue: _focusMode,
            decoration: const InputDecoration(labelText: 'Focus mode'),
            items: const [
              DropdownMenuItem(
                value: 'continuous',
                child: Text('Continuous autofocus'),
              ),
              DropdownMenuItem(
                value: 'locked',
                child: Text('Hold / locked focus'),
              ),
              DropdownMenuItem(value: 'off', child: Text('Autofocus off')),
            ],
            onChanged: _settingsLocked
                ? null
                : (value) {
                    if (value != null) _setFocus(value);
                  },
          ),
          const SizedBox(height: 12),
          OutlinedButton.icon(
            onPressed: _active && !_settingsLocked ? _focusCenter : null,
            icon: const Icon(Icons.filter_center_focus_rounded),
            label: const Text('Focus at centre'),
          ),
        ],
      ),
    );
  }

  Widget _qualityCard() {
    final selectedPhoneName = _selectedGroupPhoneName;
    return _Panel(
      title: selectedPhoneName == null
          ? 'Stream quality and presentation'
          : 'Stream quality · $selectedPhoneName',
      icon: Icons.high_quality_rounded,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: [
          LayoutBuilder(
            builder: (context, bounds) {
              final width = bounds.maxWidth >= 396
                  ? (bounds.maxWidth - 16) / 2
                  : bounds.maxWidth;
              return Wrap(
                spacing: 16,
                runSpacing: 14,
                crossAxisAlignment: WrapCrossAlignment.center,
                children: [
                  SizedBox(
                    width: width,
                    child: DropdownButtonFormField<String>(
                      key: ValueKey('resolution-${_width}x$_height'),
                      isExpanded: true,
                      initialValue:
                          _availableResolutions.containsKey(
                            '${_width}x$_height',
                          )
                          ? '${_width}x$_height'
                          : null,
                      decoration: const InputDecoration(
                        labelText: 'Resolution',
                      ),
                      items: _availableResolutions.entries
                          .map(
                            (entry) => DropdownMenuItem(
                              value: entry.key,
                              child: Text(entry.value),
                            ),
                          )
                          .toList(),
                      onChanged: _settingsLocked
                          ? null
                          : (value) {
                              final parts = value!.split('x');
                              setState(() {
                                _width = int.parse(parts[0]);
                                _height = int.parse(parts[1]);
                              });
                              _applyConfig();
                            },
                    ),
                  ),
                  SizedBox(
                    width: width,
                    child: DropdownButtonFormField<int>(
                      key: ValueKey('fps-$_fps'),
                      isExpanded: true,
                      initialValue: _availableFrameRates.contains(_fps)
                          ? _fps
                          : null,
                      decoration: const InputDecoration(
                        labelText: 'Frame rate',
                      ),
                      items: _availableFrameRates
                          .map(
                            (fps) => DropdownMenuItem(
                              value: fps,
                              child: Text('$fps fps'),
                            ),
                          )
                          .toList(),
                      onChanged: _settingsLocked
                          ? null
                          : (value) {
                              setState(() => _fps = value!);
                              _applyConfig();
                            },
                    ),
                  ),
                  SizedBox(
                    width: width,
                    child: DropdownButtonFormField<int>(
                      key: ValueKey('bitrate-$_bitrate'),
                      isExpanded: true,
                      initialValue: _bitrate,
                      decoration: const InputDecoration(
                        labelText: 'H.264 bitrate',
                      ),
                      items: _bitrates
                          .map(
                            (rate) => DropdownMenuItem(
                              value: rate,
                              child: Text('$rate Mb/s'),
                            ),
                          )
                          .toList(),
                      onChanged: _settingsLocked
                          ? null
                          : (value) {
                              setState(() => _bitrate = value!);
                              _applyConfig();
                            },
                    ),
                  ),
                  SizedBox(
                    width: width,
                    child: DropdownButtonFormField<StreamOrientation>(
                      key: ValueKey('orientation-${_orientation.name}'),
                      isExpanded: true,
                      initialValue: _orientation,
                      decoration: const InputDecoration(
                        labelText: 'Orientation',
                      ),
                      items: StreamOrientation.values
                          .map(
                            (value) => DropdownMenuItem(
                              value: value,
                              child: Text(value.title),
                            ),
                          )
                          .toList(),
                      onChanged: _settingsLocked
                          ? null
                          : (value) {
                              setState(() => _orientation = value!);
                              _applyConfig();
                            },
                    ),
                  ),
                  SizedBox(
                    width: width,
                    child: CameraToggle(
                      contentPadding: const EdgeInsets.symmetric(
                        horizontal: 10,
                      ),
                      title: const Text('Mirror horizontally'),
                      value: _mirror,
                      onChanged: _settingsLocked
                          ? null
                          : (value) {
                              setState(() => _mirror = value);
                              _applyConfig();
                            },
                    ),
                  ),
                  if (!_android)
                    SizedBox(
                      width: width,
                      child: DropdownButtonFormField<String>(
                        key: ValueKey('decoder-$_decoderId'),
                        isExpanded: true,
                        initialValue: _decoderId,
                        decoration: const InputDecoration(
                          labelText: 'Video decoder',
                        ),
                        items: [
                          const DropdownMenuItem(
                            value: 'auto',
                            child: Text('Auto · recommended'),
                          ),
                          ..._decoders.map(
                            (decoder) => DropdownMenuItem(
                              value: '${decoder['id']}',
                              child: Text('${decoder['name']}'),
                            ),
                          ),
                          const DropdownMenuItem(
                            value: 'cpu',
                            child: Text('CPU · software fallback'),
                          ),
                        ],
                        onChanged: _connected
                            ? null
                            : (value) => setState(() => _decoderId = value!),
                      ),
                    ),
                ],
              );
            },
          ),
          if (!_profileSupported) ...[
            const SizedBox(height: 14),
            Text(
              'No supported video mode is available for this selection.',
              style: TextStyle(color: Theme.of(context).colorScheme.error),
            ),
          ] else ...[
            const SizedBox(height: 12),
            Text(
              'The camera writes directly into the hardware H.264 encoder surface—there is no CPU image filter or frame conversion on the phone. Higher FPS shortens exposure time and may naturally darken the image.',
              style: TextStyle(
                color: Theme.of(context).colorScheme.onSurfaceVariant,
              ),
            ),
            if (!_android) ...[
              const SizedBox(height: 8),
              Text(
                'Hardware decode reads GPU NV12 surfaces directly. If a Windows driver returns zero usable frames, TakaCam automatically switches to CPU decoding.',
                style: TextStyle(
                  color: Theme.of(context).colorScheme.onSurfaceVariant,
                ),
              ),
            ],
          ],
        ],
      ),
    );
  }
}

class _Panel extends StatelessWidget {
  const _Panel({required this.title, required this.icon, required this.child});

  final String title;
  final IconData icon;
  final Widget child;

  @override
  Widget build(BuildContext context) {
    return Card(
      child: Padding(
        padding: const EdgeInsets.all(20),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.stretch,
          children: [
            Row(
              children: [
                Icon(icon, size: 21),
                const SizedBox(width: 9),
                Expanded(
                  child: Text(
                    title,
                    style: Theme.of(context).textTheme.titleMedium,
                    softWrap: true,
                  ),
                ),
              ],
            ),
            const SizedBox(height: 18),
            child,
          ],
        ),
      ),
    );
  }
}

class _StatusPill extends StatelessWidget {
  const _StatusPill({required this.active});

  final bool active;

  @override
  Widget build(BuildContext context) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 7),
      decoration: BoxDecoration(
        color: active
            ? Theme.of(context).colorScheme.secondaryContainer
            : Theme.of(context).colorScheme.surfaceContainerHighest,
        borderRadius: BorderRadius.circular(999),
      ),
      child: Row(
        children: [
          Icon(
            Icons.circle,
            size: 8,
            color: active
                ? Theme.of(context).colorScheme.primary
                : Theme.of(context).colorScheme.onSurfaceVariant,
          ),
          const SizedBox(width: 7),
          Text(active ? 'Active' : 'Idle'),
        ],
      ),
    );
  }
}
