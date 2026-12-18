# Run Tracker (Android)

Tracks run distance by GPS. Keeps recording with the screen off (foreground service + notification).

## Option A - build the APK in the cloud (no Android Studio)
1. Create a new GitHub repository and upload everything in this folder (including the hidden `.github` folder).
2. Open the repo's **Actions** tab -> **Build APK** -> wait ~3 min for the green tick.
3. Open the finished run, download **RunTracker-apk**, unzip it to get `app-debug.apk`.
4. Copy it to your phone, open it, and allow "Install unknown apps" for your file manager/browser when asked.

## Option B - Android Studio
Open this folder in Android Studio, plug in your phone (USB debugging on), press Run.

## First run
Tap Start, allow **Precise** location and notifications. Use "While using the app" - that is enough.
