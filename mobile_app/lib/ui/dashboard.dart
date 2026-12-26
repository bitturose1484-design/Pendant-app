import 'package:flutter/material.dart';
import '../device/bridge.dart';
import '../gateway.dart';
import 'assistant.dart';
import 'design.dart';

class Welcome extends StatelessWidget {
  const Welcome(this.g, {super.key});
  final Gateway g;
  @override
  Widget build(BuildContext context) => Scaffold(
    body: SafeArea(
      child: Center(
        child: SingleChildScrollView(
          padding: const EdgeInsets.symmetric(horizontal: 26, vertical: 18),
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 440),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                const Row(
                  children: [
                    Signal(),
                    SizedBox(width: 12),
                    Text(
                      'PENDANT',
                      style: TextStyle(
                        fontWeight: FontWeight.bold,
                        letterSpacing: 3,
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 28),
                const PendantArt(active: true, height: 258),
                const SizedBox(height: 26),
                const Text(
                  'Your voice.\nYour control.',
                  style: TextStyle(
                    fontSize: 42,
                    fontWeight: FontWeight.w600,
                    height: 1.04,
                    letterSpacing: -1.8,
                  ),
                ),
                const SizedBox(height: 16),
                const Text(
                  'Start with local commands. The microphone stays off until you tap it. You can review every transcript before sending.',
                  style: body,
                ),
                const SizedBox(height: 16),
                const Row(
                  children: [
                    Icon(Icons.lock_outline, size: 16, color: ice),
                    SizedBox(width: 8),
                    Flexible(
                      child: Text(
                        'History stays on this phone for 7 days by default.',
                        style: TextStyle(color: muted, fontSize: 13),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 26),
                if (g.notice != null) Text(g.notice!),
                FilledButton(
                  onPressed: g.saving
                      ? null
                      : () => g.save({'onboarded': true}),
                  child: Text(g.saving ? 'Saving…' : 'Get started'),
                ),
                TextButton(
                  onPressed: g.saving
                      ? null
                      : () async {
                          if (await g.save({'onboarded': true})) {
                            await g.connect(simulate: true);
                          }
                        },
                  child: const Text('Start with a simulated pendant'),
                ),
              ],
            ),
          ),
        ),
      ),
    ),
  );
}

class Dashboard extends StatelessWidget {
  const Dashboard(this.g, {super.key});
  final Gateway g;
  @override
  Widget build(BuildContext context) {
    final status = g.status;
    return PageList([
      Row(
        children: [
          const Signal(size: 22),
          const SizedBox(width: 10),
          const Expanded(child: Text('Pendant', style: title)),
          IconButton(
            tooltip: 'Privacy settings',
            onPressed: () => g.navigate(3),
            icon: Icon(
              g.online ? Icons.cloud_outlined : Icons.shield_outlined,
              color: ice,
            ),
          ),
        ],
      ),
      const SizedBox(height: 12),
      Center(
        child: Text(
          g.mode.toUpperCase(),
          style: mono.copyWith(color: status == null ? muted : ice),
        ),
      ),
      PendantArt(active: status != null, height: 194),
      Center(
        child: Text(
          g.connecting
              ? 'Connecting…'
              : g.simulated
              ? 'Simulator connected'
              : status != null
              ? 'USB connected'
              : 'No pendant connected',
          style: heading,
        ),
      ),
      const SizedBox(height: 8),
      if (status != null)
        Center(
          child: Text(
            'Battery · ${g.battery}     /     Status · Responding',
            style: body,
            textAlign: TextAlign.center,
          ),
        )
      else
        Center(
          child: TextButton(
            onPressed: () => g.navigate(2),
            child: const Text('Connect USB or try the simulator  →'),
          ),
        ),
      const SizedBox(height: 16),
      Row(
        children: [
          Expanded(
            child: FilledButton.icon(
              onPressed: g.sending ? null : g.listen,
              icon: const Icon(Icons.mic_none_rounded),
              label: const Text('Talk on phone'),
            ),
          ),
          const SizedBox(width: 12),
          IconButton.outlined(
            tooltip: 'Type a message',
            style: IconButton.styleFrom(minimumSize: const Size.square(54)),
            onPressed: () => g.navigate(1),
            icon: const Icon(Icons.keyboard_outlined),
          ),
        ],
      ),
      const SizedBox(height: 20),
      Sheet([
        _Info(
          Icons.memory_outlined,
          'Provider',
          g.engine.title,
          () => g.navigate(3),
        ),
        const Divider(height: 1, indent: 48),
        _Info(
          Icons.mic_none_outlined,
          'Phone mic',
          g.listening ? 'Listening' : 'Off',
          () => g.navigate(1),
        ),
        const Divider(height: 1, indent: 48),
        _Info(
          Icons.volume_up_outlined,
          'Speak replies',
          g.prefs['speech'] == true ? 'On' : 'Off',
          () => g.navigate(3),
        ),
      ]),
      Section(
        'Recent conversations',
        trailing: TextButton(
          onPressed: () => openHistory(context),
          child: const Text('View all'),
        ),
      ),
      if (g.history.isEmpty)
        Text(
          g.retention == 0 ? 'History is off.' : 'No saved conversations yet.',
          style: body,
        ),
      for (final t in g.history.take(3)) HistoryTile(t),
    ]);
  }
}

class _Info extends StatelessWidget {
  const _Info(this.icon, this.name, this.value, this.onTap);
  final IconData icon;
  final String name, value;
  final VoidCallback onTap;
  @override
  Widget build(BuildContext context) => InkWell(
    onTap: onTap,
    child: Padding(
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 14),
      child: Row(
        children: [
          Icon(icon, color: muted, size: 20),
          const SizedBox(width: 12),
          Expanded(child: Text(name)),
          Flexible(
            child: Align(
              alignment: Alignment.centerRight,
              child: Text(
                value,
                textAlign: TextAlign.right,
                style: const TextStyle(color: ice),
              ),
            ),
          ),
          const Icon(Icons.chevron_right, size: 18, color: muted),
        ],
      ),
    ),
  );
}

class DevicePage extends StatelessWidget {
  const DevicePage(this.g, {super.key});
  final Gateway g;
  @override
  Widget build(BuildContext context) {
    final status = g.status;
    String reading(String name, [String unit = '']) =>
        status?[name] == null ? 'Unavailable' : '${status![name]}$unit';
    return PageList([
      const Text('Device', style: title),
      const SizedBox(height: 10),
      Text(
        g.simulated
            ? 'Simulation is active. All pendant readings and controls below are simulated.'
            : status == null
            ? 'Check a compatible ESP32-C3 over a USB data cable or explore controls offline.'
            : 'USB diagnostics are read-only. Refresh to request a new measurement.',
        style: body,
      ),
      const SizedBox(height: 24),
      if (g.connecting) const LinearProgressIndicator(),
      if (status == null) ...[
        Sheet([
          ListTile(
            enabled: !g.connecting,
            leading: const Icon(Icons.usb_rounded, color: ice),
            title: const Text('Connect USB'),
            subtitle: const Text('ESP32-C3 Serial/JTAG • Android USB host'),
            trailing: const Icon(Icons.chevron_right),
            onTap: () => g.connect(simulate: false),
          ),
          const Divider(height: 1),
          ListTile(
            enabled: !g.connecting,
            leading: const Icon(Icons.developer_board_rounded, color: ice),
            title: const Text('Start simulator'),
            subtitle: const Text('No hardware or network required'),
            trailing: const Icon(Icons.chevron_right),
            onTap: () => g.connect(simulate: true),
          ),
        ]),
        const Section('USB setup'),
        const Text(
          'Use a trusted board running the reference firmware. Connect one board with an OTG adapter and approve the Android USB prompt. Disconnect other serial tools first.',
          style: body,
        ),
      ] else ...[
        Sheet([
          ListTile(
            leading: const Icon(Icons.sensors, color: ice),
            title: Text(g.mode),
            subtitle: Text(g.session!.transport.deviceId),
            trailing: IconButton(
              tooltip: 'Refresh readings',
              onPressed: g.connecting ? null : () => g.command(),
              icon: const Icon(Icons.refresh),
            ),
          ),
          const Divider(height: 1),
          TextButton(
            onPressed: g.connecting ? null : g.disconnect,
            child: const Text('Disconnect'),
          ),
        ]),
        if (g.simulated) ...[
          const Section('Simulated controls'),
          Sheet([
            SwitchListTile(
              title: const Text('Mute pendant mic'),
              subtitle: const Text('Simulation never records audio'),
              value: status['muted'],
              onChanged: g.connecting ? null : (v) => g.command({'muted': v}),
            ),
            SwitchListTile(
              title: const Text('Status light'),
              value: status['led'],
              onChanged: g.connecting ? null : (v) => g.command({'led': v}),
            ),
            Metric('Speaker', reading('volume', '%')),
            _Volume(g),
          ]),
        ],
        const Section('Diagnostics'),
        Sheet([
          Metric('Firmware', reading('firmware')),
          const Metric('Protocol', 'SSDKM-BRIDGE $version'),
          Metric('Battery', g.battery),
          Metric('Free heap', reading('freeHeap', ' B')),
          Metric(
            'Uptime',
            status['uptimeMs'] == null
                ? 'Unavailable'
                : '${status['uptimeMs'] ~/ 1000} s',
          ),
          Metric('Signal', reading('rssi', ' dBm')),
          Metric('Audio buffer', reading('bufferPct', '%')),
          Metric('Round trip', '${g.session?.latencyMs} ms'),
          Metric(
            'Hardware',
            (status['hardware'] as List).isEmpty
                ? 'None enabled'
                : (status['hardware'] as List).join(', '),
          ),
        ]),
      ],
      if (g.errors.isNotEmpty) ...[
        const Section('Session errors'),
        for (final error in g.errors)
          Padding(
            padding: const EdgeInsets.only(bottom: 12),
            child: Text(error, style: body),
          ),
      ],
    ]);
  }
}

class _Volume extends StatefulWidget {
  const _Volume(this.g);
  final Gateway g;
  @override
  State<_Volume> createState() => _VolumeState();
}

class _VolumeState extends State<_Volume> {
  double? draft;
  @override
  Widget build(BuildContext context) {
    final g = widget.g;
    return Slider(
      value: draft ?? (g.status!['volume'] as int).toDouble(),
      max: 100,
      divisions: 20,
      label: draft?.round().toString(),
      onChanged: g.connecting ? null : (v) => setState(() => draft = v),
      onChangeEnd: (v) {
        setState(() => draft = null);
        g.command({'volume': v.round()});
      },
    );
  }
}
