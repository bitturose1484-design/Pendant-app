import 'dart:async';
import 'dart:convert';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/legacy.dart';
import 'assistant/engine.dart';
import 'data/store.dart';
import 'device/bridge.dart';
import 'device/phone.dart';

final gateway = ChangeNotifierProvider((_) => Gateway());

class Gateway extends ChangeNotifier {
  Gateway({Future<LocalStore> Function()? open, this.vault = const Vault()})
    : _open = open ?? LocalStore.open;
  final Future<LocalStore> Function() _open;
  final Vault vault;
  late final LocalStore store;
  bool loaded = false, starting = false, _disposed = false;
  String? startupError;
  final Json prefs = {};
  int tab = 0;
  List<Turn> history = [];
  final List<Turn> thread = [];
  final List<String> errors = [];
  Session? session;
  Json? status;
  bool connecting = false, sending = false, listening = false, saving = false;
  int? tokens;
  int requests = 0;
  String? notice, draftVoice;
  String pending = '', partial = '';
  Completion? _completion;
  int _generation = 0;
  bool get simulated => status?['simulated'] == true;
  bool get onboarded => prefs['onboarded'] == true;
  int get retention => prefs['retention'] ?? 7;
  bool get online => prefs['network'] == true;
  String get language => prefs['language'] ?? 'en-IN';
  Engine get selected => Engine.values.firstWhere(
    (e) => e.name == prefs['provider'],
    orElse: () => Engine.commands,
  );
  Engine get engine => online ? selected : Engine.commands;
  String get mode => simulated
      ? 'Simulation'
      : status == null
      ? 'Phone only'
      : 'USB diagnostics';
  String get battery =>
      status?['battery'] == null ? 'Unavailable' : '${status!['battery']}%';

  void update() {
    if (!_disposed) notifyListeners();
  }

  void problem(String text) {
    errors.insert(0, text);
    if (errors.length > 10) errors.removeLast();
    notice = text;
    update();
  }

  Future<void> start() async {
    if (starting || loaded) return;
    starting = true;
    startupError = null;
    update();
    try {
      final db = await _open();
      try {
        prefs.addAll(await db.settings());
        history = await db.read(retention);
      } catch (_) {
        await db.db.close();
        rethrow;
      }
      store = db;
      loaded = true;
      if (prefs['simulator'] == true) await connect(simulate: true);
    } catch (_) {
      startupError =
          'Could not open local storage. Check available space and try again.';
    } finally {
      starting = false;
      update();
    }
  }

  Future<void> _persist(Json changes) async {
    await store.save(changes);
    prefs.addAll(changes);
  }

  Future<bool> save(Json changes) async {
    if (saving) return false;
    if (changes['network'] == false) cancel();
    saving = true;
    update();
    try {
      await _persist(changes);
      if (changes.containsKey('retention')) {
        thread.clear();
        history = await store.read(retention);
      }
      return true;
    } catch (_) {
      problem('Could not save settings. Check phone storage.');
      return false;
    } finally {
      saving = false;
      update();
    }
  }

  void navigate(int index) {
    if (listening && index != 1) cancel();
    tab = index;
    notice = null;
    update();
  }

  Future<void> connect({required bool simulate}) async {
    if (connecting) return;
    connecting = true;
    notice = null;
    update();
    try {
      await _disconnect();
      await _persist({'simulator': false});
      if (simulate) {
        session = Session(
          Loopback(
            volume: prefs['simVolume'] ?? 50,
            led: prefs['simLed'] ?? false,
          ),
        );
      } else {
        session = Session(
          await UsbTransport.open(),
          previous: prefs['usbSeq'] ?? 0,
          reserve: (seq) => _persist({'usbSeq': seq}),
        );
      }
      status = await session!.send('status.get');
      if (simulate) await _persist({'simulator': true});
    } catch (_) {
      await _disconnect();
      problem(
        simulate
            ? 'Could not start the simulator.'
            : 'USB unavailable. Check the C3 cable, permission and firmware, then reconnect.',
      );
    } finally {
      connecting = false;
      update();
    }
  }

  Future<void> _disconnect() async {
    final old = session;
    session = null;
    status = null;
    try {
      await old?.transport.close();
    } catch (_) {
      problem('Could not close the connection cleanly.');
    }
  }

  Future<void> disconnect() async {
    if (connecting) return;
    connecting = true;
    await _disconnect();
    await save({'simulator': false});
    connecting = false;
    update();
  }

  Future<void> command([Json changes = const {}]) async {
    if (session == null || connecting || changes.isNotEmpty && !simulated) {
      return;
    }
    connecting = true;
    update();
    try {
      status = await session!.send(
        changes.isEmpty ? 'status.get' : 'controls.set',
        changes,
      );
      if (simulated && changes.isNotEmpty) {
        await _persist({
          'simVolume': status!['volume'],
          'simLed': status!['led'],
        });
      }
    } catch (_) {
      await _disconnect();
      problem(
        'Connection lost or invalid reply. Connect again to refresh readings.',
      );
    } finally {
      connecting = false;
      update();
    }
  }

  Future<void> configure(
    Engine choice,
    String model,
    String base,
    String key,
    int context,
    bool fallback,
  ) async {
    if (sending || listening) cancel();
    if (choice == Engine.commands) {
      if (!await save({'provider': choice.name, 'network': false})) {
        throw StateError('Save failed');
      }
      return;
    }
    final endpoint = Endpoint(choice, model.trim(), base.trim());
    if (key.isNotEmpty) {
      await vault.write(endpoint, key);
    } else if (endpoint.needsKey &&
        (await vault.read(endpoint) ?? '').isEmpty) {
      throw const FormatException('Enter a key for this provider.');
    }
    if (!await save({
      'network': true,
      'provider': choice.name,
      'model': endpoint.model,
      'endpoint': endpoint.base.toString(),
      'context': context,
      'fallback': fallback,
    })) {
      throw StateError('Save failed');
    }
    thread.clear();
  }

  Future<void> eraseKeys() async {
    cancel();
    if (!await save({'network': false})) return;
    try {
      await vault.clear();
      notice = 'All provider keys removed from this app.';
      update();
    } catch (_) {
      problem('Could not remove keys. Try again after unlocking your phone.');
    }
  }

  Future<void> ask(String input) async {
    final text = input.trim();
    if (text.isEmpty || sending || listening || text.length > 2000) return;
    final request = ++_generation;
    final provider = engine;
    String label = provider.title;
    sending = true;
    tokens = null;
    pending = text;
    partial = '';
    notice = null;
    update();
    try {
      if (provider == Engine.commands) {
        partial = localReply(text, status);
      } else {
        try {
          final endpoint = Endpoint(
            provider,
            prefs['model'],
            prefs['endpoint'],
          );
          final key = await vault.read(endpoint);
          if (request != _generation || !online) return;
          final completion = _completion = Completion();
          final context = thread.reversed
              .where((t) => t.provider == label)
              .take(prefs['context'] ?? 0)
              .toList()
              .reversed
              .toList();
          requests++;
          await for (final fragment in completion.run(
            endpoint,
            key,
            text,
            context,
          )) {
            if (request != _generation) return;
            partial += fragment;
            update();
          }
          tokens = completion.tokens;
        } catch (_) {
          if (request != _generation) return;
          if (prefs['fallback'] == false) {
            problem('Request failed. Check model, key, endpoint and network.');
            return;
          }
          label = Engine.commands.title;
          partial = localReply(text, status);
          problem('Provider unavailable. Used local commands.');
        }
      }
      if (request != _generation) return;
      final turn = Turn(
        text,
        partial,
        label,
        DateTime.now().millisecondsSinceEpoch,
      );
      thread.add(turn);
      if (thread.length > 40) thread.removeAt(0);
      pending = partial = '';
      try {
        await store.record(turn, retention);
        history = await store.read(retention);
      } catch (_) {
        problem('Reply shown, but history could not be saved.');
      }
      if (request == _generation && prefs['speech'] == true) {
        unawaited(speak(turn.answer));
      }
    } finally {
      if (request == _generation) {
        sending = false;
        _completion = null;
        pending = partial = '';
        update();
      }
    }
  }

  void cancel() {
    _generation++;
    _completion?.cancel();
    _completion = null;
    listening = sending = false;
    pending = partial = '';
    unawaited(phone.invokeMethod<void>('cancel').catchError((_) {}));
    update();
  }

  Future<void> listen() async {
    if (sending || listening) return;
    navigate(1);
    listening = true;
    final id = ++_generation;
    update();
    try {
      final transcript = await phone.invokeMethod<String>('listen', language);
      if (id == _generation &&
          transcript != null &&
          transcript.trim().isNotEmpty) {
        draftVoice = transcript;
      }
    } on PlatformException catch (e) {
      if (id == _generation) {
        problem(switch (e.code) {
          'denied' =>
            'Microphone permission denied. You can type or allow it in Android settings.',
          'unavailable' =>
            'On-device speech requires Android 12+ and a supported offline language pack.',
          _ => 'No speech recognized. Try again or use the keyboard.',
        });
      }
    } catch (_) {
      problem('Voice input unavailable on this device.');
    } finally {
      if (id == _generation) {
        listening = false;
        update();
      }
    }
  }

  Future<void> speak(String text) async {
    try {
      await phone.invokeMethod<void>('speak', {
        'language': language,
        'text': text,
      });
    } catch (_) {
      problem('Install an offline voice for the selected language.');
    }
  }

  Future<void> remove([int? id]) async {
    cancel();
    try {
      await store.delete(id);
      history = await store.read(retention);
      thread.clear();
      draftVoice = null;
      update();
    } catch (_) {
      problem('History could not be deleted. Please retry.');
    }
  }

  Future<void> export() async {
    try {
      history = await store.read(retention);
      final ok = await phone.invokeMethod<bool>(
        'export',
        jsonEncode(history.map((t) => t.toMap()).toList()),
      );
      notice = ok == true ? 'History exported.' : 'Export cancelled.';
      update();
    } catch (_) {
      problem('Could not export history. Choose a writable folder.');
    }
  }

  @override
  void dispose() {
    _disposed = true;
    _generation++;
    _completion?.cancel();
    unawaited(_disconnect());
    if (loaded) unawaited(store.db.close());
    super.dispose();
  }
}
