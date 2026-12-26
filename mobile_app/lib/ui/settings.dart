import 'package:flutter/material.dart';
import '../assistant/engine.dart';
import '../gateway.dart';
import 'assistant.dart';
import 'design.dart';

class SettingsPage extends StatelessWidget {
  const SettingsPage(this.g, {super.key});
  final Gateway g;
  @override
  Widget build(BuildContext context) {
    return PageList([
      const Text('Settings', style: title),
      const Section('Intelligence'),
      Sheet([
        ListTile(
          leading: const Icon(Icons.memory_outlined),
          title: Text(g.engine.title),
          subtitle: Text(
            g.online
                ? '${g.prefs['model']} • ${Uri.tryParse(g.prefs['endpoint'])?.host}'
                : 'Local only',
          ),
          trailing: const Icon(Icons.chevron_right),
          onTap: () => Navigator.push(
            context,
            MaterialPageRoute<void>(builder: (_) => ProviderPage(g)),
          ),
        ),
        if (g.online)
          SwitchListTile(
            title: const Text('Allow provider requests'),
            subtitle: const Text('Turn off to use only local commands.'),
            value: g.online,
            onChanged: g.saving ? null : (_) => g.save({'network': false}),
          ),
        Metric('Requests this session', '${g.requests}'),
        Metric('Last response tokens', g.tokens?.toString() ?? 'Unreported'),
      ]),
      const Section('Phone voice'),
      Sheet([
        ListTile(
          title: const Text('Language'),
          trailing: DropdownButton<String>(
            value: g.language,
            underline: const SizedBox(),
            items: const [
              DropdownMenuItem(value: 'en-IN', child: Text('English')),
              DropdownMenuItem(value: 'hi-IN', child: Text('हिन्दी')),
            ],
            onChanged: g.saving ? null : (v) => g.save({'language': v}),
          ),
        ),
        SwitchListTile(
          title: const Text('Speak replies'),
          subtitle: const Text('Use an installed offline voice'),
          value: g.prefs['speech'] == true,
          onChanged: g.saving
              ? null
              : (v) {
                  if (!v) g.cancel();
                  g.save({'speech': v});
                },
        ),
      ]),
      const Section('Privacy & storage'),
      Sheet([
        ListTile(
          title: const Text('Keep history'),
          subtitle: const Text('Up to 250 replies'),
          trailing: DropdownButton<int>(
            underline: const SizedBox(),
            value: g.retention,
            items: [
              for (final days in [0, 1, 7, 30, 90])
                DropdownMenuItem(
                  value: days,
                  child: Text(
                    days == 0
                        ? 'Off'
                        : days == 1
                        ? '1 day'
                        : '$days days',
                  ),
                ),
            ],
            onChanged: g.saving || g.sending
                ? null
                : (days) async {
                    if (days == null || days == g.retention) return;
                    if (days < g.retention &&
                        !await confirm(
                          context,
                          'Shorten history?',
                          description:
                              'Older entries will be permanently deleted.',
                        )) {
                      return;
                    }
                    await g.save({'retention': days});
                  },
          ),
        ),
        ListTile(
          leading: const Icon(Icons.history),
          title: const Text('Conversation history'),
          onTap: () => openHistory(context),
        ),
        ListTile(
          leading: const Icon(Icons.file_download_outlined),
          title: const Text('Export JSON'),
          enabled: g.history.isNotEmpty,
          onTap: () async {
            if (await confirm(
              context,
              'Export conversations?',
              description:
                  'The file contains readable text. Choose a private local folder to keep it on your phone.',
            )) {
              await g.export();
            }
          },
        ),
        ListTile(
          leading: const Icon(Icons.delete_outline),
          title: const Text('Delete all conversations'),
          enabled: g.history.isNotEmpty || g.thread.isNotEmpty,
          onTap: () async {
            if (await confirm(
              context,
              'Delete all conversations?',
              description:
                  'Saved entries and the current chat will be cleared. Existing exports are separate.',
            )) {
              await g.remove();
            }
          },
        ),
        ListTile(
          leading: const Icon(Icons.key_off_outlined),
          title: const Text('Remove all provider keys'),
          onTap: () async {
            if (await confirm(
              context,
              'Remove keys and switch to local commands?',
            )) {
              await g.eraseKeys();
            }
          },
        ),
      ]),
      const SizedBox(height: 20),
      const Text('Pendant App 0.1.0  ·  SSDKM-BRIDGE 1.0', style: body),
    ]);
  }
}

class ProviderPage extends StatefulWidget {
  const ProviderPage(this.g, {super.key});
  final Gateway g;
  @override
  State<ProviderPage> createState() => _ProviderState();
}

class _ProviderState extends State<ProviderPage> {
  late Engine selected;
  final base = TextEditingController(),
      model = TextEditingController(),
      key = TextEditingController();
  late bool fallback;
  late int turns;
  bool saving = false;
  String? error;

  @override
  void initState() {
    super.initState();
    selected = widget.g.selected;
    model.text = widget.g.prefs['model'] ?? '';
    base.text = widget.g.prefs['endpoint'] ?? '';
    fallback = widget.g.prefs['fallback'] != false;
    turns = widget.g.prefs['context'] ?? 0;
  }

  @override
  void dispose() {
    base.dispose();
    model.dispose();
    key.dispose();
    super.dispose();
  }

  Future<void> save() async {
    setState(() {
      saving = true;
      error = null;
    });
    try {
      await widget.g.configure(
        selected,
        model.text,
        base.text,
        key.text.trim(),
        turns,
        fallback,
      );
      if (mounted) Navigator.pop(context);
    } on FormatException catch (e) {
      if (mounted) setState(() => error = e.message);
    } catch (_) {
      if (mounted) {
        setState(
          () => error =
              'Could not save provider. Check secure storage and try again.',
        );
      }
    } finally {
      if (mounted) setState(() => saving = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final offline = selected == Engine.commands;
    return Scaffold(
      appBar: AppBar(title: const Text('AI provider')),
      body: SafeArea(
        child: PageList([
          DropdownButtonFormField<Engine>(
            initialValue: selected,
            isExpanded: true,
            items: [
              for (final e in Engine.values)
                DropdownMenuItem(value: e, child: Text(e.title)),
            ],
            onChanged: saving
                ? null
                : (value) => setState(() {
                    selected = value!;
                    key.clear();
                    model.clear();
                    base.text = selected.base;
                    error = null;
                    turns = 0;
                  }),
          ),
          const SizedBox(height: 20),
          if (offline)
            const Text(
              'Check time, date, battery and device status with simple offline rules. This mode makes no model requests.',
              style: body,
            )
          else ...[
            Text(switch (selected) {
              Engine.local =>
                'Connect to a running model server on this phone over HTTPS loopback. No models are downloaded.',
              Engine.dxgpt =>
                'Only use a documented DXGPT gateway that implements OpenAI-compatible streaming Chat Completions. No endpoint is assumed.',
              Engine.custom =>
                'Enter the HTTPS base of your self-hosted or compatible Chat Completions API.',
              _ =>
                'Use your own API account and model identifier. Provider charges may apply.',
            }, style: body),
            const SizedBox(height: 18),
            TextField(
              controller: base,
              enabled: !saving && selected.base.isEmpty,
              autocorrect: false,
              keyboardType: TextInputType.url,
              decoration: const InputDecoration(
                labelText: 'HTTPS API base',
                hintText: 'https://host.example/v1',
              ),
            ),
            const SizedBox(height: 12),
            TextField(
              controller: model,
              enabled: !saving,
              autocorrect: false,
              decoration: const InputDecoration(labelText: 'Model identifier'),
            ),
            const SizedBox(height: 12),
            TextField(
              controller: key,
              enabled: !saving,
              obscureText: true,
              enableSuggestions: false,
              autocorrect: false,
              decoration: const InputDecoration(
                labelText: 'API key',
                helperText:
                    'Leave blank to reuse a saved key for this endpoint.',
                helperMaxLines: 3,
              ),
            ),
            const SizedBox(height: 10),
            ListTile(
              contentPadding: EdgeInsets.zero,
              title: const Text('Prior replies to send'),
              subtitle: const Text('Current conversation only'),
              trailing: DropdownButton<int>(
                value: turns,
                items: [
                  for (final count in [0, 1, 3, 5])
                    DropdownMenuItem(value: count, child: Text('$count')),
                ],
                onChanged: saving ? null : (v) => setState(() => turns = v!),
              ),
            ),
            SwitchListTile(
              contentPadding: EdgeInsets.zero,
              title: const Text('Fall back to local commands'),
              value: fallback,
              onChanged: saving ? null : (v) => setState(() => fallback = v),
            ),
            const SizedBox(height: 10),
            const Text(
              'Enabling this sends submitted text and the selected context to the configured server. Voice audio stays on your phone.',
              style: body,
            ),
          ],
          const SizedBox(height: 24),
          if (error != null)
            Padding(
              padding: const EdgeInsets.only(bottom: 12),
              child: Text(
                error!,
                style: TextStyle(color: Theme.of(context).colorScheme.error),
              ),
            ),
          FilledButton(
            onPressed: saving ? null : save,
            child: Text(
              saving
                  ? 'Saving…'
                  : offline
                  ? 'Use local commands'
                  : 'Enable provider',
            ),
          ),
        ]),
      ),
    );
  }
}
