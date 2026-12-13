import 'package:flutter/services.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

typedef Fields = Map<Object?, Object?>;

class NetworkBridge {
  const NetworkBridge();

  static const _commands = MethodChannel('com.networkswitcher/control');
  static const _events = EventChannel('com.networkswitcher/events');

  Stream<NetworkState> get states => _events.receiveBroadcastStream().map(
    (event) => NetworkState(Map<Object?, Object?>.from(event as Map)),
  );

  Future<Object?> command(String name, [Fields? args]) =>
      _commands.invokeMethod<Object?>(name, args);
}

final networkBridgeProvider = Provider((ref) => const NetworkBridge());
final networkStateProvider = StreamProvider(
  (ref) => ref.watch(networkBridgeProvider).states,
);

class NetworkState {
  const NetworkState(this.fields);
  final Fields fields;

  T? get<T>(String key) => fields[key] is T ? fields[key] as T : null;
  int? get id => get<int>('subscriptionId');
  String get connection => switch (get<String>('connectedTechnology')) {
    'LTE' => '4G LTE',
    'NR' => '5G NR',
    'OTHER' => 'Other cellular network',
    _ => 'Unknown',
  };
  String get status => get<String>('operationStatus') ?? 'UNAVAILABLE';
  bool get isBusy => status == 'LOADING';
  bool get phonePermission => get<bool>('phonePermission') == true;
  bool get automation => get<String>('capability') == 'AUTOMATION';
  List<Fields> get sims => (get<List>('subscriptions') ?? const [])
      .whereType<Map>()
      .map((entry) => Map<Object?, Object?>.from(entry))
      .toList();
  String get access => switch (status) {
    'AIRPLANE_MODE' =>
      'Airplane mode is on. Turn it off to see the connection.',
    _ when !phonePermission => 'Allow phone access in Setup.',
    _ when id == null => 'No active SIM selected.',
    _ when !automation => 'Enable accessibility in Setup to switch Preferred network type.',
    _ => 'Accessibility connected. Switching requires one active SIM.',
  };
}
