import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'gateway.dart';
import 'ui/assistant.dart';
import 'ui/dashboard.dart';
import 'ui/design.dart';
import 'ui/settings.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  SystemChrome.setSystemUIOverlayStyle(SystemUiOverlayStyle.light);
  runApp(const ProviderScope(child: PendantApp()));
}

class PendantApp extends ConsumerStatefulWidget {
  const PendantApp({super.key});
  @override
  ConsumerState<PendantApp> createState() => _AppState();
}

class _AppState extends ConsumerState<PendantApp> with WidgetsBindingObserver {
  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    Future.microtask(() {
      if (mounted) ref.read(gateway).start();
    });
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    final g = ref.read(gateway);
    if (state == AppLifecycleState.paused && g.listening) g.cancel();
  }

  @override
  Widget build(BuildContext context) {
    final g = ref.watch(gateway);
    return MaterialApp(
      title: 'Pendant App',
      debugShowCheckedModeBanner: false,
      theme: pendantTheme,
      home: !g.loaded
          ? Scaffold(
              body: Center(
                child: g.startupError == null
                    ? const Signal(size: 42)
                    : Column(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Padding(
                            padding: const EdgeInsets.all(24),
                            child: Text(g.startupError!),
                          ),
                          FilledButton(
                            onPressed: g.start,
                            child: const Text('Retry'),
                          ),
                        ],
                      ),
              ),
            )
          : !g.onboarded
          ? Welcome(g)
          : _Shell(g),
    );
  }
}

class _Shell extends StatelessWidget {
  const _Shell(this.g);
  final Gateway g;
  @override
  Widget build(BuildContext context) {
    return PopScope(
      canPop: g.tab == 0,
      onPopInvokedWithResult: (popped, _) {
        if (!popped) g.navigate(0);
      },
      child: Scaffold(
        body: SafeArea(
          bottom: false,
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 680),
              child: Column(
                children: [
                  if (g.notice != null)
                    Material(
                      color: panel,
                      child: ListTile(
                        leading: const Icon(
                          Icons.info_outline_rounded,
                          color: ice,
                        ),
                        title: Semantics(
                          liveRegion: true,
                          child: Text(
                            g.notice!,
                            style: const TextStyle(fontSize: 14),
                          ),
                        ),
                        trailing: IconButton(
                          tooltip: 'Dismiss',
                          onPressed: () {
                            g.notice = null;
                            g.update();
                          },
                          icon: const Icon(Icons.close),
                        ),
                      ),
                    ),
                  Expanded(
                    child: IndexedStack(
                      index: g.tab,
                      children: [
                        Dashboard(g),
                        AssistantPage(g),
                        DevicePage(g),
                        SettingsPage(g),
                      ],
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
        bottomNavigationBar: DecoratedBox(
          decoration: const BoxDecoration(
            border: Border(top: BorderSide(color: line)),
          ),
          child: SafeArea(
            top: false,
            child: Padding(
              padding: const EdgeInsets.symmetric(vertical: 6),
              child: Row(
                children: [
                  for (final (i, item) in const [
                    (Icons.space_dashboard_outlined, 'Home'),
                    (Icons.graphic_eq, 'Assistant'),
                    (Icons.sensors_outlined, 'Device'),
                    (Icons.tune, 'Settings'),
                  ].indexed)
                    Expanded(
                      child: Semantics(
                        selected: i == g.tab,
                        button: true,
                        child: InkWell(
                          onTap: () => g.navigate(i),
                          borderRadius: BorderRadius.circular(12),
                          child: Padding(
                            padding: const EdgeInsets.symmetric(vertical: 7),
                            child: Column(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                Icon(
                                  item.$1,
                                  size: 23,
                                  color: i == g.tab ? ice : muted,
                                ),
                                const SizedBox(height: 4),
                                Text(
                                  item.$2,
                                  textAlign: TextAlign.center,
                                  style: TextStyle(
                                    fontSize: 11,
                                    fontWeight: FontWeight.w600,
                                    color: i == g.tab ? ice : muted,
                                  ),
                                ),
                              ],
                            ),
                          ),
                        ),
                      ),
                    ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }
}
