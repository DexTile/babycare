# Ημερολόγιο Μωρού — Android Project (with Local Home Wi-Fi Sync)

Complete native Android project wrapping your Greek/English **Ημερολόγιο Μωρού** app:
- **Local Home Wi-Fi Sync (2 Phones — Zero Cloud, Zero Accounts):** Built-in native peer discovery (`NsdManager` + UDP LAN broadcast + optional manual IP fallback) and direct TCP two-way smart merging (`LocalSyncManager.kt`). Both phones sync feeds, diapers, weights, edits, deletions, and baby profile directly over your home Wi-Fi with no Firebase, no URLs, and no internet required.
- **Graphic Lock-Screen & Status-Bar Timer:** Custom `RemoteViews` timer matching the in-app design, baby theme color (Pink/Blue/Neutral), language (EL/EN), and dark mode, with Start/Pause/Resume, Save, and Clear controls.
- **2-Row Responsive In-App Timer:** Start/Pause + Save on row 1, Clear below, saving exact `MM:SS` duration and keeping the screen awake while running or paused.
- **First-Launch Baby Info Setup, Bilingual Support (Ελληνικά / English), Full JSON Backup & Restore, and **Backup for Doctor (PDF)** (pediatrician summary report with Save PDF, Share PDF, and Text Summary).**

## Compile via GitHub Actions
1. Unzip `ImerologioMorou_Android_v18.zip` and upload the files to the root of your GitHub repository (including `app/src/main/java/com/imerologiomorou/app/LocalSyncManager.kt`).
2. Open **Actions -> Build Android APK** -> download **ImerologioMorou-APK** and install `app-debug.apk` on both phones.
