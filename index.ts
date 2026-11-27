import 'expo-router/entry';

import { requireOptionalNativeModule } from 'expo';
import { NativeModules, Platform, TurboModuleRegistry } from 'react-native';

// Android home screen widgets. Only loaded when this build includes the widget native
// module, so Expo Go or an older APK starts normally instead of crashing on it.
if (
  Platform.OS === 'android' &&
  (TurboModuleRegistry.get('AndroidWidget') != null || NativeModules.AndroidWidget != null)
) {
  require('./src/widgets/register');
}

// iPhone home screen widgets and the workout's Live Activity (expo-widgets), the same
// way: only when the build has the native module.
if (Platform.OS === 'ios' && requireOptionalNativeModule('ExpoWidgets') != null) {
  require('./src/widgets/ios');
}

// Spotter on a Wear OS watch (docs/wear-os.md): snapshot out, watch sessions in. Only when
// this build has the module; it opens its own connection, like the widgets, so it also
// works when Android starts Spotter in the background for a widget.
if (Platform.OS === 'android' && requireOptionalNativeModule('SpotterWear') != null) {
  const { startWear } = require('./src/lib/wear');
  const { widgetDb } = require('./src/widgets/db');
  startWear(widgetDb);
}
