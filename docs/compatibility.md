# Compatibility

**Confirmed on one device:** OnePlus 13 (CPH2649), Android 17, ColorOS in English, one active Jio SIM. The tester confirmed switching in both directions, automatic service shutdown, and the v1.3.0 pending request flow. UPI worked after shutdown on this phone. Other firmware, payment apps and carriers remain unverified.

## Why Settings is still visible

On this phone, operator and data-roaming intents both landed on the Mobile network overview, with or without a subscription ID. None opened the 4G/5G picker directly. The service navigates the visible controls instead. It recognizes English labels; changes to the layout, missing controls or carrier restrictions can prevent a switch.

## Physical-device check

1. Enable phone access and Network Switcher accessibility in Setup. Check the initial Preferred network type or Enable 5G setting.
2. With the phone unlocked, tap Switch 4G / 5G once. Let Settings finish. Confirm the preference changed manually and compare with Last switch. An LTE connection alone cannot confirm that 5G is disabled.
3. Tap the Quick Settings tile to switch back and verify the original preference. Repeat with the widget and pinned shortcut.
4. With auto-off enabled, verify the service is off in Android Accessibility after switching. Tap the tile again, enable the service within 45 seconds and check that exactly one switch follows.
5. Repeat but let the request expire. Enabling the service afterwards should not switch anything. Turn it off manually after this test.
6. Check that airplane mode, missing phone permission and multiple active SIMs prevent automation.

If ColorOS hides a control, uses different labels or blocks accessibility, check the preference before retrying. Report the result message and non-personal control labels only.
