import 'dart:math' as math;
import 'dart:ui';

import 'package:material_ui/material_ui.dart';

import 'idj_theme.dart';

/// Draws a delicate round-cap hand-drawn dashed sketch rim (1:1 with SwiftUI `StrokeStyle(lineWidth: 1, lineCap: .round, dash: [5.5, 3.8])`).
class SketchRimPainter extends CustomPainter {
  final Color color;
  final double radius;
  final double strokeWidth;
  final double dash;
  final double gap;
  final bool circle;

  const SketchRimPainter({
    required this.color,
    this.radius = 14,
    this.strokeWidth = 1.0,
    this.dash = 5.5,
    this.gap = 3.8,
    this.circle = false,
  });

  @override
  void paint(Canvas canvas, Size size) {
    if (size.width <= 1 || size.height <= 1) return;
    final paint = Paint()
      ..color = color
      ..style = PaintingStyle.stroke
      ..strokeWidth = strokeWidth
      ..strokeCap = StrokeCap.round;

    final inset = strokeWidth / 2;
    final rect = Rect.fromLTWH(inset, inset, size.width - strokeWidth, size.height - strokeWidth);
    final Path path = Path();
    if (circle) {
      path.addOval(rect);
    } else {
      final r = math.min(radius, math.min(rect.width, rect.height) / 2);
      path.addRRect(RRect.fromRectAndRadius(rect, Radius.circular(r)));
    }

    final Path dashed = Path();
    for (final metric in path.computeMetrics()) {
      double dist = 0;
      while (dist < metric.length) {
        final end = math.min(dist + dash, metric.length);
        dashed.addPath(metric.extractPath(dist, end), Offset.zero);
        dist += dash + gap;
      }
    }
    canvas.drawPath(dashed, paint);
  }

  @override
  bool shouldRepaint(covariant SketchRimPainter old) =>
      old.color != color ||
      old.radius != radius ||
      old.strokeWidth != strokeWidth ||
      old.dash != dash ||
      old.gap != gap ||
      old.circle != circle;
}

/// Crystal-clear obsidian/paper floating dock surface (`YMDockSurface` from YimengDesignKit.swift).
/// Uses a zero-readback translucent glass surface by default so scrolling under floating rails/docks
/// stays silky on Windows ANGLE and macOS HiDPI; pass [useBackdropBlur: true] only for static modals.
class YMDockSurface extends StatelessWidget {
  final Widget child;
  final double radius;
  final EdgeInsetsGeometry? padding;
  final bool circle;
  final bool useBackdropBlur;

  const YMDockSurface({
    super.key,
    required this.child,
    this.radius = 28,
    this.padding,
    this.circle = false,
    this.useBackdropBlur = false,
  });

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final br = circle ? BorderRadius.circular(999) : BorderRadius.circular(radius);
    final surfaceColor = useBackdropBlur
        ? c.dockBg
        : c.dockBg.withValues(alpha: c.dark ? 0.92 : 0.96);
    final inner = CustomPaint(
      foregroundPainter: SketchRimPainter(
        color: c.sketchRim,
        radius: radius,
        dash: 6.0,
        gap: 4.0,
        circle: circle,
      ),
      child: Material(
        color: surfaceColor,
        child: padding != null ? Padding(padding: padding!, child: child) : child,
      ),
    );
    return RepaintBoundary(
      child: Container(
        decoration: BoxDecoration(
          borderRadius: br,
          boxShadow: [
            BoxShadow(
              color: Colors.black.withValues(alpha: c.dark ? 0.44 : 0.11),
              blurRadius: 20,
              offset: const Offset(0, 8),
            ),
          ],
        ),
        child: ClipRRect(
          borderRadius: br,
          child: useBackdropBlur
              ? BackdropFilter(
                  filter: ImageFilter.blur(sigmaX: 8, sigmaY: 8),
                  child: inner,
                )
              : inner,
        ),
      ),
    );
  }
}

/// Unified obsidian/paper control surface for search pills, toolbar capsules, round icon buttons (`YMControlSurface`).
class YMControlSurface extends StatefulWidget {
  final Widget child;
  final VoidCallback? onTap;
  final double radius;
  final bool circle;
  final bool onMedia;
  final bool focused;
  final EdgeInsetsGeometry? padding;
  final double? width;
  final double? height;
  final String? tooltip;

  const YMControlSurface({
    super.key,
    required this.child,
    this.onTap,
    this.radius = 999,
    this.circle = false,
    this.onMedia = false,
    this.focused = false,
    this.padding,
    this.width,
    this.height,
    this.tooltip,
  });

  @override
  State<YMControlSurface> createState() => _YMControlSurfaceState();
}

class _YMControlSurfaceState extends State<YMControlSurface> {
  bool _hovered = false;

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final br = widget.circle ? BorderRadius.circular(999) : BorderRadius.circular(widget.radius);
    final rimColor = widget.focused
        ? c.accentLine
        : _hovered
        ? (widget.onMedia || c.dark ? Colors.white.withValues(alpha: 0.30) : Colors.black.withValues(alpha: 0.22))
        : (widget.onMedia ? c.sketchRimOnMedia : c.sketchRim);
    final bgColor = widget.onMedia ? c.controlBgOnMedia : c.controlBg;

    Widget surface = CustomPaint(
      foregroundPainter: SketchRimPainter(
        color: rimColor,
        radius: widget.radius,
        strokeWidth: widget.focused ? 1.2 : 1.0,
        dash: 5.5,
        gap: 3.8,
        circle: widget.circle,
      ),
      child: AnimatedContainer(
        duration: const Duration(milliseconds: 140),
        width: widget.width,
        height: widget.height,
        padding: widget.padding,
        color: bgColor,
        child: widget.child,
      ),
    );
    // Only apply GPU BackdropFilter when directly floating over media artwork.
    // Applying per-pill BackdropFilter across dozens of chips / nested inside YMDockSurface
    // causes severe frame drops on Windows D3D/Skia during typing and scrolling.
    if (widget.onMedia) {
      surface = BackdropFilter(filter: ImageFilter.blur(sigmaX: 14, sigmaY: 14), child: surface);
    }
    Widget clipped = ClipRRect(borderRadius: br, child: surface);
    if (widget.onTap != null) {
      clipped = GestureDetector(onTap: widget.onTap, behavior: HitTestBehavior.opaque, child: clipped);
    }
    Widget content = MouseRegion(
      cursor: widget.onTap != null ? SystemMouseCursors.click : SystemMouseCursors.basic,
      onEnter: (_) => setState(() => _hovered = true),
      onExit: (_) => setState(() => _hovered = false),
      child: clipped,
    );
    if (widget.tooltip != null) {
      content = Tooltip(message: widget.tooltip!, child: content);
    }
    return content;
  }
}

/// Unified Obsidian Doodle input field (`DSTextField` upgraded with round-cap lime-focus sketch rim).
class YMTextField extends StatefulWidget {
  final TextEditingController controller;
  final String placeholder;
  final IconData? leadingIcon;
  final bool obscureText;
  final bool mono;
  final ValueChanged<String>? onSubmitted;
  final ValueChanged<String>? onChanged;
  final FocusNode? focusNode;

  const YMTextField({
    super.key,
    required this.controller,
    required this.placeholder,
    this.leadingIcon,
    this.obscureText = false,
    this.mono = false,
    this.onSubmitted,
    this.onChanged,
    this.focusNode,
  });

  @override
  State<YMTextField> createState() => _YMTextFieldState();
}

class _YMTextFieldState extends State<YMTextField> {
  late FocusNode _node;
  bool _focused = false;

  @override
  void initState() {
    super.initState();
    _node = widget.focusNode ?? FocusNode();
    _focused = _node.hasFocus;
    _node.addListener(_onFocus);
  }

  @override
  void didUpdateWidget(covariant YMTextField oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.focusNode != widget.focusNode) {
      _node.removeListener(_onFocus);
      if (oldWidget.focusNode == null) _node.dispose();
      _node = widget.focusNode ?? FocusNode();
      _focused = _node.hasFocus;
      _node.addListener(_onFocus);
    }
  }

  void _onFocus() {
    if (mounted && _focused != _node.hasFocus) {
      setState(() => _focused = _node.hasFocus);
    }
  }

  @override
  void dispose() {
    _node.removeListener(_onFocus);
    if (widget.focusNode == null) _node.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return YMControlSurface(
      radius: 14,
      focused: _focused,
      height: 42,
      padding: const EdgeInsets.symmetric(horizontal: 13),
      child: Row(
        children: [
          if (widget.leadingIcon != null) ...[
            Icon(widget.leadingIcon, size: 16, color: _focused ? c.accent : c.tertiary),
            const SizedBox(width: 9),
          ],
          Expanded(
            child: TextField(
              controller: widget.controller,
              focusNode: _node,
              obscureText: widget.obscureText,
              onSubmitted: widget.onSubmitted,
              onChanged: widget.onChanged,
              cursorColor: c.accent,
              style: TextStyle(
                color: c.text,
                fontSize: 13.5,
                fontFamily: widget.mono ? IdjFonts.mono : null,
                fontFamilyFallback: widget.mono ? IdjFonts.monoFallback : null,
              ),
              decoration: InputDecoration(
                isDense: true,
                border: InputBorder.none,
                hintText: widget.placeholder,
                hintStyle: TextStyle(color: c.tertiary, fontSize: 13.5),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// Double-pass crayon stroke navigation glyphs (1:1 with `YMTabGlyph` in YimengDesignKit.swift).
enum YMTabGlyph { home, discover, player, comic, novel, music, telegram, plugins, profile, search }
enum YMTabGlyph { home, discover, player, tvbox, comic, novel, music, telegram, plugins, profile, search }

class YMTabIcon extends StatelessWidget {
  final YMTabGlyph glyph;
  final double size;
  final bool active;
  final Color? colorOverride;

  const YMTabIcon({super.key, required this.glyph, this.size = 21, this.active = false, this.colorOverride});

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final ink = colorOverride ?? (active ? c.accent : c.text.withValues(alpha: 0.68));
    return SizedBox(
      width: size,
      height: size,
      child: CustomPaint(
        painter: _YMTabIconPainter(glyph: glyph, ink: ink, active: active),
      ),
    );
  }
}

class _YMTabIconPainter extends CustomPainter {
  final YMTabGlyph glyph;
  final Color ink;
  final bool active;

  const _YMTabIconPainter({required this.glyph, required this.ink, required this.active});

  Path _buildPath(double s) {
    final p = Path();
    switch (glyph) {
      case YMTabGlyph.home:
        p.moveTo(0.50 * s, 0.14 * s);
        p.lineTo(0.88 * s, 0.46 * s);
        p.lineTo(0.78 * s, 0.46 * s);
        p.lineTo(0.78 * s, 0.86 * s);
        p.lineTo(0.56 * s, 0.86 * s);
        p.lineTo(0.56 * s, 0.62 * s);
        p.lineTo(0.44 * s, 0.62 * s);
        p.lineTo(0.44 * s, 0.86 * s);
        p.lineTo(0.22 * s, 0.86 * s);
        p.lineTo(0.22 * s, 0.46 * s);
        p.lineTo(0.12 * s, 0.46 * s);
        p.close();
        break;
      case YMTabGlyph.discover:
        p.addOval(Rect.fromCircle(center: Offset(0.50 * s, 0.50 * s), radius: 0.36 * s));
        p.moveTo(0.64 * s, 0.36 * s);
        p.lineTo(0.54 * s, 0.54 * s);
        p.lineTo(0.36 * s, 0.64 * s);
        p.lineTo(0.46 * s, 0.46 * s);
        p.close();
        break;
      case YMTabGlyph.player:
        p.addRRect(
          RRect.fromRectAndRadius(Rect.fromLTWH(0.12 * s, 0.20 * s, 0.76 * s, 0.60 * s), Radius.circular(0.14 * s)),
        );
        p.moveTo(0.42 * s, 0.37 * s);
        p.lineTo(0.64 * s, 0.50 * s);
        p.lineTo(0.42 * s, 0.63 * s);
        p.close();
        break;
      case YMTabGlyph.tvbox:
        p.moveTo(0.34 * s, 0.14 * s);
        p.lineTo(0.50 * s, 0.30 * s);
        p.moveTo(0.66 * s, 0.14 * s);
        p.lineTo(0.50 * s, 0.30 * s);
        p.addRRect(
          RRect.fromRectAndRadius(Rect.fromLTWH(0.14 * s, 0.30 * s, 0.72 * s, 0.54 * s), Radius.circular(0.14 * s)),
        );
        p.moveTo(0.44 * s, 0.47 * s);
        p.lineTo(0.62 * s, 0.57 * s);
        p.lineTo(0.44 * s, 0.67 * s);
        p.close();
        break;
      case YMTabGlyph.comic:
        p.addRRect(
          RRect.fromRectAndRadius(Rect.fromLTWH(0.14 * s, 0.16 * s, 0.32 * s, 0.68 * s), Radius.circular(0.08 * s)),
        );
        p.addRRect(
          RRect.fromRectAndRadius(Rect.fromLTWH(0.54 * s, 0.16 * s, 0.32 * s, 0.68 * s), Radius.circular(0.08 * s)),
        );
        break;
      case YMTabGlyph.novel:
        p.addRRect(
          RRect.fromRectAndRadius(Rect.fromLTWH(0.18 * s, 0.14 * s, 0.64 * s, 0.72 * s), Radius.circular(0.08 * s)),
        );
        p.moveTo(0.34 * s, 0.14 * s);
        p.lineTo(0.34 * s, 0.86 * s);
        p.moveTo(0.44 * s, 0.32 * s);
        p.lineTo(0.70 * s, 0.32 * s);
        p.moveTo(0.44 * s, 0.44 * s);
        p.lineTo(0.70 * s, 0.44 * s);
        break;
      case YMTabGlyph.music:
        p.addOval(Rect.fromLTWH(0.17 * s, 0.63 * s, 0.22 * s, 0.18 * s));
        p.addOval(Rect.fromLTWH(0.55 * s, 0.56 * s, 0.22 * s, 0.18 * s));
        p.moveTo(0.38 * s, 0.71 * s);
        p.lineTo(0.38 * s, 0.22 * s);
        p.lineTo(0.76 * s, 0.16 * s);
        p.lineTo(0.76 * s, 0.64 * s);
        break;
      case YMTabGlyph.telegram:
        p.moveTo(0.86 * s, 0.16 * s);
        p.lineTo(0.12 * s, 0.46 * s);
        p.lineTo(0.38 * s, 0.56 * s);
        p.lineTo(0.48 * s, 0.84 * s);
        p.lineTo(0.60 * s, 0.66 * s);
        p.lineTo(0.76 * s, 0.80 * s);
        p.close();
        p.moveTo(0.84 * s, 0.18 * s);
        p.lineTo(0.38 * s, 0.56 * s);
        break;
      case YMTabGlyph.plugins:
        p.moveTo(0.16 * s, 0.30 * s);
        p.lineTo(0.84 * s, 0.30 * s);
        p.moveTo(0.16 * s, 0.52 * s);
        p.lineTo(0.84 * s, 0.52 * s);
        p.moveTo(0.16 * s, 0.74 * s);
        p.lineTo(0.84 * s, 0.74 * s);
        p.addOval(Rect.fromCircle(center: Offset(0.36 * s, 0.30 * s), radius: 0.08 * s));
        p.addOval(Rect.fromCircle(center: Offset(0.64 * s, 0.52 * s), radius: 0.08 * s));
        p.addOval(Rect.fromCircle(center: Offset(0.42 * s, 0.74 * s), radius: 0.08 * s));
        break;
      case YMTabGlyph.profile:
        p.addOval(Rect.fromCircle(center: Offset(0.50 * s, 0.32 * s), radius: 0.16 * s));
        p.moveTo(0.20 * s, 0.84 * s);
        p.quadraticBezierTo(0.22 * s, 0.58 * s, 0.50 * s, 0.58 * s);
        p.quadraticBezierTo(0.78 * s, 0.58 * s, 0.80 * s, 0.84 * s);
        break;
      case YMTabGlyph.search:
        p.addOval(Rect.fromLTWH(0.18 * s, 0.14 * s, 0.52 * s, 0.52 * s));
        p.moveTo(0.62 * s, 0.58 * s);
        p.lineTo(0.86 * s, 0.84 * s);
        break;
    }
    return p;
  }

  @override
  void paint(Canvas canvas, Size size) {
    final s = math.min(size.width, size.height);
    final path = _buildPath(s);
    final lw = active ? 1.85 : 1.55;

    // Pass 1: offset crayon shadow stroke
    canvas.save();
    canvas.translate(0.65, 0.7);
    canvas.drawPath(
      path,
      Paint()
        ..color = ink.withValues(alpha: 0.32)
        ..style = PaintingStyle.stroke
        ..strokeWidth = lw * 0.82
        ..strokeCap = StrokeCap.round
        ..strokeJoin = StrokeJoin.round,
    );
    canvas.restore();

    // Pass 2: crisp main stroke
    canvas.drawPath(
      path,
      Paint()
        ..color = ink
        ..style = PaintingStyle.stroke
        ..strokeWidth = lw
        ..strokeCap = StrokeCap.round
        ..strokeJoin = StrokeJoin.round,
    );
  }

  @override
  bool shouldRepaint(covariant _YMTabIconPainter old) => old.glyph != glyph || old.ink != ink || old.active != active;
}

/// Top source tab with organic hand-drawn `YMScribbleCircle` + curved `YMScribbleUnderline`.
class YMDoodleTab extends StatelessWidget {
  final String label;
  final bool active;
  final VoidCallback onTap;

  const YMDoodleTab({super.key, required this.label, required this.active, required this.onTap});

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return MouseRegion(
      cursor: SystemMouseCursors.click,
      child: GestureDetector(
        onTap: onTap,
        behavior: HitTestBehavior.opaque,
        child: CustomPaint(
          painter: active ? _ScribbleCircleAndUnderlinePainter(color: c.accent, seed: label.hashCode) : null,
          child: Padding(
            padding: const EdgeInsets.fromLTRB(12, 6, 12, 8),
            child: Text(
              label,
              style: TextStyle(
                color: active ? c.text : c.secondary,
                fontSize: active ? 15.5 : 14.5,
                fontWeight: active ? FontWeight.w800 : FontWeight.w500,
                height: 1.18,
              ),
            ),
          ),
        ),
      ),
    );
  }
}

class _ScribbleCircleAndUnderlinePainter extends CustomPainter {
  final Color color;
  final int seed;

  const _ScribbleCircleAndUnderlinePainter({required this.color, required this.seed});

  @override
  void paint(Canvas canvas, Size size) {
    // Subtle hand-drawn organic oval framing the active label cleanly without colliding with underline
    final cx = size.width / 2;
    final cy = (size.height - 4) / 2;
    final rx = size.width * 0.48;
    final ry = (size.height - 6) * 0.45;
    final oval = Path();
    const steps = 36;
    for (int i = 0; i <= steps; i++) {
      final t = i / steps;
      final a = t * 2 * math.pi * 1.04 - 0.35;
      final wob = 1.0 + 0.03 * math.sin(a * 3 + (seed % 17));
      final x = cx + math.cos(a) * wob * rx;
      final y = cy + math.sin(a) * wob * ry;
      if (i == 0) {
        oval.moveTo(x, y);
      } else {
        oval.lineTo(x, y);
      }
    }
    canvas.drawPath(
      oval,
      Paint()
        ..color = color.withValues(alpha: 0.26)
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.25
        ..strokeCap = StrokeCap.round,
    );

    // Crisp highlighter underline neatly beneath the oval
    final uw = math.min(30.0, size.width * 0.56);
    final ux = (size.width - uw) / 2;
    final uy = size.height - 1.8;
    final ul = Path()
      ..moveTo(ux, uy + 0.4)
      ..quadraticBezierTo(ux + uw / 2, uy - 1.4, ux + uw, uy + 0.1);
    canvas.drawPath(
      ul,
      Paint()
        ..color = color
        ..style = PaintingStyle.stroke
        ..strokeWidth = 2.6
        ..strokeCap = StrokeCap.round,
    );
  }

  @override
  bool shouldRepaint(covariant _ScribbleCircleAndUnderlinePainter old) => old.color != color || old.seed != seed;
}

/// Section header with 4-point `YMDoodleSparkle` + heavy title + short curved underline (`DSSectionHeader`).
class YMDoodleSectionHeader extends StatelessWidget {
  final String title;
  final String? note;
  final Widget? trailing;

  const YMDoodleSectionHeader({super.key, required this.title, this.note, this.trailing});

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return Row(
      crossAxisAlignment: CrossAxisAlignment.center,
      children: [
        Transform.rotate(
          angle: -0.17,
          child: SizedBox(width: 11, height: 11, child: CustomPaint(painter: _SparklePainter(c.accent))),
        ),
        const SizedBox(width: 7),
        CustomPaint(
          painter: _ShortUnderlinePainter(c.accent.withValues(alpha: 0.65)),
          child: Padding(
            padding: const EdgeInsets.only(bottom: 4),
            child: Text(
              title,
              style: TextStyle(color: c.text, fontSize: 17.5, fontWeight: FontWeight.w800, letterSpacing: -0.2),
            ),
          ),
        ),
        if (note != null && note!.isNotEmpty) ...[
          const SizedBox(width: 10),
          Text(note!, style: TextStyle(color: c.secondary, fontSize: 12.5)),
        ],
        const Spacer(),
        ?trailing,
      ],
    );
  }
}

class _SparklePainter extends CustomPainter {
  final Color color;
  const _SparklePainter(this.color);

  @override
  void paint(Canvas canvas, Size size) {
    final cx = size.width / 2;
    final cy = size.height / 2;
    final rx = size.width * 0.48;
    final ry = size.height * 0.48;
    final p = Path()
      ..moveTo(cx, cy - ry)
      ..quadraticBezierTo(cx + rx * 0.14, cy - ry * 0.14, cx + rx, cy)
      ..quadraticBezierTo(cx + rx * 0.14, cy + ry * 0.14, cx, cy + ry)
      ..quadraticBezierTo(cx - rx * 0.14, cy + ry * 0.14, cx - rx, cy)
      ..quadraticBezierTo(cx - rx * 0.14, cy - ry * 0.14, cx, cy - ry)
      ..close();
    canvas.drawPath(p, Paint()..color = color);
  }

  @override
  bool shouldRepaint(covariant _SparklePainter old) => old.color != color;
}

class _ShortUnderlinePainter extends CustomPainter {
  final Color color;
  const _ShortUnderlinePainter(this.color);

  @override
  void paint(Canvas canvas, Size size) {
    final w = math.min(40.0, size.width * 0.72);
    final p = Path()
      ..moveTo(0, size.height - 0.4)
      ..quadraticBezierTo(w * 0.5, size.height - 1.9, w, size.height - 0.6);
    canvas.drawPath(
      p,
      Paint()
        ..color = color
        ..style = PaintingStyle.stroke
        ..strokeWidth = 2.1
        ..strokeCap = StrokeCap.round,
    );
  }

  @override
  bool shouldRepaint(covariant _ShortUnderlinePainter old) => old.color != color;
}

/// Hand-drawn lime crayon-wave switch (`YMToggleStyle` from YimengDesignKit.swift).
class YMToggleSwitch extends StatelessWidget {
  final bool value;
  final ValueChanged<bool> onChanged;

  const YMToggleSwitch({super.key, required this.value, required this.onChanged});

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return MouseRegion(
      cursor: SystemMouseCursors.click,
      child: GestureDetector(
        onTap: () => onChanged(!value),
        child: SizedBox(
          width: 48,
          height: 26,
          child: CustomPaint(
            foregroundPainter: value
                ? null
                : SketchRimPainter(color: c.text.withValues(alpha: 0.24), radius: 999, dash: 3.0, gap: 3.0),
            child: AnimatedContainer(
              duration: const Duration(milliseconds: 180),
              curve: Curves.easeOutCubic,
              decoration: BoxDecoration(
                color: value ? c.accent : c.text.withValues(alpha: 0.08),
                borderRadius: BorderRadius.circular(999),
              ),
              child: Stack(
                alignment: Alignment.center,
                children: [
                  if (value)
                    Positioned(
                      left: 6,
                      child: SizedBox(
                        width: 19,
                        height: 10,
                        child: CustomPaint(painter: _StaticWavePainter(c.onAccent.withValues(alpha: 0.36))),
                      ),
                    ),
                  AnimatedAlign(
                    duration: const Duration(milliseconds: 180),
                    curve: Curves.easeOutCubic,
                    alignment: value ? Alignment.centerRight : Alignment.centerLeft,
                    child: Container(
                      margin: const EdgeInsets.all(3),
                      width: 20,
                      height: 20,
                      decoration: BoxDecoration(
                        color: Colors.white,
                        shape: BoxShape.circle,
                        boxShadow: [
                          BoxShadow(
                            color: Colors.black.withValues(alpha: 0.25),
                            blurRadius: 3,
                            offset: const Offset(0, 1),
                          ),
                        ],
                      ),
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}

class _StaticWavePainter extends CustomPainter {
  final Color color;
  const _StaticWavePainter(this.color);

  @override
  void paint(Canvas canvas, Size size) {
    final p = Path();
    const steps = 28;
    for (int i = 0; i <= steps; i++) {
      final t = i / steps;
      final x = t * size.width;
      final y = size.height / 2 + math.sin(t * math.pi * 6) * (size.height * 0.34);
      if (i == 0) {
        p.moveTo(x, y);
      } else {
        p.lineTo(x, y);
      }
    }
    canvas.drawPath(
      p,
      Paint()
        ..color = color
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.4
        ..strokeCap = StrokeCap.round,
    );
  }

  @override
  bool shouldRepaint(covariant _StaticWavePainter old) => old.color != color;
}

/// Animated flowing double-pass crayon wave (used in mini music dock & active vinyl state).
class YMCrayonWave extends StatefulWidget {
  final bool active;
  final double width;
  final double height;
  final Color? color;

  const YMCrayonWave({super.key, required this.active, this.width = 24, this.height = 12, this.color});

  @override
  State<YMCrayonWave> createState() => _YMCrayonWaveState();
}

class _YMCrayonWaveState extends State<YMCrayonWave> with SingleTickerProviderStateMixin {
  late AnimationController _ctrl;

  @override
  void initState() {
    super.initState();
    _ctrl = AnimationController(vsync: this, duration: const Duration(milliseconds: 2200));
    if (widget.active) _ctrl.repeat();
  }

  @override
  void didUpdateWidget(covariant YMCrayonWave old) {
    super.didUpdateWidget(old);
    if (widget.active && !_ctrl.isAnimating) {
      _ctrl.repeat();
    } else if (!widget.active && _ctrl.isAnimating) {
      _ctrl.stop();
    }
  }

  @override
  void dispose() {
    _ctrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final color = widget.color ?? context.idj.accent;
    return AnimatedBuilder(
      animation: _ctrl,
      builder: (_, _) => SizedBox(
        width: widget.width,
        height: widget.height,
        child: CustomPaint(
          painter: _FlowingWavePainter(color: color, phase: _ctrl.value * math.pi * 2),
        ),
      ),
    );
  }
}

class _FlowingWavePainter extends CustomPainter {
  final Color color;
  final double phase;

  const _FlowingWavePainter({required this.color, required this.phase});

  @override
  void paint(Canvas canvas, Size size) {
    final p = Path();
    const steps = 32;
    for (int i = 0; i <= steps; i++) {
      final t = i / steps;
      final x = t * size.width;
      final y = size.height / 2 + math.sin(t * math.pi * 6 - phase) * (size.height * 0.36);
      if (i == 0) {
        p.moveTo(x, y);
      } else {
        p.lineTo(x, y);
      }
    }
    canvas.save();
    canvas.translate(0.6, 0.7);
    canvas.drawPath(
      p,
      Paint()
        ..color = color.withValues(alpha: 0.30)
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.4
        ..strokeCap = StrokeCap.round,
    );
    canvas.restore();
    canvas.drawPath(
      p,
      Paint()
        ..color = color
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.8
        ..strokeCap = StrokeCap.round,
    );
  }

  @override
  bool shouldRepaint(covariant _FlowingWavePainter old) => old.phase != phase || old.color != color;
}

/// Segmented control (`SegmentedTabs` from DesignKit.swift): solid inverted pill thumb inside dashed rim track.
class YMSegmentedTabs extends StatelessWidget {
  final List<String> labels;
  final int selectedIndex;
  final ValueChanged<int> onChanged;
  final double height;

  const YMSegmentedTabs({
    super.key,
    required this.labels,
    required this.selectedIndex,
    required this.onChanged,
    this.height = 34,
  });

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return LayoutBuilder(
      builder: (_, box) {
        final stretch = box.hasTightWidth && box.maxWidth.isFinite;
        return CustomPaint(
          foregroundPainter: SketchRimPainter(color: c.sketchRim, radius: 999, dash: 5.0, gap: 3.5),
          child: Container(
            height: height,
            padding: const EdgeInsets.all(3),
            decoration: BoxDecoration(color: c.text.withValues(alpha: 0.06), borderRadius: BorderRadius.circular(999)),
            child: Row(
              mainAxisSize: stretch ? MainAxisSize.max : MainAxisSize.min,
              children: List.generate(labels.length, (i) {
                final on = i == selectedIndex;
                final tab = MouseRegion(
                  cursor: SystemMouseCursors.click,
                  child: GestureDetector(
                    onTap: () => onChanged(i),
                    child: AnimatedContainer(
                      duration: const Duration(milliseconds: 160),
                      padding: const EdgeInsets.symmetric(horizontal: 13),
                      alignment: Alignment.center,
                      decoration: BoxDecoration(
                        color: on ? c.text : Colors.transparent,
                        borderRadius: BorderRadius.circular(999),
                      ),
                      child: Text(
                        labels[i],
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          color: on ? c.bg : c.secondary,
                          fontSize: 12.5,
                          fontWeight: on ? FontWeight.w700 : FontWeight.w500,
                        ),
                      ),
                    ),
                  ),
                );
                return stretch ? Expanded(child: tab) : tab;
              }),
            ),
          ),
        );
      },
    );
  }
}

/// Perforated warm-paper `今日乐签` ticket stub (`YMTicketShape` from YimengDesignKit.swift).
class YMTicketStub extends StatelessWidget {
  final String tag;
  final String quote;
  final String subtitle;
  final VoidCallback? onTap;

  const YMTicketStub({super.key, required this.tag, required this.quote, required this.subtitle, this.onTap});

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final dark = c.bg == IdjColors.darkPalette.bg;
    final ticketBg = dark ? const Color(0xFF16161C) : c.paper;
    final ticketInk = dark ? const Color(0xFFF3EFE6) : c.paperInk;
    final now = DateTime.now();
    final serial = 'NO.${now.month.toString().padLeft(2, '0')}${now.day.toString().padLeft(2, '0')}';

    return MouseRegion(
      cursor: onTap != null ? SystemMouseCursors.click : SystemMouseCursors.basic,
      child: GestureDetector(
        onTap: onTap,
        child: ClipPath(
          clipper: const _TicketClipper(notchX: 86, notchRadius: 6.5),
          child: Container(
            constraints: const BoxConstraints(minHeight: 76),
            decoration: BoxDecoration(
              color: ticketBg,
              border: Border.all(
                color: dark ? c.accent.withValues(alpha: 0.24) : c.paperInk.withValues(alpha: 0.12),
                width: 1,
              ),
            ),
            child: LayoutBuilder(
              builder: (_, box) {
                final row = Row(
                  crossAxisAlignment: CrossAxisAlignment.stretch,
                  children: [
                    SizedBox(
                      width: 86,
                      child: Column(
                        mainAxisAlignment: MainAxisAlignment.center,
                        children: [
                          Text(
                            tag,
                            style: TextStyle(
                              color: dark ? c.accent : ticketInk,
                              fontSize: 12,
                              fontWeight: FontWeight.w800,
                            ),
                          ),
                          const SizedBox(height: 3),
                          Text(
                            serial,
                            style: TextStyle(
                              color: ticketInk.withValues(alpha: 0.48),
                              fontSize: 10.5,
                              fontFamily: IdjFonts.mono,
                              fontFamilyFallback: IdjFonts.monoFallback,
                            ),
                          ),
                        ],
                      ),
                    ),
                    Padding(
                      padding: const EdgeInsets.symmetric(vertical: 11),
                      child: SizedBox(
                        width: 1,
                        child: CustomPaint(painter: _VerticalDashedPainter(ticketInk.withValues(alpha: 0.24))),
                      ),
                    ),
                    Expanded(
                      child: Padding(
                        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                        child: Column(
                          mainAxisAlignment: MainAxisAlignment.center,
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              quote,
                              maxLines: 2,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(
                                color: ticketInk,
                                fontSize: 13.5,
                                height: 1.35,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                            const SizedBox(height: 4),
                            Text(
                              subtitle,
                              maxLines: 2,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(color: ticketInk.withValues(alpha: 0.58), fontSize: 11.5, height: 1.35),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ],
                );
                return box.hasBoundedHeight ? row : IntrinsicHeight(child: row);
              },
            ),
          ),
        ),
      ),
    );
  }
}

class _TicketClipper extends CustomClipper<Path> {
  final double notchX;
  final double notchRadius;

  const _TicketClipper({required this.notchX, required this.notchRadius});

  @override
  Path getClip(Size size) {
    final p = Path()..addRRect(RRect.fromRectAndRadius(Offset.zero & size, const Radius.circular(14)));
    final notches = Path()
      ..addOval(Rect.fromCircle(center: Offset(notchX, 0), radius: notchRadius))
      ..addOval(Rect.fromCircle(center: Offset(notchX, size.height), radius: notchRadius));
    return Path.combine(PathOperation.difference, p, notches);
  }

  @override
  bool shouldReclip(covariant _TicketClipper old) => old.notchX != notchX || old.notchRadius != notchRadius;
}

class _VerticalDashedPainter extends CustomPainter {
  final Color color;
  const _VerticalDashedPainter(this.color);

  @override
  void paint(Canvas canvas, Size size) {
    final paint = Paint()
      ..color = color
      ..strokeWidth = 1
      ..strokeCap = StrokeCap.round;
    double y = 0;
    while (y < size.height) {
      canvas.drawLine(Offset(0, y), Offset(0, math.min(y + 4, size.height)), paint);
      y += 7;
    }
  }

  @override
  bool shouldRepaint(covariant _VerticalDashedPainter old) => old.color != color;
}
