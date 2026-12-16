# HDMI TV menu

The former projector entry now opens **Menú TV**. Connect a TV to a device that
exposes a secondary Android presentation display, choose the HDMI input on the TV,
then select the destination in this screen. The operator's POS remains interactive.
A TV or adapter that only mirrors the primary screen cannot provide independent output.

## Playback

- Fixed 16:9 composition, fitted to the display with black letterboxing as needed.
- Left half: full catalog list, with the playing product highlighted. Long lists
  automatically scroll to keep the selection visible. Right half: that same
  product's photo/video, description and price; a single cursor drives both halves.
- Large canonical Komanda wordmark: Instrument Sans regular, white, -0.05em tracking.
- All TV text explicitly inherits Instrument Sans, including product names,
  descriptions, prices, list rows, counters, empty states and loading/error messages.
- Black background, dark `#181818` surfaces and `#663399` selected-product accent.
  Selected text and the preview price stay white for contrast.
- One active, in-stock product at a time, preserving catalog order. Products in
  paused, archived or missing categories are excluded.
- Sauce/dressing categories (Spanish words `salsa`, `salsas`, `aderezo`, `aderezos`,
  case/accent insensitive) and product names starting with `salsa`/`salsas` are
  excluded from both halves. Dishes such as "Pollo con salsa" remain eligible.
- Existing catalog videos play once, muted, then advance. Images/text show for ten
  seconds. Videos that fail or stall for fifteen seconds fall back to image/text.
- Missing/broken images retain the product name, description and price.
- Catalog refresh every sixty seconds while the POS is started; manual refresh is
  available in settings. Temporary failures retain the last successful in-memory
  catalog. This is not a persistent offline cache.
- Logout/session or tenant change clears the external menu. Access-denied catalog
  responses also clear it. No credentials are attached to public media requests.
- Preview uses images only, avoiding a second simultaneous video decoder.
- The built-in rear artwork is preserved unless the operator explicitly chooses
  that display. Android exposes no public stable display identifier: destination
  selection uses display ID and name. Reselect after reboot if Android changes IDs.
- A disconnected explicitly selected TV never falls back to the rear display.

## API

No server or endpoint changes. Uses the existing authenticated tenant catalog
endpoints and `imageAssetId`, `videoAssetId`, `currency`, `itemType` fields.
Media uses the existing `/api/v1/public/media/:tenantId/:assetId` endpoint, which
enforces ready status and matching tenant/asset IDs.

## Device acceptance checklist

1. Connect a real TV over HDMI at 1080p; select it, keep taking orders on the POS.
2. Verify a large product photo, a video with audio (must be muted), a product with
   no assets, a long title/description and a weighted price.
3. Watch two complete loops, including a catalog containing only one video.
4. Change prices, pause products/categories and exhaust tracked stock in Business;
   verify the TV updates within the next catalog refresh.
5. Unplug/reconnect HDMI, change resolution, disable/enable TV output, and reboot.
   The built-in rear display must never receive a disconnected TV's menu.
6. Interrupt the network and try a broken video. The playlist must recover without
   blocking the checkout, and refresh errors must be visible in settings.
7. Background/foreground the app, leave settings, log out and switch tenants.
   Playback must release its player on disconnect and never show another tenant.

Hardware HDMI behavior and media decoding require a physical-device check.

## Automated checks and preview

`./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`

UI tests (including a sample, local-photo screenshot with no customer data):

```sh
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.komanda.business.features.tv.TvMenuScreenTest
adb exec-out run-as com.komanda.pos cat files/tv-menu-preview.png > tv-menu-preview.png
```

Use a landscape emulator for a readable preview. Espresso 3.7 is explicitly pinned
in the test configuration for recent Android input APIs; production dependencies
are unchanged.

The screenshot's menu and prices are sample data. The pizza photo is a test-only
fixture from https://images.unsplash.com/photo-1565299624946-b28f40a0ae38
and is not included in the production APK.
