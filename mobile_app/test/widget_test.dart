import 'dart:io';
import 'dart:ui' as ui;
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pendant_app/main.dart';
import 'package:pendant_app/data/store.dart';
import 'package:pendant_app/device/bridge.dart';
import 'package:pendant_app/device/phone.dart';
import 'package:pendant_app/gateway.dart';
import 'package:sqflite/sqflite.dart';

class _Store extends Fake implements LocalStore {
  final values = <String, dynamic>{};
  final turns = <Turn>[];
  @override
  Future<Json> settings() async => values;
  @override
  Future<void> save(Json changes) async => values.addAll(changes);
  @override
  Future<List<Turn>> read(int days) async => turns;
  @override
  Future<void> record(Turn turn, int days) async {
    if (days > 0) turns.insert(0, turn);
  }

  @override
  Future<void> delete([int? id]) async => turns.clear();
  @override
  Database get db => _Db();
}

class _Db extends Fake implements Database {
  @override
  Future<void> close() async {}
}

Future<Gateway> launch(
  WidgetTester tester, {
  Size size = const Size(390, 844),
}) async {
  tester.view.devicePixelRatio = 1;
  tester.view.physicalSize = size;
  addTearDown(tester.view.reset);
  final store = _Store();
  final app = Gateway(open: () async => store);
  await tester.pumpWidget(
    ProviderScope(
      overrides: [gateway.overrideWith((_) => app)],
      child: const RepaintBoundary(
        key: ValueKey('screen'),
        child: PendantApp(),
      ),
    ),
  );
  await tester.pumpAndSettle();
  return app;
}

Future<void> preview(WidgetTester tester, String name) async {
  if (!const bool.fromEnvironment('PREVIEW')) return;
  final frame = tester.renderObject<RenderRepaintBoundary>(
    find.byKey(const ValueKey('screen')),
  );
  await tester.runAsync(() async {
    final image = await frame.toImage(pixelRatio: 2);
    final data = await image.toByteData(format: ui.ImageByteFormat.png);
    await File('build/$name.png').writeAsBytes(data!.buffer.asUint8List());
    image.dispose();
  });
}

Future<void> tapText(WidgetTester tester, String label) async {
  if (find.text(label).evaluate().isEmpty &&
      find.byType(ListView).evaluate().isNotEmpty) {
    final list = find
        .descendant(
          of: find.byType(ListView).first,
          matching: find.byType(Scrollable),
        )
        .first;
    await tester.scrollUntilVisible(
      find.text(label),
      140,
      scrollable: list,
      maxScrolls: 12,
    );
  }
  expect(find.text(label), findsWidgets, reason: 'Missing action $label');
  final target = find.text(label).last;
  if (target.hitTestable().evaluate().isEmpty) {
    await tester.ensureVisible(target);
  }
  await tester.pumpAndSettle();
  await tester.tap(target);
  await tester.pumpAndSettle();
}

void main() {
  setUpAll(() async {
    final root = Platform.environment['FLUTTER_ROOT'];
    if (root == null) return;
    final path = '$root/bin/cache/artifacts/material_fonts';
    Future<ByteData> read(String file) async =>
        ByteData.sublistView(await File('$path/$file').readAsBytes());
    if (File('$path/roboto-regular.ttf').existsSync()) {
      await (FontLoader('Roboto')
            ..addFont(read('roboto-regular.ttf'))
            ..addFont(read('roboto-medium.ttf'))
            ..addFont(read('roboto-bold.ttf')))
          .load();
      await (FontLoader(
        'MaterialIcons',
      )..addFont(read('materialicons-regular.otf'))).load();
    }
  });
  testWidgets(
    'welcome, simulation, navigation, local chat and history deletion',
    (tester) async {
      final g = await launch(tester);
      expect(find.text('Get started'), findsOneWidget);
      await preview(tester, 'intro');
      await tapText(tester, 'Start with a simulated pendant');
      expect(g.simulated, isTrue);
      expect(find.text('Simulator connected'), findsOneWidget);
      await preview(tester, 'home');
      await tapText(tester, 'Device');
      await tapText(tester, 'Status light');
      expect(g.status!['led'], true);
      await tapText(tester, 'Assistant');
      await tester.enterText(find.byType(TextField), 'battery');
      await tester.tap(find.byTooltip('Send'));
      await tester.pumpAndSettle();
      expect(find.text('Simulator battery is 84%.'), findsOneWidget);
      expect(g.history, hasLength(1));
      await tapText(tester, 'Settings');
      await tapText(tester, 'Delete all conversations');
      await tapText(tester, 'Continue');
      expect(g.thread, isEmpty);
      expect(g.history, isEmpty);
      await tapText(tester, 'Device');
      expect(g.tab, 2);
      await tester.drag(find.byType(ListView).first, const Offset(0, 600));
      await tester.pumpAndSettle();
      await tapText(tester, 'Disconnect');
      expect(g.status, isNull);
      expect(g.online, isFalse);
    },
  );
  testWidgets(
    'small phone, unavailable USB, microphone denial, provider validation',
    (tester) async {
      final messenger = tester.binding.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(phone, (call) async {
        if (call.method == 'listen') throw PlatformException(code: 'denied');
        if (call.method == 'usb.open') throw PlatformException(code: 'device');
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(phone, null));
      final g = await launch(tester, size: const Size(320, 568));
      await tapText(tester, 'Get started');
      expect(g.status, isNull);
      await tapText(tester, 'Talk on phone');
      expect(g.listening, isFalse);
      expect(
        find.textContaining('Microphone permission denied'),
        findsOneWidget,
      );
      await tapText(tester, 'Device');
      await tapText(tester, 'Connect USB');
      expect(g.status, isNull);
      expect(find.textContaining('USB unavailable'), findsOneWidget);
      await tapText(tester, 'Settings');
      await tapText(tester, 'Local commands');
      await tapText(tester, 'Local commands');
      await tapText(tester, 'Compatible endpoint');
      await tapText(tester, 'Enable provider');
      expect(find.textContaining('Enter a model'), findsOneWidget);
      expect(g.online, isFalse);
    },
  );
  testWidgets('dictation needs review and never sends automatically', (
    tester,
  ) async {
    final messenger = tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(
      phone,
      (call) async => call.method == 'listen' ? 'बैटरी' : null,
    );
    addTearDown(() => messenger.setMockMethodCallHandler(phone, null));
    final g = await launch(tester);
    await tapText(tester, 'Get started');
    await tapText(tester, 'Talk on phone');
    expect(find.text('बैटरी'), findsOneWidget);
    expect(g.thread, isEmpty);
    expect(g.requests, 0);
  });
}
