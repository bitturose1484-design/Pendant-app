import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';

import '../data/store.dart';
import '../device/bridge.dart';

enum Engine {
  commands('Local commands'),
  openai('OpenAI', 'https://api.openai.com/v1'),
  gemini('Gemini', 'https://generativelanguage.googleapis.com/v1beta/openai'),
  local('Local server'),
  custom('Compatible endpoint'),
  dxgpt('DXGPT adapter');

  const Engine(this.title, [this.base = '']);
  final String title, base;
}

class Endpoint {
  Endpoint(this.engine, this.model, String address)
    : base = Uri.parse(engine.base.isEmpty ? address : engine.base) {
    if (engine == Engine.commands ||
        base.scheme != 'https' ||
        base.host.isEmpty ||
        base.hasQuery ||
        base.hasFragment ||
        base.userInfo.isNotEmpty ||
        model.isEmpty ||
        model.length > 120 ||
        model.contains(RegExp(r'[\x00-\x1f]'))) {
      throw const FormatException(
        'Enter a model and HTTPS API base without credentials or query parameters.',
      );
    }
    if (engine == Engine.local &&
        !['localhost', '127.0.0.1', '::1'].contains(base.host)) {
      throw const FormatException(
        'Local server requires HTTPS on this phone’s loopback address.',
      );
    }
  }
  final Engine engine;
  final String model;
  final Uri base;
  Uri get uri => base.replace(
    path: '${base.path.replaceFirst(RegExp(r'/+$'), '')}/chat/completions',
  );
  String get identity => '${engine.name}:$base';
  String get keyName => 'provider_${base64Url.encode(utf8.encode(identity))}';
  bool get needsKey => engine == Engine.openai || engine == Engine.gemini;
}

class Vault {
  const Vault();
  static const _storage = FlutterSecureStorage();
  Future<void> write(Endpoint target, String key) =>
      _storage.write(key: target.keyName, value: key);
  Future<String?> read(Endpoint target) => _storage.read(key: target.keyName);
  Future<void> clear() => _storage.deleteAll();
}

/// Offline commands never send a request or execute model output as a command.
String localReply(String message, Json? status) {
  final query = message.toLowerCase();
  final simulated = status?['simulated'] == true;
  final source = simulated ? 'Simulator' : 'USB pendant';
  if (RegExp(r'battery|charge|बैटरी').hasMatch(query)) {
    if (status == null) {
      return 'No pendant connected. Open Device to connect via USB or start a simulation.';
    }
    return status['battery'] == null
        ? '$source does not report battery level.'
        : '$source battery is ${status['battery']}%.';
  }
  if (RegExp(r'status|health|स्थिति').hasMatch(query)) {
    if (status == null) return 'Phone only. No pendant connected.';
    return '$source responded on SSDKM-BRIDGE $version. Firmware ${status['firmware']}.';
  }
  if (RegExp(r'\btime\b|समय').hasMatch(query)) {
    final now = DateTime.now();
    return 'Local time is ${now.hour.toString().padLeft(2, '0')}:${now.minute.toString().padLeft(2, '0')}.';
  }
  if (RegExp(r'\bdate\b|तारीख').hasMatch(query)) {
    return 'Today is ${DateTime.now().toIso8601String().split("T").first}.';
  }
  return 'I can check pendant status, battery, date or time offline. For open-ended questions, choose a model in Settings.';
}

class Completion {
  HttpClient? _client;
  bool _cancelled = false;
  int? tokens;

  void cancel() {
    _cancelled = true;
    _client?.close(force: true);
  }

  Stream<String> run(
    Endpoint endpoint,
    String? key,
    String prompt,
    List<Turn> context,
  ) async* {
    if (_cancelled) return;
    if (endpoint.needsKey && (key == null || key.isEmpty)) {
      throw StateError('Missing key');
    }
    final client = _client = HttpClient()
      ..connectionTimeout = const Duration(seconds: 10);
    final deadline = Timer(
      const Duration(seconds: 90),
      () => client.close(force: true),
    );
    try {
      final req = await client
          .postUrl(endpoint.uri)
          .timeout(const Duration(seconds: 12));
      req.followRedirects = false;
      req.headers.contentType = ContentType.json;
      req.headers.set(HttpHeaders.acceptHeader, 'text/event-stream');
      if (key != null && key.isNotEmpty) {
        req.headers.set(HttpHeaders.authorizationHeader, 'Bearer $key');
      }
      req.add(
        utf8.encode(
          jsonEncode({
            'stream': true,
            'model': endpoint.model,
            if (endpoint.engine == Engine.openai)
              'stream_options': {'include_usage': true},
            'messages': [
              for (final turn in context) ...[
                {'role': 'user', 'content': turn.question},
                {'role': 'assistant', 'content': turn.answer},
              ],
              {'role': 'user', 'content': prompt},
            ],
          }),
        ),
      );
      final response = await req.close().timeout(const Duration(seconds: 25));
      if (response.statusCode != 200) {
        throw const HttpException('Provider rejected request');
      }
      yield* parse(response.timeout(const Duration(seconds: 25)));
    } finally {
      deadline.cancel();
      client.close(force: true);
    }
  }

  Stream<String> parse(Stream<List<int>> stream) async* {
    int bytes = 0, characters = 0;
    final lines = stream
        .map((chunk) {
          bytes += chunk.length;
          if (bytes > 2097152) throw const FormatException('Stream too large');
          return chunk;
        })
        .transform(utf8.decoder)
        .transform(const LineSplitter());
    bool finished = false;
    await for (final line in lines) {
      if (_cancelled) return;
      if (!line.startsWith('data:')) continue;
      final data = line.substring(5).trim();
      if (data == '[DONE]') {
        finished = true;
        break;
      }
      final json = jsonDecode(data) as Json;
      if (json.containsKey('error')) {
        throw const FormatException('Provider error');
      }
      final count = json['usage']?['total_tokens'];
      if (count is int) tokens = count;
      final choices = json['choices'] as List;
      if (choices.isEmpty) continue;
      if (choices.first['finish_reason'] != null) finished = true;
      final fragment = choices.first['delta']?['content'];
      if (fragment is String && fragment.isNotEmpty) {
        characters += fragment.length;
        if (characters > 16000) throw const FormatException('Reply too long');
        yield fragment;
      }
    }
    if (!finished || characters == 0) {
      throw const FormatException('Incomplete response');
    }
  }
}
