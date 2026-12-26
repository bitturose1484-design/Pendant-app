import 'dart:async';
import 'dart:convert';
import 'dart:math';

typedef Json = Map<String, dynamic>;
const version = '1.0';
final _token = RegExp(r'^[a-zA-Z0-9_-]{1,64}$');

bool _number(dynamic value, int lo, int hi) =>
    value is int && value >= lo && value <= hi;
bool _validToken(dynamic value) => value is String && _token.hasMatch(value);

void _require(bool valid) {
  if (!valid) throw const FormatException('Invalid SSDKM-BRIDGE frame');
}

/// Validate at the transport boundary, including simulator traffic.
Json decodeFrame(String wire) {
  _require(wire.length <= 4096 && utf8.encode(wire).length <= 4096);
  // The v1 profile contains only ASCII tokens. Count member separators before
  // jsonDecode can collapse duplicate keys, including duplicates in payload.
  _require(
    !wire.contains('\\') && !RegExp(r'[^\x09\x0a\x0d\x20-\x7e]').hasMatch(wire),
  );
  final obj = jsonDecode(wire);
  if (obj is! Json) throw const FormatException('Expected object');
  const fields = {
    'v',
    'deviceId',
    'id',
    'type',
    'ts',
    'seq',
    'payload',
    'error',
    'ack',
  };
  _require(obj.keys.toSet().containsAll(fields) && obj.length == fields.length);
  _require(
    obj['v'] == version &&
        _validToken(obj['deviceId']) &&
        _validToken(obj['id']),
  );
  _require(
    _number(obj['ts'], 0, 9007199254740991) &&
        _number(obj['seq'], 1, 2147483647),
  );
  final p = obj['payload'];
  if (p is! Json) throw const FormatException('Expected payload');
  _require(':'.allMatches(wire).length == fields.length + p.length);
  if (obj['ack'] == 'error') {
    _require(
      obj['type'] == 'error' &&
          p.isEmpty &&
          obj['error'] is String &&
          RegExp(r'^[A-Z][A-Z0-9_]{0,31}$').hasMatch(obj['error']),
    );
    return obj;
  }
  _require(obj['error'] == null);
  switch ((obj['ack'], obj['type'])) {
    case ('request', 'status.get' || 'ping') || ('ok', 'pong'):
      _require(p.isEmpty);
    case ('request', 'controls.set'):
      _require(p.isNotEmpty);
      for (final e in p.entries) {
        _require(switch (e.key) {
          'volume' => _number(e.value, 0, 100),
          'muted' || 'led' => e.value is bool,
          _ => false,
        });
      }
    case ('request', 'vibrate'):
      _require(p.length == 1 && _number(p['durationMs'], 10, 1000));
    case ('ok', 'status'):
      _require(
        p['simulated'] is bool &&
            p['firmware'] is String &&
            RegExp(r'^[a-zA-Z0-9._+-]{1,64}$').hasMatch(p['firmware']),
      );
      final hw = p['hardware'];
      _require(
        hw is List &&
            hw.length <= 16 &&
            hw.every(_validToken) &&
            hw.toSet().length == hw.length,
      );
      for (final e in p.entries) {
        _require(switch (e.key) {
          'simulated' || 'hardware' || 'firmware' => true,
          'battery' ||
          'volume' ||
          'bufferPct' => e.value == null || _number(e.value, 0, 100),
          'muted' || 'led' => e.value == null || e.value is bool,
          'rssi' => e.value == null || _number(e.value, -127, 0),
          'freeHeap' => e.value == null || _number(e.value, 0, 4294967295),
          'uptimeMs' =>
            e.value == null || _number(e.value, 0, 9007199254740991),
          _ => false,
        });
      }
    default:
      throw const FormatException('Unsupported message');
  }
  return obj;
}

abstract interface class Transport {
  String get deviceId;
  Future<String> exchange(String wire);
  Future<void> close();
}

class Session {
  Session(this.transport, {int previous = 0, this.reserve}) : _seq = previous;
  final Future<void> Function(int)? reserve;
  final int _nonce = Random.secure().nextInt(0x7fffffff);
  final Transport transport;
  int _seq;
  int? latencyMs;
  bool _busy = false;

  Future<Json> send(String type, [Json payload = const {}]) async {
    if (_busy) throw StateError('Command in progress');
    _busy = true;
    try {
      final seq = ++_seq;
      final now = DateTime.now().millisecondsSinceEpoch;
      final id = 'm${_nonce}_$seq';
      final wire = jsonEncode({
        'v': version,
        'id': id,
        'deviceId': transport.deviceId,
        'seq': seq,
        'ts': now,
        'type': type,
        'payload': payload,
        'ack': 'request',
        'error': null,
      });
      decodeFrame(wire);
      await reserve?.call(seq);
      final timer = Stopwatch()..start();
      final response = decodeFrame(
        await transport.exchange(wire).timeout(const Duration(seconds: 4)),
      );
      _require(
        response['deviceId'] == transport.deviceId &&
            response['id'] == id &&
            response['seq'] == seq,
      );
      if (response['ack'] == 'error') {
        throw StateError('Device rejected command');
      }
      _require(
        response['ack'] == 'ok' &&
            response['type'] == (type == 'ping' ? 'pong' : 'status'),
      );
      final result = response['payload'] as Json;
      if (type != 'ping') {
        _require(result['simulated'] == (transport is Loopback));
      }
      latencyMs = timer.elapsedMilliseconds;
      return result;
    } finally {
      _busy = false;
    }
  }
}

/// Explicit in-process transport. No Bluetooth, microphone or network access.
class Loopback implements Transport {
  Loopback({int volume = 50, bool led = false})
    : _state = {
        'simulated': true,
        'battery': 84,
        'muted': true,
        'volume': volume,
        'led': led,
        'firmware': 'sim-1.0',
        'freeHeap': 128000,
        'rssi': -55,
        'bufferPct': 0,
        'hardware': ['button', 'led', 'motor', 'speaker', 'mic'],
      };
  @override
  String get deviceId => 'sim-01';
  final Json _state;
  final _clock = Stopwatch()..start();
  final _recent = <String>{};
  int _last = 0;
  bool _closed = false;
  @override
  Future<String> exchange(String wire) async {
    final req = decodeFrame(wire);
    if (_closed ||
        req['deviceId'] != deviceId ||
        req['ack'] != 'request' ||
        _recent.contains(req['id']) ||
        req['seq'] <= _last) {
      throw StateError('Invalid simulation session');
    }
    _last = req['seq'];
    _recent.add(req['id']);
    if (_recent.length > 32) _recent.remove(_recent.first);
    if (req['type'] == 'controls.set') _state.addAll(req['payload'] as Json);
    final ping = req['type'] == 'ping';
    return jsonEncode({
      ...req,
      'ack': 'ok',
      'ts': DateTime.now().millisecondsSinceEpoch,
      'type': ping ? 'pong' : 'status',
      'payload': ping
          ? {}
          : {..._state, 'uptimeMs': _clock.elapsedMilliseconds},
    });
  }

  @override
  Future<void> close() async {
    _closed = true;
  }
}
