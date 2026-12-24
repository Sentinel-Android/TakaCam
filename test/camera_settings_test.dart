import 'package:flutter_test/flutter_test.dart';
import 'package:phonecam_link/camera_settings.dart';

void main() {
  const modes = [
    CameraProfile(1280, 720, 30),
    CameraProfile(1280, 720, 120),
    CameraProfile(1920, 1080, 30),
    CameraProfile(1920, 1080, 60),
    CameraProfile(3840, 2160, 30),
    CameraProfile(3840, 2160, 60),
  ];
  test('telephoto switch keeps UHD and reduces only FPS', () {
    expect(CameraProfile.select(modes, 3840, 2160, 120)!.token, '3840x2160@60');
  });
  test('valid selection is never upgraded or changed', () {
    expect(CameraProfile.select(modes, 3840, 2160, 30)!.token, '3840x2160@30');
  });
  test('FPS edit preserves resolution before rate', () {
    expect(CameraProfile.select(modes, 3840, 2160, 120)!.token, '3840x2160@60');
  });
  test('unknown size selects the largest supported downgrade', () {
    expect(CameraProfile.select(modes, 2560, 1440, 60)!.token, '1920x1080@60');
  });
  test('lens without requested size chooses FHD before HD at a higher FPS', () {
    const available = [
      CameraProfile(1920, 1080, 30),
      CameraProfile(1280, 720, 120),
    ];
    expect(
      CameraProfile.select(available, 3840, 2160, 120)!.token,
      '1920x1080@30',
    );
  });
  test('empty capability list never fabricates support', () {
    expect(CameraProfile.select([], 3840, 2160, 120), isNull);
  });
  test('only HD FHD UHD and supported product frame rates enter the menu', () {
    final discovered = CameraProfile.fromCamera({
      'profilesCsv':
          '800x600@25,2560x1440@90,1280x720@30,1920x1080@60,3840x2160@120,bad,0x2@30',
    });
    expect(discovered.map((m) => m.token), [
      '1280x720@30',
      '1920x1080@60',
      '3840x2160@120',
    ]);
  });
  test(
    'automatic lenses are excluded but explicit physical cameras are retained',
    () {
      final cameras = CameraProfile.explicitCameras([
        {'id': 'auto', 'automatic': true},
        {'id': 'logical', 'selectionType': 'automatic'},
        {'id': 'physical', 'selectionType': 'physicalOutput'},
        {'id': 'direct', 'selectionType': 'direct'},
      ]);
      expect(cameras.map((c) => c['id']), ['physical', 'direct']);
    },
  );
}
