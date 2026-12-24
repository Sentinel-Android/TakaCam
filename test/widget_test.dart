import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:phonecam_link/main.dart';
import 'package:qr_flutter/qr_flutter.dart';

void main() {
  testWidgets('TakaCam renders', (WidgetTester tester) async {
    await tester.pumpWidget(const PhoneCamApp());
    expect(find.text('TakaCam'), findsOneWidget);
  });

  testWidgets('phone layout does not overflow at 393 by 852', (
    WidgetTester tester,
  ) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(393, 852);
    addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.view.resetPhysicalSize);

    await tester.pumpWidget(const PhoneCamApp());
    await tester.pump();
  });

  testWidgets(
    'PC-hosted Wi-Fi Direct QR renders without intrinsic layout errors',
    (WidgetTester tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(1200, 900);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);

      const channel = MethodChannel('com.adityavarma.phonecam/control');
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
            if (call.method == 'getState') {
              return <String, dynamic>{
                'running': false,
                'connected': false,
                'status': 'Ready',
                'address': '—',
                'wifiDirectSupported': true,
                'wifiDirectActive': true,
                'wifiDirectStatus':
                    'PC-hosted Wi-Fi Direct is ready. Scan the QR code on Android.',
                'wifiDirectSsid': 'DIRECT-3L-PhoneCam-PC',
                'wifiDirectPassphrase': 'PC95RHZHEFDL',
              };
            }
            if (call.method == 'listCameras' || call.method == 'listDecoders') {
              return <dynamic>[];
            }
            return <String, dynamic>{'ok': true};
          });
      addTearDown(
        () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(channel, null),
      );

      await tester.pumpWidget(const PhoneCamApp());
      await tester.pump();

      await tester.tap(find.text('USB · ADB').first);
      await tester.pumpAndSettle();
      await tester.tap(find.text('Wi-Fi Direct').last);
      await tester.pump();

      expect(find.byType(QrImageView), findsOneWidget);
      expect(tester.takeException(), isNull);
    },
    variant: TargetPlatformVariant.only(TargetPlatform.windows),
  );

  testWidgets(
    'Join Android group credentials remain editable during state polling',
    (WidgetTester tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(1200, 1000);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);

      const channel = MethodChannel('com.adityavarma.phonecam/control');
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
            if (call.method == 'getState') {
              return <String, dynamic>{
                'running': false,
                'connected': false,
                'status': 'Ready',
                'address': '—',
                'wifiDirectSupported': true,
                'wifiDirectActive': true,
                'wifiDirectStatus': 'PC-hosted group ready',
                'wifiDirectSsid': 'DIRECT-PC-OLD',
                'wifiDirectPassphrase': 'OLDPASSWORD',
              };
            }
            if (call.method == 'listCameras' || call.method == 'listDecoders') {
              return <dynamic>[];
            }
            return <String, dynamic>{'ok': true};
          });
      addTearDown(
        () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(channel, null),
      );

      await tester.pumpWidget(const PhoneCamApp());
      await tester.pump();
      await tester.tap(find.text('USB · ADB').first);
      await tester.pumpAndSettle();
      await tester.tap(find.text('Wi-Fi Direct').last);
      await tester.pump();
      await tester.tap(find.text('Join Android group'));
      await tester.pump();

      final ssid = find.widgetWithText(TextField, 'Wi-Fi Direct SSID');
      final passphrase = find.widgetWithText(
        TextField,
        'Wi-Fi Direct passphrase',
      );
      await tester.enterText(ssid, 'DIRECT-PHONE-NEW');
      await tester.enterText(passphrase, 'NEWPASSWORD');
      await tester.pump(const Duration(seconds: 3));

      expect(find.text('DIRECT-PHONE-NEW'), findsOneWidget);
      expect(find.text('NEWPASSWORD'), findsOneWidget);
    },
    variant: TargetPlatformVariant.only(TargetPlatform.windows),
  );

  testWidgets(
    'connection stays visibly busy and device-list panels are absent',
    (WidgetTester tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(1200, 900);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);

      final connectResult = Completer<Map<String, dynamic>>();
      var connectCalls = 0;
      const channel = MethodChannel('com.adityavarma.phonecam/control');
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (call) async {
            if (call.method == 'getState') {
              return <String, dynamic>{
                'running': false,
                'connected': false,
                'status': 'Ready',
                'address': '—',
              };
            }
            if (call.method == 'listCameras' || call.method == 'listDecoders') {
              return <dynamic>[];
            }
            if (call.method == 'connect') {
              connectCalls++;
              return connectResult.future;
            }
            return <String, dynamic>{'ok': true};
          });
      addTearDown(
        () => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
            .setMockMethodCallHandler(channel, null),
      );

      await tester.pumpWidget(const PhoneCamApp());
      await tester.pump();

      expect(find.text('Available phones'), findsNothing);
      expect(find.text('Connected PCs'), findsNothing);

      await tester.tap(find.text('Connect'));
      await tester.pump();

      expect(find.text('Connecting…'), findsOneWidget);
      expect(connectCalls, 1);
      await tester.tap(find.text('Connecting…'));
      await tester.pump();
      expect(connectCalls, 1);

      connectResult.complete(<String, dynamic>{'message': 'Connected'});
      await tester.pump();
      expect(find.text('Connected'), findsOneWidget);
    },
    variant: TargetPlatformVariant.only(TargetPlatform.windows),
  );
}
