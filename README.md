# Soundgasm Player (Android)

## Build on a PC
1. Install Android Studio.
2. Unzip this folder, then in Android Studio choose Open and pick the `MyAudio` folder.
3. Wait for Gradle sync (first time needs internet). Install SDK 34 if it asks.
4. Menu: Build > Build APK(s). The file is `app/build/outputs/apk/debug/app-debug.apk`.
5. Copy it to your phone and open it, allowing installs from unknown sources.

Command line (needs JDK 17+ and the Android SDK): `gradlew assembleDebug`

## Where to change things
| Want to change | File (under app/src/main) |
|---|---|
| Screens, colours, player | assets/index.html |
| Library, soundgasm reading, search | assets/backend.js |
| Search check dialog, back button | java/com/myaudio/app/MainActivity.java |
| Background playback notification | java/com/myaudio/app/PlayService.java |
| App name | res/values/strings.xml |
| Icon | res/drawable/ic_fg.xml |

## Notes
- The notification only reopens the app. It has no play or skip buttons yet.
- The library starts empty; it does not import the Termux version's data.
- Keep installing builds from the same PC, or uninstall first (which erases the library).
