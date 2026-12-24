import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:phonecam_link/stable.dart';
import 'package:qr_flutter/qr_flutter.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final android = TargetPlatformVariant.only(TargetPlatform.android);
  const channel = MethodChannel('com.adityavarma.phonecam/control');
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  late Map<String, dynamic> nativeState;
  late List<MethodCall> calls;
  Future<Object?> Function(MethodCall)? respond;

  setUp(() {
    calls = [];
    respond = null;
    nativeState = {
      'running': false,
      'connected': false,
      'wifiDirectActive': true,
      'wifiDirectRole': 'androidHost',
      'wifiDirectStatus': 'Wi-Fi Direct ready',
      'wifiDirectSsid': 'DIRECT-PHONE',
      'wifiDirectPassphrase': 'testpassword',
    };
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call);
      if (respond != null) {
        final result = await respond!(call);
        if (result != null) return result;
      }
      if (call.method == 'getState') return Map.of(nativeState);
      if (call.method.startsWith('list')) return <dynamic>[];
      return {'ok': true};
    });
  });

  tearDown(() {
    messenger.setMockMethodCallHandler(channel, null);
  });

  Future<void> mount(WidgetTester tester) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(1200, 1400);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.view.resetPhysicalSize);
    await tester.pumpWidget(
      const PhoneCamApp(home: HomeScreen(transport: 'wifiDirect')),
    );
    await tester.pump();
  }

  Finder roleLabel(String label) => find.descendant(
    of: find.byType(SegmentedButton<WifiDirectRole>),
    matching: find.text(label),
  );

  WifiDirectRole selected(WidgetTester tester) => tester
      .widget<SegmentedButton<WifiDirectRole>>(
        find.byType(SegmentedButton<WifiDirectRole>),
      )
      .selected
      .single;

  for (final initialRole in WifiDirectRole.values) {
    final owner = initialRole == WifiDirectRole.androidHost;
    final targetRole = owner
        ? WifiDirectRole.pcHost
        : WifiDirectRole.androidHost;

    testWidgets(
      '${initialRole.name}: close or leave stops capture and clears credentials',
      (tester) async {
        nativeState['wifiDirectRole'] = initialRole.name;
        nativeState['running'] = true;
        final closing = Completer<Map<String, dynamic>>();
        respond = (call) async =>
            call.method == 'leaveWifiDirectGroup' ? closing.future : null;
        await mount(tester);
        expect(selected(tester), initialRole);
        expect(
          find.text(owner ? 'Close group' : 'Leave group'),
          findsOneWidget,
        );
        final close = find.byKey(const ValueKey('standard-direct-close'));
        await tester.tap(close);
        await tester.pump();
        expect(tester.widget<OutlinedButton>(close).onPressed, isNull);
        expect(
          tester
              .widget<FilledButton>(
                find.widgetWithText(FilledButton, 'Stop service'),
              )
              .onPressed,
          isNull,
        );
        expect(
          calls.where((c) => c.method == 'leaveWifiDirectGroup'),
          hasLength(1),
        );

        nativeState.addAll({
          'running': false,
          'connected': false,
          'wifiDirectActive': false,
          'wifiDirectSsid': '',
          'wifiDirectPassphrase': '',
        });
        closing.complete({'ok': true, 'message': 'Group closed'});
        await tester.pump();
        await tester.pump(const Duration(seconds: 3));
        expect(
          find.byKey(const ValueKey('standard-direct-close')),
          findsNothing,
        );
        expect(find.text('Start camera'), findsOneWidget);
        expect(find.text('DIRECT-PHONE'), findsNothing);
        expect(selected(tester), initialRole);
      },
      variant: android,
    );

    testWidgets(
      '${initialRole.name}: role switch waits for teardown and survives stale polls',
      (tester) async {
        nativeState['wifiDirectRole'] = initialRole.name;
        nativeState['running'] = true;
        final closing = Completer<Map<String, dynamic>>();
        respond = (call) async =>
            call.method == 'leaveWifiDirectGroup' ? closing.future : null;
        await mount(tester);
        await tester.tap(roleLabel(owner ? 'Scan PC QR' : 'Create group'));
        await tester.pump();
        expect(selected(tester), initialRole);
        expect(
          calls.where((c) => c.method == 'leaveWifiDirectGroup'),
          hasLength(1),
        );
        closing.complete({'ok': true});
        await tester.pump();
        expect(selected(tester), targetRole);

        // Emulate queued native snapshots still naming the previous group.
        nativeState['running'] = false;
        for (var i = 0; i < 3; i++) {
          await tester.pump(const Duration(seconds: 2));
          await tester.pump();
          expect(selected(tester), targetRole);
          expect(
            find.byKey(const ValueKey('standard-direct-close')),
            findsNothing,
          );
        }

        nativeState['wifiDirectRole'] = targetRole.name;
        await tester.tap(
          find.widgetWithText(
            FilledButton,
            owner ? 'Open camera and scan QR' : 'Create group',
          ),
        );
        await tester.pump();
        await tester.pump(const Duration(seconds: 2));
        await tester.pump();
        expect(selected(tester), targetRole);
        expect(
          find.text(owner ? 'Leave group' : 'Close group'),
          findsOneWidget,
        );
        await tester.tap(find.text('Start camera'));
        await tester.pump();
        final start = calls.lastWhere((c) => c.method == 'start');
        expect((start.arguments as Map)['wifiDirectRole'], targetRole.name);
      },
      variant: android,
    );
  }

  testWidgets('failed teardown keeps the current group and role', (
    tester,
  ) async {
    respond = (call) async {
      if (call.method == 'leaveWifiDirectGroup') {
        throw PlatformException(code: 'group_busy', message: 'Group is busy');
      }
      return null;
    };
    await mount(tester);
    await tester.tap(roleLabel('Scan PC QR'));
    await tester.pump();
    expect(selected(tester), WifiDirectRole.androidHost);
    expect(find.text('Group is busy'), findsOneWidget);
    expect(find.text('DIRECT-PHONE'), findsOneWidget);
    expect(find.text('Close group'), findsOneWidget);
  }, variant: android);

  testWidgets(
    'poll started before switching cannot restore old capture state',
    (tester) async {
      await mount(tester);
      final oldPoll = Completer<Map<String, dynamic>>();
      respond = (call) async =>
          call.method == 'getState' ? oldPoll.future : null;
      await tester.pump(const Duration(seconds: 2));
      await tester.tap(roleLabel('Scan PC QR'));
      await tester.pump();
      expect(selected(tester), WifiDirectRole.pcHost);
      oldPoll.complete({...nativeState, 'running': true});
      await tester.pump();
      expect(selected(tester), WifiDirectRole.pcHost);
      expect(find.text('Start camera'), findsOneWidget);
      expect(find.text('Stop service'), findsNothing);
    },
    variant: android,
  );

  for (final initialRole in WifiDirectRole.values) {
    testWidgets(
      'Windows ${initialRole.name}: switch disconnects first and ignores old group polls',
      (tester) async {
        final host = initialRole == WifiDirectRole.pcHost;
        final target = host
            ? WifiDirectRole.androidHost
            : WifiDirectRole.pcHost;
        nativeState.addAll({
          'wifiDirectRole': initialRole.name,
          'connected': true,
          'running': true,
        });
        final closing = Completer<Map<String, dynamic>>();
        respond = (call) async =>
            call.method == 'leaveWifiDirectGroup' ? closing.future : null;
        await mount(tester);
        expect(selected(tester), initialRole);
        await tester.tap(
          roleLabel(host ? 'Join Android group' : 'Create on this PC'),
        );
        await tester.pump();
        expect(selected(tester), initialRole);
        expect(
          calls.where((c) => c.method == 'leaveWifiDirectGroup'),
          hasLength(1),
        );
        expect(
          tester
              .widget<SegmentedButton<WifiDirectRole>>(
                find.byType(SegmentedButton<WifiDirectRole>),
              )
              .onSelectionChanged,
          isNull,
        );

        nativeState.addAll({'connected': false, 'running': false});
        closing.complete({'ok': true});
        await tester.pump();
        expect(selected(tester), target);
        await tester.pump(const Duration(seconds: 3));
        await tester.pump();
        expect(selected(tester), target);
        expect(find.byType(QrImageView), findsNothing);
        expect(
          find.byKey(const ValueKey('standard-direct-close')),
          findsNothing,
        );
        if (host) {
          await tester.enterText(
            find.widgetWithText(TextField, 'Wi-Fi Direct SSID'),
            'DIRECT-NEXT-PHONE',
          );
          await tester.enterText(
            find.widgetWithText(TextField, 'Wi-Fi Direct passphrase'),
            'nextpassword',
          );
          await tester.pump(const Duration(seconds: 3));
          expect(find.text('DIRECT-NEXT-PHONE'), findsOneWidget);
          expect(find.text('nextpassword'), findsOneWidget);
        } else {
          expect(
            tester
                .widget<FilledButton>(
                  find.widgetWithText(FilledButton, 'Check and create group'),
                )
                .onPressed,
            isNotNull,
          );
        }
      },
      variant: TargetPlatformVariant.only(TargetPlatform.windows),
    );
  }

  testWidgets('Windows close failure keeps the current role and group', (
    tester,
  ) async {
    nativeState['wifiDirectRole'] = 'pcHost';
    respond = (call) async {
      if (call.method == 'leaveWifiDirectGroup') {
        throw PlatformException(
          code: 'group_busy',
          message: 'Still disconnecting',
        );
      }
      return null;
    };
    await mount(tester);
    await tester.tap(roleLabel('Join Android group'));
    await tester.pump();
    expect(selected(tester), WifiDirectRole.pcHost);
    expect(find.text('Still disconnecting'), findsOneWidget);
    expect(find.byType(QrImageView), findsOneWidget);
  }, variant: TargetPlatformVariant.only(TargetPlatform.windows));
}
