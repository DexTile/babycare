# Ημερολόγιο Μωρού — Android Project

Complete native Android project wrapping your Greek **Ημερολόγιο Μωρού** app:
- **First-Launch Baby Info Setup:** Prompts for Name, Sex (Αγόρι / Κορίτσι), Birth Date, Birth Weight, and Birth Height on first open (can be edited anytime in Settings).
- **Automatic Theme by Sex:** Selecting Αγόρι or Κορίτσι automatically adjusts the app's day & night color palette and Android system bars.
- **Simple In-App Timer with Exact Save:** Original clean timer (`Έναρξη` / `Παύση` / `Συνέχεια`, `Αποθήκευση`, `Μηδενισμός`) that saves the exact `MM:SS` time displayed.
- **Stays Awake When Running or Paused:** Keeps the screen on automatically (`FLAG_KEEP_SCREEN_ON`) while the timer is active or paused, releasing on reset/save.
- **Lock-Screen & Status-Bar Timer:** Live chronometer on the Android lock screen with **Έναρξη**, **Παύση**, and **Διακοπή** buttons synced directly with the app.
- **Native JSON Backup & Restore + Custom App Icons** across all Android densities (`mdpi`–`xxxhdpi`) and Adaptive Icons.

## Option 1: Compile via GitHub Actions (No Android Studio Needed)
1. Unzip `ImerologioMorou_Android_Final.zip`.
2. Upload all files and folders (including `.github/workflows/build-apk.yml`) to the **root** of your GitHub repository.
3. Open the **Actions** tab -> **Build Android APK** -> wait ~2–3 minutes -> download **ImerologioMorou-APK** under **Artifacts**.
4. Unzip the downloaded artifact and install `app-debug.apk` on your Android phone.

## Option 2: Compile in Android Studio (PC)
1. Unzip `ImerologioMorou_Android_Final.zip` and open the folder in Android Studio.
2. Wait for Gradle sync (JDK 17, Android SDK 36).
3. Click **Build -> Build Bundle(s) / APK(s) -> Build APK(s)**.
