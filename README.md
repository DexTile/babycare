# Ημερολόγιο Μωρού — Android Project (Updatable Release Build + In-App Updater)

Complete native Android project for **Ημερολόγιο Μωρού / Baby Diary**:
- **Seamless Updates Without Losing Data:** Permanently signed with a consistent keystore (`app/signing/app-release.jks`, or optional GitHub Secrets override) and auto-incrementing `versionCode`, so every new APK installs directly over the previous version while keeping all saved baby diary and health booklet records intact.
- **Built-In In-App Updater (GitHub Releases):** GitHub Actions automatically publishes each build as a GitHub Release with the `.apk` attached. Open **Settings -> App Updates** to check, download, and install updates right inside the app.
- **12 Languages:** Greek, English, German, French, Italian, Russian, Serbian, Spanish, Polish, Portuguese, Swedish, and Norwegian.
- **Local Home Wi-Fi Sync (2 Phones — Zero Cloud), Lock-Screen Feed Timer, Health Booklet & Doctor Report PDF.**

## How to Build & Update via GitHub Actions
1. Unzip `ImerologioMorou_Android_v34.zip` and upload all files to your GitHub repository (including `.github/workflows/build-apk.yml`, `app/build.gradle.kts`, `app/signing/app-release.jks`, and `app/src/main/java/com/imerologiomorou/app/AppUpdateManager.kt`).
2. Wait for **Actions -> Build Android APK** to finish — it creates a signed APK both in **Artifacts** and under **Releases**.
3. **One-time switch from old debug builds:** Back up your data in **Settings -> Backup**, uninstall the old debug APK, install this signed `v34` APK, and restore your backup.
4. **All future updates (`v35+`):** Just commit your changes to GitHub — tap **Settings -> App Updates -> Check for updates** inside the app (or install the new APK directly) to update in place without uninstalling or losing data.
