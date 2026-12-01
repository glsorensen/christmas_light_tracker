# Lights Map

One-tap GPS tagging for Christmas light displays, with Strava-style drive tracking on a Google Map and cloud backup to Supabase.

## What it does

- **Map home screen.** A dark Google Map shows every street you've driven (blue coverage lines) and every display you've tagged (red dots, gold ⭐ for must-sees). You can filter by season.
- **Strava-style recording.** Tap **Start drive** and your route draws live in orange. A bottom panel shows time, miles and lights. Tap the big red **TAG** button to tag, or hold it for ⭐. The camera follows the car until you pan away.
- **Drives.** Each drive gets a card with its route shape and stats. Tap a card for a full map summary and a list of its tags.
- **Tag details.** Tap any pin to star or unstar it, delete it, open Street View or get directions.
- **Accurate pins.** Each tag is dead-reckoned to where the car was about 1.2 s before your tap (reaction time), using GPS speed and heading. Any pin can be nudged with **Move pin** (pan the map under a crosshair).
- **Must-see tour.** **Plan a must-see tour** orders your ⭐ houses into a short loop from where you are, previews it with numbered stops (tap a stop to skip it), and opens it in Google Maps. Tours with more than 10 stops are split into parts.
- **Share link.** The **You** tab can create a secret link to a read-only web map of your tagged houses, with no routes or times. The map has its own tour button. Stop sharing at any time to kill the link.
- **Tag from anywhere.** The session notification, home-screen widget and quick-settings tile all still work.
- **Offline-first.** Everything saves to the phone first. When you're online it syncs to Supabase in the background, and signing in on a new phone restores everything.
- **Export.** GeoJSON (tags and routes) plus a CSV with Google Maps links.

## One-time setup

The app reads three GitHub secrets at build time (**Settings → Secrets and variables → Actions → New repository secret**):

| Secret | Where it comes from |
|---|---|
| `MAPS_API_KEY` | Google Cloud Console (see below) |
| `SUPABASE_URL` | Supabase → Project Settings → API → Project URL |
| `SUPABASE_ANON_KEY` | Supabase → Project Settings → API → `anon` `public` key |

If a secret is missing, the app still builds. It just shows a "not set up" notice in place of that feature.

### Google Maps key
1. Go to https://console.cloud.google.com, create a project, and set up billing. The Maps SDK for Android has unlimited free mobile map loads, but Google still requires a billing account.
2. Under **APIs & Services → Library**, enable **Maps SDK for Android**.
3. Under **APIs & Services → Credentials → Create credentials → API key**, restrict the key:
   - **Application restrictions:** Android apps → package `app.lightsmap`, SHA-1 `C5:4F:2F:60:CA:54:6A:05:3F:FB:1A:0E:3F:BF:D7:46:29:C8:03:3B`
   - **API restrictions:** Maps SDK for Android only
4. Save it as the `MAPS_API_KEY` secret.

### Supabase
1. Create a free project at https://supabase.com.
2. Open **SQL Editor**, paste in [`supabase/schema.sql`](supabase/schema.sql) and click **Run**.
3. Optional: under **Authentication → Sign In / Providers → Email**, turn off **Confirm email** so you can sign in right away.
4. Save the project URL and anon key as secrets.
5. Optional, for Google Maps on the share page: in Google Cloud, enable **Maps JavaScript API** and create a second API key restricted to **Websites** → `https://glsorensen.github.io/*` and to **Maps JavaScript API**. Save it as the `MAPS_WEB_KEY` secret. Without it, the page uses a dark OpenStreetMap instead.
6. Turn on the share page: **Settings → Pages → Build and deployment → Source: GitHub Actions**, then run **Actions → Share page → Run workflow** once.
7. Re-run the latest **Build APK** workflow (Actions tab → Build APK → Run workflow), install the new APK, then sign in on the **You** tab.

## Install on your phone

Every push to `main` builds an APK in GitHub Actions and publishes it to the **`latest`** release.

1. On your phone, open the repo → **Releases → Latest build** → tap the `.apk`.
2. Allow your browser to install unknown apps when prompted.
3. Later builds install over the top (same signing key), so your data is kept.

## Build locally (optional)

Put the same three keys in `local.properties`, then run:

```
./gradlew assembleDebug
```

Requires JDK 17 and the Android SDK (API 35).

## Notes

- `app/debug.keystore` is a throwaway debug key. It's committed so every CI build installs over the last one, and the Maps key restriction above uses its SHA-1. Use a real key for any Play Store release.
- The Supabase anon key is safe to ship in the app. Row-level security limits each account to its own rows.
- Sharing a map with family is a later step. Every row already has a `user_id`, so it only needs a groups table and wider policies.
