import 'package:flutter/material.dart';

/// The same responsive 4:5 split and margins as RakkoDock. Only the layout
/// changes on resize. Session state belongs to the parent screen.
class CameraWorkspace extends StatelessWidget {
  const CameraWorkspace({
    super.key,
    required this.status,
    required this.connection,
    required this.controls,
    required this.quality,
    this.banner,
  });
  final Widget status, connection, controls, quality;
  final Widget? banner;

  @override
  Widget build(BuildContext context) {
    const gap = SizedBox(height: 14);
    final network = Column(
      key: const ValueKey('network-panel'),
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [status, gap, connection],
    );
    final camera = Column(
      key: const ValueKey('camera-panel'),
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [controls, gap, quality],
    );
    return SafeArea(
      child: Align(
        alignment: Alignment.topCenter,
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 1120),
          child: LayoutBuilder(
            builder: (context, bounds) => SingleChildScrollView(
              padding: const EdgeInsets.fromLTRB(18, 18, 18, 32),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.stretch,
                children: [
                  if (banner != null) ...[banner!, gap],
                  if (bounds.maxWidth >= 900)
                    Row(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Expanded(flex: 4, child: network),
                        const SizedBox(width: 16),
                        Expanded(flex: 5, child: camera),
                      ],
                    )
                  else ...[
                    network,
                    gap,
                    camera,
                  ],
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}
