import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:phonecam_link/advanced_mode_control.dart';

void main() {
  testWidgets('Mirror and Advanced mode only respond on their switches', (
    t,
  ) async {
    int changes = 0;
    await t.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: Column(
            children: [
              AdvancedModeControl(
                enabled: false,
                busy: false,
                onChanged: () async {
                  changes++;
                },
              ),
              CameraToggle(
                title: const Text('Mirror horizontally'),
                value: false,
                contentPadding: EdgeInsets.zero,
                onChanged: (_) {
                  changes++;
                },
              ),
            ],
          ),
        ),
      ),
    );
    for (final title in ['Advanced mode', 'Mirror horizontally']) {
      final label = find.text(title);
      await t.tapAt(t.getCenter(label));
      await t.tapAt(Offset(540, t.getCenter(label).dy));
      await t.pumpAndSettle();
      expect(changes, 0);
    }
    for (final finder in [
      find.byType(Switch).first,
      find.byType(Switch).last,
    ]) {
      await t.tap(finder);
      await t.pumpAndSettle();
    }
    expect(changes, 2);
  });
}
