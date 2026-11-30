# Lights Map

One-tap GPS tagging for Christmas light displays, with coverage tracking. Phase 1 of the spec.

## What's in Phase 1

- **Big TAG button.** Tap = tag, long-press = ⭐ must-see. Haptic buzz plus "Saved ✓ – UNDO".
- **Drive sessions.** A foreground service logs a GPS breadcrumb every ~3 s (only when you've moved 5 m+) so coverage can be mapped later. Tapping TAG starts a session automatically.
- **Tag from anywhere:**
  - Session notification with **📍 TAG / ⭐ MUST-SEE / Stop** buttons (also visible on the lock screen)
  - Home-screen widget (big TAG + ⭐)
  - Quick-settings tile ("Tag lights"): edit your quick settings to add it
- **Offline-first.** Everything is stored on the phone in SQLite.
- **Export.** GeoJSON (tags + tracks) and CSV with Google Maps links, through the share sheet. Drop the GeoJSON on geojson.io to see it on a map.

Each tag records lat/lng, accuracy, speed, heading, time, tier, session and input source (phone / widget / tile / notification), so the later review step can correct tap lag and aim Street View.

## Install on your phone

Every push to `main` builds an APK in GitHub Actions and publishes it to the **`latest`** release.

1. On your phone, open the repo → **Releases → Latest build** → tap the `.apk`.
2. Allow your browser to install unknown apps when prompted.
3. Later builds install over the top (same signing key), so your data is kept.

## Build locally (optional)

```
./gradlew assembleDebug
```

Requires JDK 17 and the Android SDK (API 35).

## Notes

- `app/debug.keystore` is a throwaway debug key, committed so every CI build installs over the last one. Use a real key for any Play Store release.
- Bluetooth steering-wheel button and Android Auto come in later phases.
