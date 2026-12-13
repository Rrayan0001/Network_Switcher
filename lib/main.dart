import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import 'network_bridge.dart';

void main() => runApp(const ProviderScope(child: NetworkSwitcherApp()));

class NetworkSwitcherApp extends ConsumerStatefulWidget {
  const NetworkSwitcherApp({super.key});

  @override
  ConsumerState<NetworkSwitcherApp> createState() => _AppState();
}

class _AppState extends ConsumerState<NetworkSwitcherApp> {
  final messenger = GlobalKey<ScaffoldMessengerState>();
  var theme = 'system';
  var haptics = true;
  int? dynamicSeed;
  var page = 0;
  var working = false;
  static const titles = ['Network Switcher', 'Setup', 'Shortcuts', 'Settings'];

  NetworkBridge get bridge => ref.read(networkBridgeProvider);

  @override
  void initState() {
    super.initState();
    _appearance();
  }

  Future<void> _appearance([Fields? update]) async {
    try {
      final value = await bridge.command(
        update == null ? 'getAppearance' : 'saveAppearance',
        update,
      );
      if (!mounted || value is! Map) return;
      setState(() {
        theme = value['theme'] as String? ?? 'system';
        haptics = value['haptics'] as bool? ?? true;
        dynamicSeed = value['dynamicSeed'] as int?;
      });
    } on PlatformException {
      if (update != null) _notice('Could not save appearance.');
    } on MissingPluginException {
      // The app uses default appearance outside its Android host.
    }
  }

  void _notice(String text) {
    if (!mounted) return;
    messenger.currentState
      ?..hideCurrentSnackBar()
      ..showSnackBar(SnackBar(content: Text(text)));
  }

  Future<void> _run(
    String method, {
    Fields? args,
    String? ifTrue,
    String? ifFalse,
  }) async {
    if (working) return;
    setState(() => working = true);
    try {
      final value = await bridge.command(method, args);
      if (!mounted) return;
      if (method == 'requestAddTile') {
        _notice(switch (value) {
          1 => 'Tile already added.',
          2 => 'Tile added.',
          _ => 'You can also add the tile from the Quick Settings editor.',
        });
      } else if (value == true && ifTrue != null) {
        _notice(ifTrue);
      } else if (value == false && ifFalse != null) {
        _notice(ifFalse);
      }
    } on PlatformException catch (error) {
      _notice(error.message ?? 'Android could not complete this action.');
    } on MissingPluginException {
      _notice('Network controls are available on Android.');
    } finally {
      if (mounted) setState(() => working = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final current = ref.watch(networkStateProvider);
    final state =
        current.value ??
        NetworkState({
          'operationStatus': current.isLoading ? 'LOADING' : 'UNAVAILABLE',
        });
    final seed = Color(
      theme == 'dynamic' ? dynamicSeed ?? 0xFF6A1B9A : 0xFF6A1B9A,
    );
    ThemeData appearance(Brightness brightness) => ThemeData(
      colorScheme: ColorScheme.fromSeed(
        seedColor: seed,
        brightness: brightness,
      ),
      materialTapTargetSize: MaterialTapTargetSize.padded,
      visualDensity: VisualDensity.standard,
    );
    return MaterialApp(
      title: 'Network Switcher',
      debugShowCheckedModeBanner: false,
      scaffoldMessengerKey: messenger,
      theme: appearance(Brightness.light),
      darkTheme: appearance(Brightness.dark),
      themeMode: switch (theme) {
        'light' => ThemeMode.light,
        'dark' => ThemeMode.dark,
        _ => ThemeMode.system,
      },
      home: Builder(
        builder: (context) {
          final disabled = working || state.isBusy;
          return Scaffold(
            appBar: AppBar(
              title: Text(titles[page]),
              actions: [
                IconButton(
                  tooltip: 'Refresh device status',
                  onPressed: working ? null : () => _run('refresh'),
                  icon: const Icon(Icons.refresh),
                ),
              ],
            ),
            body: SafeArea(
              bottom: false,
              child: Align(
                alignment: Alignment.topCenter,
                child: ConstrainedBox(
                  constraints: const BoxConstraints(maxWidth: 640),
                  child: ListView(
                    key: PageStorageKey(page),
                    padding: const EdgeInsets.fromLTRB(20, 12, 20, 28),
                    children: switch (page) {
                      1 => _setup(context, state),
                      2 => _shortcuts(context, working),
                      3 => _preferences(context, state, disabled),
                      _ => _home(context, state, disabled),
                    },
                  ),
                ),
              ),
            ),
            bottomNavigationBar: NavigationBar(
              selectedIndex: page,
              animationDuration: MediaQuery.disableAnimationsOf(context)
                  ? Duration.zero
                  : null,
              onDestinationSelected: (index) => setState(() => page = index),
              destinations: const [
                NavigationDestination(
                  icon: Icon(Icons.network_cell_outlined),
                  label: 'Network',
                ),
                NavigationDestination(
                  icon: Icon(Icons.fact_check_outlined),
                  label: 'Setup',
                ),
                NavigationDestination(
                  icon: Icon(Icons.widgets_outlined),
                  label: 'Shortcuts',
                ),
                NavigationDestination(
                  icon: Icon(Icons.settings_outlined),
                  label: 'Settings',
                ),
              ],
            ),
          );
        },
      ),
    );
  }

  List<Widget> _home(BuildContext context, NetworkState state, bool disabled) {
    final colors = Theme.of(context).colorScheme;
    final stamp = state.get<int>('lastVerifiedAt');
    return [
      DecoratedBox(
        decoration: BoxDecoration(
          color: colors.surfaceContainer,
          borderRadius: BorderRadius.circular(24),
        ),
        child: Padding(
          padding: const EdgeInsets.all(20),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              const Text('Current connection'),
              const SizedBox(height: 8),
              Semantics(
                liveRegion: true,
                child: Text(
                  state.connection,
                  style: Theme.of(context).textTheme.headlineMedium,
                ),
              ),
              const SizedBox(height: 8),
              const Text(
                'Switch the preferred mode, even when 5G coverage is unavailable. Leave the phone unlocked while Settings opens and closes.',
              ),
              const SizedBox(height: 18),
              FilledButton.icon(
                onPressed: disabled ? null : () {
                  if (!state.phonePermission || !state.automation) {
                    setState(() => page = 1);
                  } else {
                    _run('toggleNetwork');
                  }
                },
                icon: const Icon(Icons.swap_horiz),
                label: Text(
                  state.status == 'LOADING'
                      ? 'Checking device…'
                      : state.phonePermission && state.automation
                      ? 'Switch 4G / 5G'
                      : 'Set up switching',
                ),
              ),
            ],
          ),
        ),
      ),
      _heading(context, 'Connection details'),
      _detail('Reported data network', state.connection),
      _detail('Last switch', state.get<String>('switchResult') ?? 'No result yet'),
      if (state.get<String>('shutdownResult') case final result?)
        _detail('Accessibility check', result),
      if (state.get<String>('displayTechnology') case final indicator?)
        _detail('Display indicator', indicator),
      _detail('Selected SIM', state.get<String>('simLabel') ?? 'Unknown'),
      _detail(
        'Last checked',
        stamp == null
            ? 'Not available'
            : MaterialLocalizations.of(context).formatTimeOfDay(
                TimeOfDay.fromDateTime(
                  DateTime.fromMillisecondsSinceEpoch(stamp),
                ),
              ),
      ),
      const SizedBox(height: 12),
      if (state.phonePermission && state.sims.isNotEmpty)
        _simPicker(state, disabled),
      _heading(context, 'Device access'),
      Text(
        state.status == 'AIRPLANE_MODE' ? 'Airplane mode is on.' : state.access,
      ),
      const SizedBox(height: 8),
      const Text(
        'Switching may briefly interrupt mobile data.',
      ),
    ];
  }

  Widget _simPicker(NetworkState state, bool disabled) => DropdownMenu<int>(
    key: ValueKey((
      state.id,
      state.sims.map((sim) => sim['label']).join('|'),
      disabled,
    )),
    expandedInsets: EdgeInsets.zero,
    enabled: !disabled,
    label: const Text('Selected SIM'),
    initialSelection: state.id,
    onSelected: (id) => _run(
      'selectSubscription',
      args: {'subscriptionId': id == -1 ? null : id},
    ),
    dropdownMenuEntries: [
      const DropdownMenuEntry(value: -1, label: 'Follow active data SIM'),
      for (final sim in state.sims)
        if (sim['subscriptionId'] is int)
          DropdownMenuEntry(
            value: sim['subscriptionId'] as int,
            label: '${sim['label']}',
          ),
    ],
  );

  List<Widget> _setup(BuildContext context, NetworkState state) => [
    _heading(context, 'Set up one-tap switching'),
    if (state.get<String>('device') case final model?) Text(model),
    const SizedBox(height: 8),
    Text(state.access),
    const Divider(height: 32),
    const Text(
      '1. Allow phone access',
      style: TextStyle(fontWeight: FontWeight.bold),
    ),
    const Text('Used to identify active SIMs and report the data connection.'),
    TextButton(
      onPressed: state.phonePermission || working
          ? null
          : () => _run('requestPhonePermission'),
      child: Text(
        state.phonePermission ? 'Phone access granted' : 'Allow phone access',
      ),
    ),
    const Text(
      '2. Enable Network Switcher in Accessibility',
      style: TextStyle(fontWeight: FontWeight.bold),
    ),
    const Text(
      'After you tap Switch, the service reads and taps Android Settings to change Preferred network type or Enable 5G. Use English labels and one active SIM. Screen contents are not saved or shared.',
    ),
    OutlinedButton(
      onPressed: working ? null : () => _run('openAccessibility'),
      child: Text(state.automation ? 'Manage accessibility' : 'Open accessibility settings'),
    ),
    if (state.automation)
      OutlinedButton(
        onPressed: working ? null : () => _run('disableAutomation'),
        child: const Text('Turn off Network Switcher accessibility'),
      ),
    SwitchListTile(
      contentPadding: EdgeInsets.zero,
      title: const Text('Turn off accessibility after each switch attempt'),
      subtitle: const Text(
        'Leave the floating shortcut off. Tap the tile, then enable Network Switcher within 45 seconds to switch once. On ColorOS, look under Downloaded apps.',
      ),
      value: state.get<bool>('autoOff') ?? true,
      onChanged: working
          ? null
          : (enabled) => _run('setAutoOff', args: {'enabled': enabled}),
    ),
    const Divider(height: 32),
    const Text(
      '3. Optional shortcuts',
      style: TextStyle(fontWeight: FontWeight.bold),
    ),
    const Text(
      'Test Switch 4G / 5G on the Network tab, then add the tile or widget from Shortcuts.',
    ),
  ];

  List<Widget> _shortcuts(BuildContext context, bool disabled) => [
    _heading(context, 'Quick Settings tile'),
    const Text(
      'Add the tile, or open Quick Settings → Edit and drag Network Switcher into your active tiles. Long-press it to open Android network settings where supported.',
    ),
    OutlinedButton(
      onPressed: disabled ? null : () => _run('requestAddTile'),
      child: const Text('Add Quick Settings tile'),
    ),
    _heading(context, 'Home-screen widget'),
    const Text(
      'Long-press your home screen, choose Widgets, then find Network Switcher. Tap it to switch modes.',
    ),
    _heading(context, 'Pinned shortcut'),
    const Text(
      'Pin a shortcut to your launcher. Tap it and confirm to switch modes.',
    ),
    OutlinedButton(
      onPressed: disabled
          ? null
          : () => _run(
              'requestPinnedShortcut',
              ifTrue: 'Confirm the shortcut in your launcher.',
              ifFalse: 'Your launcher does not support pinning shortcuts.',
            ),
      child: const Text('Pin shortcut'),
    ),
  ];

  List<Widget> _preferences(
    BuildContext context,
    NetworkState state,
    bool disabled,
  ) => [
    _heading(context, 'Appearance'),
    DropdownMenu<String>(
      initialSelection: theme,
      label: const Text('Theme'),
      expandedInsets: EdgeInsets.zero,
      onSelected: (value) => _appearance({'theme': value}),
      dropdownMenuEntries: [
        const DropdownMenuEntry(value: 'system', label: 'Follow system'),
        const DropdownMenuEntry(value: 'light', label: 'Light'),
        const DropdownMenuEntry(value: 'dark', label: 'Dark'),
        if (dynamicSeed != null)
          const DropdownMenuEntry(value: 'dynamic', label: 'Wallpaper colors'),
      ],
    ),
    SwitchListTile(
      contentPadding: EdgeInsets.zero,
      title: const Text('Haptic feedback'),
      value: haptics,
      onChanged: (value) => _appearance({'haptics': value}),
    ),
    _heading(context, 'SIM'),
    if (state.sims.isNotEmpty) _simPicker(state, disabled),
    _heading(context, 'Privacy and diagnostics'),
    const Text(
      'Preferences stay on this device. Diagnostics omit SIM identifiers and phone numbers. Android opens a share sheet only when you request it.',
    ),
    OutlinedButton(
      onPressed: working ? null : () => _run('exportDiagnostics'),
      child: const Text('Share diagnostics'),
    ),
  ];

  Widget _heading(BuildContext context, String text) => Padding(
    padding: const EdgeInsets.only(top: 22, bottom: 10),
    child: Semantics(
      header: true,
      child: Text(text, style: Theme.of(context).textTheme.titleMedium),
    ),
  );

  Widget _detail(String label, String value) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 6),
    child: Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Expanded(child: Text(label)),
        const SizedBox(width: 12),
        Flexible(
          child: Text(
            value,
            textAlign: TextAlign.end,
            style: const TextStyle(fontWeight: FontWeight.w600),
          ),
        ),
      ],
    ),
  );
}
