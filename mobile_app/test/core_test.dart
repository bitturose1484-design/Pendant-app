import 'dart:convert';
import 'dart:io';

import 'package:flutter_test/flutter_test.dart';
import 'package:pendant_app/assistant/engine.dart';
import 'package:pendant_app/data/store.dart';
import 'package:pendant_app/device/bridge.dart';
import 'package:sqflite_common_ffi/sqflite_ffi.dart';

void main() {
  test('reject duplicate JSON fields and reused simulator IDs', () async {
    const first =
        '{"v":"1.0","deviceId":"sim-01","id":"r1","type":"controls.set","ts":0,"seq":1,"payload":{"led":true},"error":null,"ack":"request"}';
    expect(
      () => decodeFrame(
        first.replaceFirst('"led":true', '"led":false,"led":true'),
      ),
      throwsFormatException,
    );
    final transport = Loopback();
    await transport.exchange(first);
    await expectLater(
      transport.exchange(first.replaceFirst('"seq":1', '"seq":2')),
      throwsStateError,
    );
  });

  test('shared Python and firmware contract fixtures', () {
    final examples = jsonDecode(
      File('../shared_protocol/vectors.json').readAsStringSync(),
    );
    for (final frame in examples['valid']) {
      expect(decodeFrame(jsonEncode(frame)), frame);
    }
    for (final frame in examples['invalid']) {
      expect(
        () => decodeFrame(jsonEncode(frame)),
        throwsFormatException,
        reason: frame.toString(),
      );
    }
  });

  test('local simulator, controls, disconnect and fresh session', () async {
    final session = Session(Loopback());
    final state = await session.send('status.get');
    expect(state['simulated'], true);
    expect(localReply('Battery?', state), contains('Simulator battery is 84%'));
    expect(
      (await session.send('controls.set', {
        'led': true,
        'volume': 23,
      }))['volume'],
      23,
    );
    expect((await session.send('status.get'))['led'], true);
    await expectLater(
      session.send('controls.set', {'muted': 1}),
      throwsFormatException,
    );
    expect(await session.send('ping'), isEmpty);
    await session.transport.close();
    await expectLater(session.send('status.get'), throwsStateError);
    expect((await Session(Loopback()).send('status.get'))['muted'], true);
  });

  test('credential scope includes endpoint and engine', () {
    final a = Endpoint(Engine.custom, 'a', 'https://host.test/v1');
    final b = Endpoint(Engine.custom, 'a', 'https://second.test/v1');
    expect(a.keyName, isNot(b.keyName));
    expect(a.uri.toString(), 'https://host.test/v1/chat/completions');
    expect(
      Endpoint(Engine.openai, 'model', 'https://other.test').base.host,
      'api.openai.com',
    );
    expect(
      Endpoint(Engine.gemini, 'model', '').uri.path,
      '/v1beta/openai/chat/completions',
    );
    for (final address in [
      'http://example.test',
      'https://a@host',
      'https://host?token=foo',
      'garbage',
    ]) {
      expect(() => Endpoint(Engine.dxgpt, 'm', address), throwsFormatException);
    }
    expect(
      () => Endpoint(Engine.local, 'm', 'https://127.0.0.1.example.org'),
      throwsFormatException,
    );
  });

  test('split UTF-8 streaming, token usage and interruption', () async {
    final data = utf8.encode(
      'data: {"choices":[{"delta":{"content":"नमस्ते"}}]}\n\n'
      'data: {"choices":[],"usage":{"total_tokens":7}}\n\ndata: [DONE]\n',
    );
    final engine = Completion();
    expect(
      await engine.parse(Stream.fromIterable(data.map((i) => [i]))).join(),
      'नमस्ते',
    );
    expect(engine.tokens, 7);
    engine.cancel();
    expect(await engine.parse(Stream.value(data)).join(), '');
    await expectLater(
      Completion()
          .parse(Stream.value(utf8.encode('data: {"choices":[]}\n')))
          .join(),
      throwsFormatException,
    );
  });

  test(
    'offline SQLite survives reopen, purges expired content and never stores keys',
    () async {
      sqfliteFfiInit();
      final dir = Directory.systemTemp.createTempSync('pendant_');
      final file = '${dir.path}/test.db';
      Future<LocalStore> open() =>
          LocalStore.open(factory: databaseFactoryFfi, file: file);
      final store = await open();
      await store.save({'onboarded': true, 'simVolume': 25, 'retention': 7});
      await expectLater(
        store.save({'apiKey': 'do not store'}),
        throwsArgumentError,
      );
      final now = DateTime.now().millisecondsSinceEpoch;
      await store.record(Turn('Expired', 'old', 'test', now - 2 * 86400000), 7);
      await store.record(Turn('Current', 'response', 'test', now), 7);
      await store.db.close();
      final next = await open();
      expect((await next.settings())['simVolume'], 25);
      expect((await next.read(7)).length, 2);
      await next.save({'retention': 1});
      final recent = (await next.read(7)).single;
      expect(recent.question, 'Current');
      await next.delete(recent.id);
      expect(await next.read(7), isEmpty);
      await next.record(Turn('No history', 'response', 'test', now), 0);
      expect(await next.read(7), isEmpty);
      await next.db.close();
      dir.deleteSync(recursive: true);
    },
  );
}
