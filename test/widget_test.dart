import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:network_switcher/main.dart';
import 'package:network_switcher/network_bridge.dart';

class TestBridge extends NetworkBridge {
  TestBridge(this.status);
  final NetworkState status;
  final calls = <(String, Fields?)>[];

  @override
  Stream<NetworkState> get states => Stream.value(status);

  @override
  Future<Object?> command(String name, [Fields? args]) async {
    calls.add((name, args));
    return null;
  }
}

Future<void> show(WidgetTester tester, TestBridge bridge) async {
  await tester.pumpWidget(
    ProviderScope(
      overrides: [networkBridgeProvider.overrideWithValue(bridge)],
      child: const NetworkSwitcherApp(),
    ),
  );
  await tester.pumpAndSettle();
}

void main() {
  testWidgets('requests a toggle without inferring the target from LTE', (
    tester,
  ) async {
    final bridge = TestBridge(
      const NetworkState({
        'subscriptionId': 17,
        'operationStatus': 'READY',
        'capability': 'AUTOMATION',
        'phonePermission': true,
        'connectedTechnology': 'LTE',
        'simLabel': 'SIM 1',
      }),
    );
    await show(tester, bridge);
    expect(find.text('4G LTE'), findsWidgets);
    final settings = find.widgetWithText(
      FilledButton,
      'Switch 4G / 5G',
    );
    await tester.ensureVisible(settings);
    await tester.tap(settings);
    await tester.pumpAndSettle();
    expect(bridge.calls.last.$1, 'toggleNetwork');
    expect(bridge.calls.last.$2, isNull);
  });

  testWidgets('missing accessibility routes to setup', (
    tester,
  ) async {
    final bridge = TestBridge(
      const NetworkState({
        'operationStatus': 'READY',
        'capability': 'MANUAL',
        'phonePermission': true,
      }),
    );
    await show(tester, bridge);
    await tester.tap(find.text('Set up switching'));
    await tester.pumpAndSettle();
    expect(find.text('Set up one-tap switching'), findsOneWidget);
    expect(find.textContaining('Preferred network type'), findsWidgets);
  });

  test('display indicator never changes the reported data connection', () {
    const state = NetworkState({
      'displayTechnology': '5G NSA indicator',
      'connectedTechnology': 'LTE',
      'phonePermission': true,
      'operationStatus': 'READY',
      'subscriptionId': 3,
    });
    expect(state.connection, '4G LTE');
    expect(state.access, contains('Preferred network type'));
  });
}
