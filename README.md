# Ημερολόγιο Μωρού — Android Project

Complete native Android project wrapping your Greek **Ημερολόγιο Μωρού** app with:
- **Live Lock-Screen & Status-Bar Timer** (`TimerForegroundService.kt`) with native Android chronometer and **Παύση / Συνέχεια / Μηδενισμός** buttons.
- **Keep Screen On** automatically while the timer is running (`FLAG_KEEP_SCREEN_ON`).
- **Native Backup & Restore** file picker/saver for JSON backups.
- **Custom App Icon** included for all Android densities + Adaptive Icons.

## Option 1: Compile in Android Studio (PC)
1. Unzip `ImerologioMorou_Android.zip` to a folder on your PC.
2. Open **Android Studio** -> **Open** -> select the unzipped folder.
3. Wait for Gradle sync to finish (requires JDK 17 and Android SDK 36).
4. Click **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**.
5. Find your APK in `app/build/outputs/apk/debug/app-debug.apk`.

## Option 2: Compile for Free in the Cloud (GitHub Actions — No Android Studio Needed)
1. Create a new repository on [GitHub](https://github.com/new) (private or public).
2. Unzip `ImerologioMorou_Android.zip` and upload all files/folders (including the `.github` folder) to the repository.
3. Open the **Actions** tab in your GitHub repository -> select **Build Android APK** -> click **Run workflow** (or wait for the automatic build on push).
4. When it finishes (~2–3 minutes), click the workflow run and download **ImerologioMorou-APK** under **Artifacts**.
5. Unzip the downloaded artifact and install `app-debug.apk` on your Android phone.
