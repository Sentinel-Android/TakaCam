import 'dart:async';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:phonecam_link/stable.dart' as stable;
import 'package:phonecam_link/experimental/home.dart' as advanced;

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  for (final experimental in [false, true]) {
    final label = experimental ? 'Advanced' : 'Standard';
    final channel = MethodChannel(
      experimental
          ? 'com.adityavarma.phonecam/experimental'
          : 'com.adityavarma.phonecam/control',
    );
    late Map<String, dynamic> state;
    late List<MethodCall> calls;
    Completer<Map<String, dynamic>>? pendingPoll;
    var rejectBitrate = false;
    final cameras = [
      {
        'id': 'system',
        'name': 'Automatic (system lens selection)',
        'automatic': true,
        'facing': 'rear',
        'opticalScale': 1.0,
        'profiles': ['1920x1080@30'],
      },
      {
        'id': 'main',
        'name': 'Main physical',
        'facing': 'rear',
        'opticalScale': 1.0,
        'profiles': [
          '1280x720@30',
          '320x240@30',
          '2560x1440@60',
          '1920x1080@30',
          '1920x1080@60',
          '3840x2160@60',
          '3840x2160@120',
        ],
      },
      {
        'id': 'tele',
        'name': 'Tele physical',
        'facing': 'rear',
        'opticalScale': 5.0,
        'profiles': [
          '1920x1080@30',
          '1920x1080@60',
          '3840x2160@30',
          '3840x2160@60',
        ],
      },
    ];
    setUp(() {
      calls = [];
      pendingPoll = null;
      rejectBitrate = false;
      state = {
        'running': true,
        'connected': true,
        'cameraId': 'main',
        'width': 3840,
        'height': 2160,
        'fps': 120,
        'bitrate': 6000000,
        'mode': 'wifi',
      };
      messenger.setMockMethodCallHandler(channel, (call) async {
        calls.add(call);
        if (call.method == 'getState') {
          final delayed = pendingPoll;
          pendingPoll = null;
          return delayed?.future ?? Map.of(state);
        }
        if (call.method == 'listCameras') return cameras;
        if (call.method.startsWith('list')) return <dynamic>[];
        if (call.method == 'setCamera') {
          state['cameraId'] = (call.arguments as Map)['cameraId'];
          state['fps'] = 60;
          return {...state, 'ok': true};
        }
        if (call.method == 'setStreamConfig') {
          if (rejectBitrate) {
            return {'ok': false, 'error': 'Bitrate unsupported by encoder'};
          }
          state.addAll(Map<String, dynamic>.from(call.arguments as Map));
          return {...state, 'ok': true};
        }
        return {'ok': true};
      });
    });
    tearDown(() => messenger.setMockMethodCallHandler(channel, null));
    Future<void> mount(WidgetTester tester) async {
      tester.view.devicePixelRatio = 1;
      tester.view.physicalSize = const Size(1500, 2200);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.view.resetPhysicalSize);
      await tester.pumpWidget(
        experimental
            ? const advanced.PhoneCamApp(
                home: advanced.HomeScreen(transport: 'wifi'),
              )
            : const stable.PhoneCamApp(
                home: stable.HomeScreen(transport: 'wifi'),
              ),
      );
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 100));
    }

    testWidgets(
      '$label Android: camera controls omit development checks and exports',
      (tester) async {
        await mount(tester);
        for (final label in [
          'Copy camera diagnostics',
          'Share diagnostics',
          'Check camera compatibility',
          'Lens visual test',
        ]) {
          expect(find.text(label), findsNothing);
        }
        expect(find.text('Lens'), findsOneWidget);
        expect(
          calls.where(
            (call) => [
              'copyCameraDiagnostics',
              'shareCameraDiagnostics',
              'getCameraDiagnostics',
              'openCameraCompatibility',
              'openLensVisualCheck',
            ].contains(call.method),
          ),
          isEmpty,
        );
        await tester.pumpWidget(const SizedBox.shrink());
      },
      variant: TargetPlatformVariant.only(TargetPlatform.android),
    );

    for (final platform in [TargetPlatform.android, TargetPlatform.windows]) {
      testWidgets(
        '$label ${platform.name}: connected menus keep only HD FHD UHD and explicit lenses',
        (tester) async {
          await mount(tester);
          await tester.tap(find.byKey(const ValueKey('resolution-3840x2160')));
          await tester.pumpAndSettle();
          expect(find.text('HD · 720p'), findsWidgets);
          expect(find.text('FHD · 1080p'), findsWidgets);
          expect(find.text('UHD · 2160p'), findsWidgets);
          expect(find.text('320 × 240'), findsNothing);
          expect(find.text('2560 × 1440'), findsNothing);
          await tester.tap(find.text('UHD · 2160p').last);
          await tester.pumpAndSettle();
          await tester.tap(find.byKey(const ValueKey('camera-main')));
          await tester.pumpAndSettle();
          expect(find.text('Automatic (system lens selection)'), findsNothing);
          expect(find.text('Tele physical'), findsWidgets);
          await tester.pumpWidget(const SizedBox.shrink());
        },
        variant: TargetPlatformVariant.only(platform),
      );
      testWidgets(
        '$label ${platform.name}: in-progress capture rebuild locks controls and polling unlocks after rollback',
        (tester) async {
          state['settingsApplying'] = true;
          await mount(tester);
          expect(
            tester
                .widget<DropdownButton<String>>(
                  find.descendant(
                    of: find.byKey(const ValueKey('resolution-3840x2160')),
                    matching: find.byType(DropdownButton<String>),
                  ),
                )
                .onChanged,
            isNull,
          );
          state['settingsApplying'] = false;
          state['fps'] = 60;
          state['status'] = 'Previous working settings restored';
          await tester.pump(const Duration(seconds: 2));
          await tester.pumpAndSettle();
          expect(find.byKey(const ValueKey('fps-60')), findsOneWidget);
          expect(
            tester
                .widget<DropdownButton<String>>(
                  find.descendant(
                    of: find.byKey(const ValueKey('resolution-3840x2160')),
                    matching: find.byType(DropdownButton<String>),
                  ),
                )
                .onChanged,
            isNotNull,
          );
          expect(
            find.text('Previous working settings restored'),
            findsOneWidget,
          );
          await tester.pumpWidget(const SizedBox.shrink());
        },
        variant: TargetPlatformVariant.only(platform),
      );
      testWidgets(
        '$label ${platform.name}: rejected bitrate keeps working configuration and shows error',
        (tester) async {
          await mount(tester);
          rejectBitrate = true;
          final dropdown = find.byKey(const ValueKey('bitrate-6'));
          await tester.ensureVisible(dropdown);
          await tester.tap(dropdown);
          await tester.pumpAndSettle();
          await tester.tap(find.text('24 Mb/s').last);
          await tester.pumpAndSettle();
          expect(find.byKey(const ValueKey('bitrate-6')), findsOneWidget);
          expect(find.text('Bitrate unsupported by encoder'), findsOneWidget);
          expect(state['bitrate'], 6000000);
          await tester.pumpWidget(const SizedBox.shrink());
        },
        variant: TargetPlatformVariant.only(platform),
      );
      testWidgets(
        '$label ${platform.name}: stale poll cannot undo physical lens selection',
        (tester) async {
          await mount(tester);
          final oldState = Map<String, dynamic>.of(state);
          final poll = Completer<Map<String, dynamic>>();
          pendingPoll = poll;
          await tester.pump(const Duration(seconds: 2));
          await tester.pump();
          final dropdown = find.byKey(const ValueKey('camera-main'));
          await tester.ensureVisible(dropdown);
          await tester.tap(dropdown);
          await tester.pumpAndSettle();
          await tester.tap(find.text('Tele physical').last);
          await tester.pumpAndSettle();
          poll.complete(oldState);
          await tester.pumpAndSettle();
          expect(find.byKey(const ValueKey('camera-tele')), findsOneWidget);
          expect(find.byKey(const ValueKey('fps-60')), findsOneWidget);
          await tester.pumpWidget(const SizedBox.shrink());
        },
        variant: TargetPlatformVariant.only(platform),
      );
      testWidgets(
        '$label ${platform.name}: idle lens selection survives status polling',
        (tester) async {
          state['running'] = false;
          state['connected'] = false;
          await mount(tester);
          final dropdown = find.byKey(const ValueKey('camera-main'));
          await tester.ensureVisible(dropdown);
          await tester.tap(dropdown);
          await tester.pumpAndSettle();
          await tester.tap(find.text('Tele physical').last);
          await tester.pumpAndSettle();
          await tester.pump(const Duration(seconds: 3));
          await tester.pumpAndSettle();
          expect(find.byKey(const ValueKey('camera-tele')), findsOneWidget);
          expect(calls.where((call) => call.method == 'setCamera'), isEmpty);
          await tester.pumpWidget(const SizedBox.shrink());
        },
        variant: TargetPlatformVariant.only(platform),
      );
      testWidgets(
        '$label ${platform.name}: UHD60 remains UHD and FPS options match resolution',
        (tester) async {
          await mount(tester);
          var dropdown = find.byKey(const ValueKey('fps-120'));
          await tester.ensureVisible(dropdown);
          await tester.tap(dropdown);
          await tester.pumpAndSettle();
          expect(find.text('30 fps'), findsNothing);
          await tester.tap(find.text('60 fps').last);
          await tester.pumpAndSettle();
          final command = calls.lastWhere(
            (call) => call.method == 'setStreamConfig',
          );
          expect((command.arguments as Map)['width'], 3840);
          expect((command.arguments as Map)['height'], 2160);
          expect((command.arguments as Map)['fps'], 60);
          expect(find.byKey(const ValueKey('fps-60')), findsOneWidget);
          await tester.pumpWidget(const SizedBox.shrink());
        },
        variant: TargetPlatformVariant.only(platform),
      );
      testWidgets(
        '$label ${platform.name}: bitrate dropdown sends Mbps as bits/s',
        (tester) async {
          await mount(tester);
          final dropdown = find.byKey(const ValueKey('bitrate-6'));
          await tester.ensureVisible(dropdown);
          await tester.tap(dropdown);
          await tester.pumpAndSettle();
          await tester.tap(find.text('24 Mb/s').last);
          await tester.pumpAndSettle();
          final command = calls.lastWhere(
            (call) => call.method == 'setStreamConfig',
          );
          expect((command.arguments as Map)['bitrate'], 24000000);
          expect((command.arguments as Map)['width'], 3840);
          expect((command.arguments as Map)['fps'], 120);
          await tester.pumpWidget(const SizedBox.shrink());
        },
        variant: TargetPlatformVariant.only(platform),
      );
      testWidgets(
        '$label ${platform.name}: physical lens change retains UHD at 60 FPS',
        (tester) async {
          await mount(tester);
          final dropdown = find.byKey(const ValueKey('camera-main'));
          await tester.ensureVisible(dropdown);
          await tester.tap(dropdown);
          await tester.pumpAndSettle();
          await tester.tap(find.text('Tele physical').last);
          await tester.pumpAndSettle();
          expect(
            calls.where((call) => call.method == 'setCamera').last.arguments,
            {'cameraId': 'tele'},
          );
          expect(
            find.byKey(const ValueKey('resolution-3840x2160')),
            findsOneWidget,
          );
          expect(find.byKey(const ValueKey('fps-60')), findsOneWidget);
          await tester.pumpWidget(const SizedBox.shrink());
        },
        variant: TargetPlatformVariant.only(platform),
      );
    }
  }
}
