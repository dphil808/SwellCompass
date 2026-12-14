# Swell Compass — Android App & 4x2 Live Widget

This repository builds a downloadable **Swell Compass** Android APK containing:
- **Full Swell Compass App** (your complete interactive Kauai surf forecast, live NOAA buoys, winds, swell wrap, and Kilojoules toggle).
- **4x2 Home Screen Widget** showing the current Kauai 360° swell compass, small date/time readout, dominant swell & wind summary, and a **fast Play button** (~3 frames/sec stepping 3 hours per frame across 72 hours, then resetting to Now).

## How to Build Your APK on GitHub (No Software Required)
1. Create a new repository on [GitHub](https://github.com/new) (public or private).
2. Unzip `SwellCompass-Android-GitHub.zip` and upload all files/folders (make sure the hidden `.github/workflows/build-apk.yml` folder is included).
3. Open your repository's **Actions** tab on GitHub — the **Build Swell Compass APK** workflow runs automatically (or click **Run workflow**).
4. Once the green checkmark appears (~2 minutes), click the completed run and download **SwellCompass-APK** under **Artifacts**.
5. Transfer `SwellCompass.apk` to your Android phone, tap to install (enable *Install unknown apps* if prompted), and add the **Swell Compass (4x2)** widget to your home screen!

## Widget Controls
- **Tap the Compass:** Opens the full Swell Compass app.
- **Tap PLAY / STOP:** Runs fast forecast playback (~3 days in ~7.5 seconds) and automatically resets back to **NOW** when finished.
- **Tap Date / Time:** Forces an immediate live refresh from Open-Meteo.
