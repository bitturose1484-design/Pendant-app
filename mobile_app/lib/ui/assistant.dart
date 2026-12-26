import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import '../data/store.dart';
import '../gateway.dart';
import 'design.dart';

class AssistantPage extends StatefulWidget {
  const AssistantPage(this.g, {super.key});
  final Gateway g;
  @override
  State<AssistantPage> createState() => _AssistantState();
}

class _AssistantState extends State<AssistantPage> {
  final draft = TextEditingController();
  final focus = FocusNode();
  @override
  void dispose() {
    draft.dispose();
    focus.dispose();
    super.dispose();
  }

  void submit() {
    final message = draft.text.trim();
    if (message.isEmpty || widget.g.sending || widget.g.listening) return;
    draft.clear();
    focus.unfocus();
    widget.g.ask(message);
  }

  @override
  void didUpdateWidget(covariant AssistantPage oldWidget) {
    super.didUpdateWidget(oldWidget);
    final g = widget.g;
    if (g.draftVoice != null) {
      final spoken = '${draft.text} ${g.draftVoice}'.trim();
      draft.text = spoken.length > 2000 ? spoken.substring(0, 2000) : spoken;
      g.draftVoice = null;
    }
    if (g.tab != 1 && focus.hasFocus) focus.unfocus();
  }

  @override
  Widget build(BuildContext context) {
    final g = widget.g;
    final busy = g.sending || g.listening;
    return Column(
      children: [
        Padding(
          padding: const EdgeInsets.fromLTRB(20, 14, 12, 8),
          child: Row(
            children: [
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    const Text('Assistant', style: title),
                    Text(g.engine.title, style: body.copyWith(color: ice)),
                  ],
                ),
              ),
              IconButton(
                tooltip: 'Stop speech',
                icon: const Icon(Icons.volume_off_outlined),
                onPressed: g.cancel,
              ),
              IconButton(
                tooltip: 'New conversation',
                icon: const Icon(Icons.add_comment_outlined),
                onPressed: () {
                  g.cancel();
                  draft.clear();
                  g.thread.clear();
                  g.update();
                },
              ),
            ],
          ),
        ),
        Expanded(
          child: g.thread.isEmpty && !g.sending
              ? Center(
                  child: SingleChildScrollView(
                    padding: const EdgeInsets.all(22),
                    child: Column(
                      children: [
                        const Signal(size: 44),
                        const SizedBox(height: 22),
                        Text(
                          g.online
                              ? 'Ask a question'
                              : 'What would you like to check?',
                          style: heading,
                          textAlign: TextAlign.center,
                        ),
                        const SizedBox(height: 10),
                        Text(
                          g.online
                              ? 'Messages are sent to ${g.selected.title} when you tap send.'
                              : 'Local commands work offline. Try asking about the time, date, battery or device status.',
                          style: body,
                          textAlign: TextAlign.center,
                        ),
                        const SizedBox(height: 18),
                        Wrap(
                          spacing: 8,
                          alignment: WrapAlignment.center,
                          children: [
                            for (final label in [
                              'Battery',
                              'Device status',
                              'Time',
                            ])
                              ActionChip(
                                label: Text(label),
                                onPressed: busy
                                    ? null
                                    : () {
                                        draft.text = label;
                                      },
                              ),
                          ],
                        ),
                      ],
                    ),
                  ),
                )
              : ListView(
                  reverse: true,
                  padding: const EdgeInsets.all(18),
                  children: [
                    if (g.sending && g.pending.isNotEmpty)
                      _Exchange(
                        g.pending,
                        g.partial.isEmpty ? 'Thinking…' : g.partial,
                        g.engine.title,
                      ),
                    for (final t in g.thread.reversed)
                      _Exchange(t.question, t.answer, t.provider),
                  ],
                ),
        ),
        if (busy)
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 16),
            child: Row(
              children: [
                const Signal(size: 18),
                const SizedBox(width: 12),
                Expanded(
                  child: Semantics(
                    liveRegion: true,
                    child: Text(
                      g.listening ? 'Listening on phone…' : 'Receiving reply…',
                    ),
                  ),
                ),
                TextButton(onPressed: g.cancel, child: const Text('Cancel')),
              ],
            ),
          ),
        Padding(
          padding: const EdgeInsets.fromLTRB(8, 8, 8, 14),
          child: Row(
            children: [
              IconButton(
                tooltip: 'Dictate with phone',
                onPressed: busy ? null : g.listen,
                icon: const Icon(Icons.mic_none_rounded),
              ),
              Expanded(
                child: TextField(
                  controller: draft,
                  focusNode: focus,
                  minLines: 1,
                  maxLines: 4,
                  maxLength: 2000,
                  enabled: !busy,
                  decoration: const InputDecoration(
                    hintText: 'Message',
                    counterText: '',
                  ),
                  textInputAction: TextInputAction.send,
                  onSubmitted: (_) => submit(),
                ),
              ),
              const SizedBox(width: 6),
              IconButton.filled(
                tooltip: 'Send',
                onPressed: busy ? null : submit,
                icon: const Icon(Icons.arrow_upward),
              ),
            ],
          ),
        ),
      ],
    );
  }
}

class _Exchange extends ConsumerWidget {
  const _Exchange(this.question, this.reply, this.provider);
  final String question, reply, provider;
  @override
  Widget build(BuildContext context, WidgetRef ref) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Align(
        alignment: Alignment.centerRight,
        child: Container(
          margin: const EdgeInsets.only(left: 32, top: 14),
          padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 12),
          decoration: BoxDecoration(
            color: panel,
            borderRadius: BorderRadius.circular(20),
          ),
          child: SelectableText(question),
        ),
      ),
      Row(
        children: [
          const Signal(size: 16),
          const SizedBox(width: 8),
          Expanded(child: Text(provider, style: body)),
          IconButton(
            tooltip: 'Read aloud',
            onPressed: () => ref.read(gateway).speak(reply),
            icon: const Icon(Icons.volume_up_outlined, size: 19),
          ),
        ],
      ),
      SelectableText(reply, style: body.copyWith(fontSize: 16, color: pale)),
      const SizedBox(height: 16),
    ],
  );
}

void openHistory(BuildContext context) {
  Navigator.push(
    context,
    MaterialPageRoute<void>(builder: (_) => const _History()),
  );
}

String stamp(int time) => DateTime.fromMillisecondsSinceEpoch(
  time,
).toLocal().toString().substring(0, 16);

class HistoryTile extends StatelessWidget {
  const HistoryTile(this.turn, {super.key});
  final Turn turn;
  @override
  Widget build(BuildContext context) => ListTile(
    contentPadding: EdgeInsets.zero,
    title: Text(turn.question, maxLines: 1, overflow: TextOverflow.ellipsis),
    subtitle: Text('${turn.provider}  ·  ${stamp(turn.time)}'),
    trailing: const Icon(Icons.chevron_right),
    onTap: () => showModalBottomSheet<void>(
      context: context,
      isScrollControlled: true,
      useSafeArea: true,
      showDragHandle: true,
      builder: (context) => Consumer(
        builder: (context, ref, _) => SingleChildScrollView(
          padding: const EdgeInsets.fromLTRB(20, 0, 20, 40),
          child: Column(
            children: [
              _Exchange(turn.question, turn.answer, turn.provider),
              OutlinedButton.icon(
                icon: const Icon(Icons.delete_outline),
                label: const Text('Delete conversation'),
                onPressed: () async {
                  final g = ref.read(gateway);
                  if (await confirm(context, 'Delete this conversation?')) {
                    await g.remove(turn.id);
                    if (context.mounted) Navigator.pop(context);
                  }
                },
              ),
            ],
          ),
        ),
      ),
    ),
  );
}

class _History extends ConsumerWidget {
  const _History();
  @override
  Widget build(BuildContext context, WidgetRef ref) {
    final g = ref.watch(gateway);
    return Scaffold(
      appBar: AppBar(title: const Text('History')),
      body: ListView.builder(
        padding: const EdgeInsets.symmetric(horizontal: 20),
        itemCount: g.history.length + 1,
        itemBuilder: (_, index) => index == 0
            ? Padding(
                padding: const EdgeInsets.only(top: 12, bottom: 16),
                child: Text(
                  g.history.isEmpty
                      ? 'No saved conversations.'
                      : 'Saved on this phone for ${g.retention} days. Each entry contains a question and its reply.',
                  style: body,
                ),
              )
            : HistoryTile(g.history[index - 1]),
      ),
    );
  }
}

Future<bool> confirm(
  BuildContext context,
  String question, {
  String? description,
}) async =>
    await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(question),
        content: description == null ? null : Text(description),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: const Text('Cancel'),
          ),
          TextButton(
            onPressed: () => Navigator.pop(context, true),
            child: const Text('Continue'),
          ),
        ],
      ),
    ) ??
    false;
