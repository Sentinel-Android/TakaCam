import 'package:flutter/material.dart';

/// This preference belongs to the selected network transport, never to ADB.
class AdvancedModeControl extends StatelessWidget {
  const AdvancedModeControl({
    super.key,
    required this.enabled,
    required this.busy,
    required this.onChanged,
  });

  final bool enabled;
  final bool busy;
  final Future<void> Function()? onChanged;

  @override
  Widget build(BuildContext context) => CameraToggle(
    contentPadding: EdgeInsets.zero,
    title: const Text('Advanced mode'),
    subtitle: const Text(
      'Discover TakaCam devices and manage multiple camera streams. Enable on both ends.',
    ),
    value: enabled,
    onChanged: busy || onChanged == null ? null : (_) => onChanged!(),
  );
}

/// Keep the label readable without making blank row space an input target.
class CameraToggle extends StatelessWidget {
  const CameraToggle({
    super.key,
    required this.title,
    this.subtitle,
    required this.value,
    required this.onChanged,
    required this.contentPadding,
  });
  final EdgeInsetsGeometry contentPadding;
  final Widget title;
  final Widget? subtitle;
  final bool value;
  final ValueChanged<bool>? onChanged;
  @override
  Widget build(BuildContext context) => MergeSemantics(
    child: Padding(
      padding: contentPadding,
      child: Row(
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              mainAxisSize: MainAxisSize.min,
              children: [
                DefaultTextStyle.merge(
                  style: Theme.of(context).textTheme.bodyLarge!,
                  child: title,
                ),
                if (subtitle != null) ...[
                  const SizedBox(height: 4),
                  DefaultTextStyle.merge(
                    style: Theme.of(context).textTheme.bodyMedium!.copyWith(
                      color: Theme.of(context).colorScheme.onSurfaceVariant,
                    ),
                    child: subtitle!,
                  ),
                ],
              ],
            ),
          ),
          const SizedBox(width: 12),
          Switch.adaptive(value: value, onChanged: onChanged),
        ],
      ),
    ),
  );
}
