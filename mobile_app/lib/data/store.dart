import 'dart:convert';
import 'package:path/path.dart' as path;
import 'package:sqflite/sqflite.dart';
import '../device/bridge.dart';

class Turn {
  const Turn(this.question, this.answer, this.provider, this.time, {this.id});
  final int? id;
  final int time;
  final String question, answer, provider;
  Json toMap() => {
    'question': question,
    'answer': answer,
    'provider': provider,
    'time': time,
  };
  factory Turn.read(Map<String, Object?> row) => Turn(
    row['question'] as String,
    row['answer'] as String,
    row['provider'] as String,
    row['time'] as int,
    id: row['id'] as int,
  );
}

class LocalStore {
  LocalStore._(this.db);
  final Database db;

  static Future<LocalStore> open({
    DatabaseFactory? factory,
    String? file,
  }) async {
    final driver = factory ?? databaseFactory;
    final database = await driver.openDatabase(
      file ?? path.join(await driver.getDatabasesPath(), 'pendant.db'),
      options: OpenDatabaseOptions(
        version: 1,
        onConfigure: (db) async {
          await db.rawQuery('PRAGMA secure_delete = ON');
        },
        onCreate: (db, _) async {
          await db.execute(
            'CREATE TABLE settings (name TEXT PRIMARY KEY, value TEXT NOT NULL)',
          );
          await db.execute(
            'CREATE TABLE turns (id INTEGER PRIMARY KEY AUTOINCREMENT, '
            'question TEXT NOT NULL, answer TEXT NOT NULL, provider TEXT NOT NULL, time INTEGER NOT NULL)',
          );
          await db.execute('CREATE INDEX by_time ON turns(time)');
        },
      ),
    );
    return LocalStore._(database);
  }

  // Credentials are deliberately excluded. They belong in platform secure storage.
  static const allowed = {
    'onboarded',
    'retention',
    'speech',
    'language',
    'simVolume',
    'simLed',
    'provider',
    'model',
    'endpoint',
    'network',
    'context',
    'fallback',
    'simulator',
    'usbSeq',
  };

  Future<Json> settings() async => {
    for (final row in await db.query('settings'))
      row['name'] as String: jsonDecode(row['value'] as String),
  };

  Future<void> save(Json changes) async {
    if (!allowed.containsAll(changes.keys)) {
      throw ArgumentError('Unknown setting');
    }
    await db.transaction((txn) async {
      for (final e in changes.entries) {
        await txn.insert('settings', {
          'name': e.key,
          'value': jsonEncode(e.value),
        }, conflictAlgorithm: ConflictAlgorithm.replace);
      }
      if (changes.containsKey('retention')) {
        await _prune(txn, changes['retention']);
      }
    });
  }

  Future<void> _prune(DatabaseExecutor txn, int days) async {
    if (!const [0, 1, 7, 30, 90].contains(days)) {
      throw ArgumentError('Invalid retention');
    }
    if (days == 0) {
      await txn.delete('turns');
    } else {
      final cutoff = DateTime.now()
          .subtract(Duration(days: days))
          .millisecondsSinceEpoch;
      await txn.delete('turns', where: 'time < ?', whereArgs: [cutoff]);
    }
  }

  Future<List<Turn>> read(int days) => db.transaction((txn) async {
    await _prune(txn, days);
    return (await txn.query(
      'turns',
      orderBy: 'id DESC',
    )).map(Turn.read).toList();
  });

  Future<void> record(Turn turn, int days) async {
    if (days == 0) return;
    await db.transaction((txn) async {
      await txn.insert('turns', turn.toMap());
      await _prune(txn, days);
      // Bound retained chat and the size of a local JSON export.
      await txn.rawDelete(
        'DELETE FROM turns WHERE id NOT IN (SELECT id FROM turns ORDER BY id DESC LIMIT 250)',
      );
    });
  }

  Future<void> delete([int? id]) async {
    if (id == null) {
      await db.delete('turns');
    } else {
      await db.delete('turns', where: 'id = ?', whereArgs: [id]);
    }
  }
}
