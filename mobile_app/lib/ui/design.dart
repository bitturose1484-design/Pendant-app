import 'dart:math' as math;
import 'package:flutter/material.dart';

const ink = Color(0xff080a0c);
const panel = Color(0xff14181c);
const line = Color(0xff272d32);
const ice = Color(0xff70e7f7);
const muted = Color(0xffa2aab3);
const pale = Color(0xfff2f5f7);
const mono = TextStyle(
  fontSize: 11,
  fontWeight: FontWeight.w600,
  letterSpacing: 1.7,
  color: muted,
);
const body = TextStyle(fontSize: 15, height: 1.5, color: muted);
const title = TextStyle(
  fontSize: 28,
  letterSpacing: -.9,
  height: 1.15,
  fontWeight: FontWeight.w600,
);
const heading = TextStyle(
  fontSize: 18,
  letterSpacing: -.35,
  fontWeight: FontWeight.w600,
);

ThemeData get pendantTheme => ThemeData(
  useMaterial3: true,
  brightness: Brightness.dark,
  colorScheme: const ColorScheme.dark(
    primary: ice,
    onPrimary: ink,
    secondary: ice,
    surface: ink,
    onSurface: pale,
    surfaceContainer: panel,
    outline: line,
    outlineVariant: line,
  ),
  scaffoldBackgroundColor: ink,
  dividerColor: line,
  appBarTheme: const AppBarTheme(
    backgroundColor: ink,
    surfaceTintColor: Colors.transparent,
  ),
  inputDecorationTheme: InputDecorationTheme(
    filled: true,
    fillColor: panel,
    labelStyle: const TextStyle(color: muted),
    border: OutlineInputBorder(
      borderRadius: BorderRadius.circular(16),
      borderSide: BorderSide.none,
    ),
  ),
  filledButtonTheme: FilledButtonThemeData(
    style: FilledButton.styleFrom(
      minimumSize: const Size(0, 54),
      textStyle: const TextStyle(
        fontFamily: 'Roboto',
        fontWeight: FontWeight.w700,
        fontSize: 16,
      ),
    ),
  ),
  outlinedButtonTheme: OutlinedButtonThemeData(
    style: OutlinedButton.styleFrom(
      minimumSize: const Size(0, 52),
      side: const BorderSide(color: line),
    ),
  ),
  listTileTheme: const ListTileThemeData(
    iconColor: muted,
    subtitleTextStyle: TextStyle(color: muted, fontSize: 13),
  ),
);

class Sheet extends StatelessWidget {
  const Sheet(this.children, {super.key, this.padding = EdgeInsets.zero});
  final List<Widget> children;
  final EdgeInsets padding;
  @override
  Widget build(BuildContext context) => Material(
    color: panel,
    clipBehavior: Clip.antiAlias,
    shape: RoundedRectangleBorder(
      borderRadius: BorderRadius.circular(22),
      side: const BorderSide(color: line),
    ),
    child: Padding(
      padding: padding,
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: children,
      ),
    ),
  );
}

class Section extends StatelessWidget {
  const Section(this.name, {super.key, this.trailing});
  final String name;
  final Widget? trailing;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.only(top: 24, bottom: 12),
    child: Row(
      children: [
        Expanded(child: Text(name, style: heading)),
        ?trailing,
      ],
    ),
  );
}

class PageList extends StatelessWidget {
  const PageList(this.children, {super.key});
  final List<Widget> children;
  @override
  Widget build(BuildContext context) => ListView(
    padding: const EdgeInsets.fromLTRB(20, 22, 20, 32),
    children: children,
  );
}

class Metric extends StatelessWidget {
  const Metric(this.name, this.value, {super.key});
  final String name, value;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 10),
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Expanded(child: Text(name, style: body)),
        Expanded(
          child: Text(
            value,
            textAlign: TextAlign.right,
            style: body.copyWith(color: pale),
          ),
        ),
      ],
    ),
  );
}

class Signal extends StatelessWidget {
  const Signal({super.key, this.size = 24, this.color = ice});
  final double size;
  final Color color;
  @override
  Widget build(BuildContext context) => SizedBox(
    width: size,
    height: size,
    child: Row(
      mainAxisAlignment: MainAxisAlignment.spaceBetween,
      children: [
        for (final h in [.33, .72, 1.0, .55, .28])
          Container(
            width: size * .12,
            height: size * h,
            decoration: BoxDecoration(
              color: color,
              borderRadius: BorderRadius.circular(size),
            ),
          ),
      ],
    ),
  );
}

class PendantArt extends StatelessWidget {
  const PendantArt({super.key, this.active = false, this.height = 226});
  final bool active;
  final double height;
  @override
  Widget build(BuildContext context) => ExcludeSemantics(
    child: TweenAnimationBuilder<double>(
      tween: Tween(begin: 0, end: 1),
      duration: Duration(
        milliseconds: MediaQuery.disableAnimationsOf(context) ? 0 : 650,
      ),
      curve: Curves.easeOutCubic,
      builder: (_, value, child) => Transform.translate(
        offset: Offset(0, 12 * (1 - value)),
        child: Opacity(opacity: value, child: child),
      ),
      child: CustomPaint(
        size: Size(double.infinity, height),
        painter: _PendantPainter(active),
      ),
    ),
  );
}

/// Schematic product illustration. All detail scales with logical pixels.
class _PendantPainter extends CustomPainter {
  const _PendantPainter(this.active);
  final bool active;
  @override
  void paint(Canvas c, Size s) {
    final scale = math.min(s.width / 306, s.height / 230);
    c.translate(s.width / 2, s.height / 2);
    c.scale(scale);
    final p = Paint()..isAntiAlias = true;
    final accent = active ? ice : const Color(0xffb3c2ca);
    // Engraved calibration track.
    for (int i = 0; i < 96; i++) {
      final major = i % 8 == 0;
      p
        ..strokeWidth = major ? 1.35 : .85
        ..color = major ? accent.withValues(alpha: .4) : line;
      c.drawLine(Offset(0, major ? -97 : -101), const Offset(0, -105), p);
      c.rotate(math.pi / 48);
    }
    p
      ..style = PaintingStyle.stroke
      ..strokeWidth = .7
      ..color = line;
    c.drawCircle(Offset.zero, 88, p);
    p
      ..style = PaintingStyle.fill
      ..shader = RadialGradient(
        colors: [
          ice.withValues(alpha: active ? 0.18 : 0.065),
          Colors.transparent,
        ],
      ).createShader(const Rect.fromLTRB(-110, -110, 110, 110));
    c.drawCircle(Offset.zero, 110, p);
    p.shader = null;
    c.rotate(.17);
    void capsule(
      double width,
      double height,
      double y,
      List<Color> colors, {
      double x = 0,
      double radius = 40,
    }) {
      final rect = Rect.fromCenter(
        center: Offset(x, y),
        width: width,
        height: height,
      );
      p
        ..style = PaintingStyle.fill
        ..shader = LinearGradient(
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
          colors: colors,
        ).createShader(rect);
      c.drawRRect(RRect.fromRectAndRadius(rect, Radius.circular(radius)), p);
      p.shader = null;
    }

    const metal = [
      Color(0xffc2cbd0),
      Color(0xff485155),
      Color(0xff121719),
      Color(0xff748189),
    ];
    const dark = [Color(0xff252d31), Color(0xff080a0b)];
    capsule(31, 38, -70, metal);
    capsule(23, 32, -69, dark);
    capsule(19, 29, -68, [ink, ink]);
    capsule(86, 151, 6, metal);
    capsule(86, 149, 5, dark);
    capsule(7, 26, -5, metal, x: 42);
    capsule(86, 148, 2, metal, x: -3);
    capsule(84, 146, 2, dark, x: -3);
    capsule(80, 142, 2, [
      const Color(0xff41494e),
      const Color(0xff202529),
      const Color(0xff101316),
    ], x: -3);
    capsule(68, 130, 2, [
      const Color(0xff353d42),
      const Color(0xff1d2226),
      const Color(0xff111417),
    ], x: -3);
    c.translate(-3, 0);
    for (int i = -2; i <= 2; i++) {
      final h = [7.0, 17.0, 26.0, 14.0, 8.0][i + 2];
      p
        ..strokeWidth = 3
        ..strokeCap = StrokeCap.round
        ..color = accent;
      c.drawLine(Offset(i * 6, -6 - h / 2), Offset(i * 6, -6 + h / 2), p);
    }
    for (int i = -2; i <= 2; i++) {
      for (int j = -2; j <= 2; j++) {
        if (i * i + j * j > 5) continue;
        p.color = const Color(0xff40474a);
        c.drawCircle(Offset(i * 4.5, 36.5 + j * 4), 1.3, p);
        p.color = ink;
        c.drawCircle(Offset(i * 4.5, 36 + j * 4), 1.3, p);
      }
    }
    if (active) {
      p
        ..color = ice
        ..maskFilter = const MaskFilter.blur(BlurStyle.normal, 4);
      c.drawCircle(const Offset(0, -46), 4, p);
      p.maskFilter = null;
    }
    p.color = active ? ice : Colors.black;
    c.drawCircle(const Offset(0, -46), 2.3, p);
  }

  @override
  bool shouldRepaint(_PendantPainter old) => old.active != active;
}
