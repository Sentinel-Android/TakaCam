import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:phonecam_link/main.dart';

void main() {
  void desktopTestWidgets(String name, WidgetTesterCallback callback) {
    testWidgets(
      name,
      callback,
      variant: TargetPlatformVariant.only(TargetPlatform.windows),
    );
  }

  const stable = MethodChannel('com.adityavarma.phonecam/control');
  const experimental = MethodChannel('com.adityavarma.phonecam/experimental');

  desktopTestWidgets(
    'standard stays isolated; Advanced mode is scoped to Wi-Fi Direct',
    (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(1200, 1200);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);
      final calls = <String>[];
      var enabled = false;
      var cameraReady = false;
      final connect = Completer<Map<String, dynamic>>();
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(stable, (call) async {
        calls.add('stable:${call.method}');
        if (call.method == 'getExperience') return {'experimental': enabled};
        if (call.method == 'setExperimentalEnabled') {
          enabled = (call.arguments as Map)['enabled'] == true;
          return {'ok': true};
        }
        if (call.method == 'getState') return {'status': 'Ready'};
        if (call.method.startsWith('list')) return <dynamic>[];
        return {'ok': true};
      });
      messenger.setMockMethodCallHandler(experimental, (call) async {
        calls.add('experimental:${call.method}');
        if (call.method == 'getState') {
          return {
            'status': 'Ready',
            'wifiDirectActive': true,
            'wifiDirectSsid': 'DIRECT-TEST',
            'wifiDirectPassphrase': 'testpassword',
          };
        }
        if (call.method.startsWith('list')) return <dynamic>[];
        if (call.method == 'discoverGroupDevices') {
          return {
            'devices': [
              {
                'deviceId': 'phone',
                'name': 'Test phone',
                'address': '192.168.137.2',
                'deviceType': 'phone',
                'canSendCamera': true,
                'cameraReady': cameraReady,
              },
            ],
          };
        }
        if (call.method == 'connectGroupDevice') return connect.future;
        return {'ok': true};
      });
      addTearDown(() {
        messenger.setMockMethodCallHandler(stable, null);
        messenger.setMockMethodCallHandler(experimental, null);
      });

      await tester.pumpWidget(const PhoneCamApp(home: ExperienceHost()));
      await tester.pump();
      await tester.pump(const Duration(seconds: 12));
      expect(calls.where((c) => c.startsWith('experimental:')), isEmpty);
      expect(
        find.textContaining('TakaCam devices in this group'),
        findsNothing,
      );

      await tester.tap(find.text('USB · ADB').first);
      await tester.pumpAndSettle();
      await tester.tap(find.text('Wi-Fi Direct').last);
      await tester.pumpAndSettle();
      await tester.tap(
        find.descendant(
          of: find.byKey(const ValueKey('advanced-mode-wifiDirect')),
          matching: find.byType(Switch),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text('Cancel'));
      await tester.pumpAndSettle();
      expect(enabled, isFalse);
      expect(calls.where((c) => c.startsWith('experimental:')), isEmpty);

      await tester.tap(
        find.descendant(
          of: find.byKey(const ValueKey('advanced-mode-wifiDirect')),
          matching: find.byType(Switch),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text('Enable advanced mode'));
      await tester.pumpAndSettle();
      expect(enabled, isTrue);
      expect(find.text('Test phone'), findsOneWidget);
      expect(find.text('Camera stopped'), findsOneWidget);
      expect(find.text('Connect camera'), findsNothing);
      expect(find.byType(CircularProgressIndicator), findsNothing);

      cameraReady = true;
      await tester.tap(find.byTooltip('Refresh group devices'));
      await tester.pumpAndSettle();
      expect(find.text('Connect camera'), findsOneWidget);
      await Scrollable.ensureVisible(
        tester.element(find.text('Connect camera')),
        alignment: .55,
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text('Connect camera'));
      await tester.pump();
      expect(
        calls.where((c) => c == 'experimental:connectGroupDevice'),
        hasLength(1),
      );
      expect(find.text('Connect camera'), findsNothing);
      connect.completeError(
        PlatformException(
          code: 'timeout',
          message: 'Phone connection timed out',
        ),
      );
      await tester.pumpAndSettle();
      await tester.pump(const Duration(seconds: 8));
      await tester.pump();
      expect(find.text('Phone connection timed out'), findsOneWidget);
      expect(find.text('Test phone'), findsOneWidget);
      expect(find.byType(CircularProgressIndicator), findsNothing);

      await Scrollable.ensureVisible(
        tester.element(find.byKey(const ValueKey('advanced-mode-wifiDirect'))),
        alignment: .5,
      );
      await tester.pumpAndSettle();
      await tester.tap(
        find.descendant(
          of: find.byKey(const ValueKey('advanced-mode-wifiDirect')),
          matching: find.byType(Switch),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.widgetWithText(FilledButton, 'Use standard mode'));
      await tester.pumpAndSettle();
      expect(enabled, isFalse);
      expect(
        find.textContaining('TakaCam devices in this group'),
        findsNothing,
      );
      final count = calls.where((c) => c.startsWith('experimental:')).length;
      await tester.pump(const Duration(seconds: 20));
      await tester.pump();
      expect(
        calls.where((c) => c.startsWith('experimental:')),
        hasLength(count),
      );
      await tester.pumpWidget(const SizedBox.shrink());
    },
  );
  desktopTestWidgets(
    'LAN Advanced mode lists idle devices and remains independent of Direct and ADB',
    (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(1400, 1400);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      final activations = <Map<dynamic, dynamic>>[];
      final discoveries = <Map<dynamic, dynamic>>[];
      messenger.setMockMethodCallHandler(stable, (call) async {
        if (call.method == 'getExperience') return {'experimental': false};
        if (call.method == 'setExperimentalEnabled') {
          activations.add(Map<dynamic, dynamic>.from(call.arguments as Map));
          return {'ok': true};
        }
        if (call.method.startsWith('list')) return <dynamic>[];
        return {'status': 'Ready', 'ok': true};
      });
      messenger.setMockMethodCallHandler(experimental, (call) async {
        if (call.method == 'getState') {
          return {'status': 'Ready', 'wifiDirectActive': false};
        }
        if (call.method.startsWith('list')) return <dynamic>[];
        if (call.method == 'discoverGroupDevices') {
          discoveries.add(Map<dynamic, dynamic>.from(call.arguments as Map));
          return {
            'devices': [
              {
                'deviceId': 'idle-phone',
                'name': 'LAN phone',
                'deviceType': 'phone',
                'address': '192.168.1.5',
                'canSendCamera': true,
                'cameraReady': false,
              },
            ],
          };
        }
        return {'ok': true};
      });
      addTearDown(() {
        messenger.setMockMethodCallHandler(stable, null);
        messenger.setMockMethodCallHandler(experimental, null);
      });
      Future<void> selectTransport(String old, String next) async {
        await tester.tap(find.text(old).first);
        await tester.pumpAndSettle();
        await tester.tap(find.text(next).last);
        await tester.pumpAndSettle();
      }

      await tester.pumpWidget(const PhoneCamApp(home: ExperienceHost()));
      await tester.pumpAndSettle();
      expect(find.text('Advanced mode'), findsNothing); // ADB never opts in
      expect(find.byIcon(Icons.science_outlined), findsNothing);
      await selectTransport('USB · ADB', 'Wi-Fi');
      await tester.tap(
        find.descendant(
          of: find.byKey(const ValueKey('advanced-mode-wifi')),
          matching: find.byType(Switch),
        ),
      );
      await tester.pumpAndSettle();
      await tester.tap(find.text('Enable advanced mode'));
      await tester.pumpAndSettle();
      expect(find.text('TakaCam devices on this network'), findsOneWidget);
      expect(
        find.text('LAN phone'),
        findsOneWidget,
      ); // No camera start or Direct group required
      expect(discoveries.last['mode'], 'wifi');
      expect(discoveries.last['groupId'], '@phonecam-lan');
      expect(activations.last['mode'], 'wifi');
      expect(find.text('Leave group'), findsNothing);
      expect(find.text('Close group'), findsNothing);
      expect(find.byType(CircularProgressIndicator), findsNothing);
      await selectTransport('Wi-Fi', 'Wi-Fi Direct');
      expect(activations.last['enabled'], false); // Direct still standard
      expect(
        tester
            .widget<Switch>(
              find.descendant(
                of: find.byKey(const ValueKey('advanced-mode-wifiDirect')),
                matching: find.byType(Switch),
              ),
            )
            .value,
        false,
      );
      await selectTransport('Wi-Fi Direct', 'Wi-Fi');
      expect(activations.last['enabled'], true);
      expect(activations.last['mode'], 'wifi');
      expect(find.text('LAN phone'), findsOneWidget);
      await selectTransport('Wi-Fi', 'USB · ADB');
      expect(activations.last['enabled'], false);
      expect(find.text('Advanced mode'), findsNothing);
      await tester.pumpWidget(const SizedBox.shrink());
    },
  );

  desktopTestWidgets(
    'activity restoration retains an active LAN Advanced mode',
    (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(1200, 1200);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(stable, (call) async {
        if (call.method == 'getExperience') {
          return {'experimental': true, 'transport': 'wifi'};
        }
        if (call.method.startsWith('list')) return <dynamic>[];
        return {'ok': true};
      });
      messenger.setMockMethodCallHandler(experimental, (call) async {
        if (call.method.startsWith('list')) return <dynamic>[];
        if (call.method == 'discoverGroupDevices') {
          return {'devices': <dynamic>[]};
        }
        return {'status': 'Ready', 'wifiDirectActive': false};
      });
      addTearDown(() {
        messenger.setMockMethodCallHandler(stable, null);
        messenger.setMockMethodCallHandler(experimental, null);
      });
      await tester.pumpWidget(const PhoneCamApp(home: ExperienceHost()));
      await tester.pumpAndSettle();
      expect(find.text('TakaCam devices on this network'), findsOneWidget);
      expect(find.byKey(const ValueKey('advanced-mode-wifi')), findsOneWidget);
      expect(find.text('Experimental'), findsNothing);
      await tester.pumpWidget(const SizedBox.shrink());
    },
  );
  desktopTestWidgets(
    'restoration keeps standard Wi-Fi Direct instead of reverting to Wi-Fi',
    (tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(1200, 1200);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);
      final requests = <String>[];
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(stable, (call) async {
        if (call.method == 'getExperience') {
          return {'experimental': false, 'transport': 'wifiDirect'};
        }
        if (call.method == 'getState') {
          requests.add((call.arguments as Map)['mode'] as String);
          return {
            'running': true,
            'mode': 'wifiDirect',
            'status': 'Camera ready',
          };
        }
        if (call.method.startsWith('list')) return <dynamic>[];
        return {'ok': true};
      });
      messenger.setMockMethodCallHandler(
        experimental,
        (_) async => throw StateError(
          'Standard mode must not touch the advanced backend',
        ),
      );
      addTearDown(() {
        messenger.setMockMethodCallHandler(stable, null);
        messenger.setMockMethodCallHandler(experimental, null);
      });
      await tester.pumpWidget(const PhoneCamApp(home: ExperienceHost()));
      await tester.pumpAndSettle();
      expect(requests, isNotEmpty);
      expect(requests, everyElement('wifiDirect'));
      expect(
        find.byKey(const ValueKey('advanced-mode-wifiDirect')),
        findsOneWidget,
      );
      expect(find.text('Experimental'), findsNothing);
      await tester.pumpWidget(const SizedBox());
    },
  );
}
