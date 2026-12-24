/// A size/rate pair reported by the phone, shared by both experiences and PC UI.
class CameraProfile {
  static const resolutions = <String, String>{
    '1280x720': 'HD · 720p',
    '1920x1080': 'FHD · 1080p',
    '3840x2160': 'UHD · 2160p',
  };
  static const frameRates = [24, 30, 60, 120];

  static List<Map<String, dynamic>> explicitCameras(
    List<Map<String, dynamic>> cameras,
  ) => cameras
      .where(
        (camera) =>
            camera['automatic'] != true &&
            camera['selectionType'] != 'automatic',
      )
      .toList();

  const CameraProfile(this.width, this.height, this.fps);
  final int width;
  final int height;
  final int fps;
  String get size => '${width}x$height';
  String get token => '$size@$fps';

  static List<CameraProfile> fromCamera(Map<String, dynamic>? camera) {
    if (camera == null) return const [];
    final raw = camera['profiles'];
    final tokens = raw is List
        ? raw.map((value) => '$value')
        : '${camera['profilesCsv'] ?? ''}'.split(',');
    return tokens
        .map((token) {
          final match = RegExp(r'^(\d+)x(\d+)@(\d+)$').firstMatch(token);
          if (match == null) return null;
          final values = [
            for (var i = 1; i <= 3; i++) int.parse(match.group(i)!),
          ];
          if (values.any((value) => value <= 0)) return null;
          return CameraProfile(values[0], values[1], values[2]);
        })
        .whereType<CameraProfile>()
        .where(
          (mode) =>
              resolutions.containsKey(mode.size) &&
              frameRates.contains(mode.fps),
        )
        .toList();
  }

  static CameraProfile? select(
    List<CameraProfile> modes,
    int width,
    int height,
    int fps,
  ) {
    if (modes.isEmpty) return null;
    for (final mode in modes) {
      if (mode.width == width && mode.height == height && mode.fps == fps) {
        return mode;
      }
    }
    final sameSize = modes
        .where((m) => m.width == width && m.height == height)
        .toList();
    var candidates = sameSize.isNotEmpty ? sameSize : modes;
    final smaller = candidates
        .where((m) => m.width <= width && m.height <= height)
        .toList();
    if (smaller.isNotEmpty) {
      final area = smaller
          .map((m) => m.width * m.height)
          .reduce((a, b) => a > b ? a : b);
      candidates = smaller.where((m) => m.width * m.height == area).toList();
    } else {
      final area = candidates
          .map((m) => m.width * m.height)
          .reduce((a, b) => a < b ? a : b);
      candidates = candidates.where((m) => m.width * m.height == area).toList();
    }
    final slower = candidates.where((m) => m.fps <= fps).toList()
      ..sort((a, b) => b.fps.compareTo(a.fps));
    if (slower.isNotEmpty) return slower.first;
    return (candidates.toList()..sort((a, b) => a.fps.compareTo(b.fps))).first;
  }
}
