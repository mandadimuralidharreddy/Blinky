# BlinkBuddy

Android TV app that reminds kids to blink while they watch YouTube.

- Full-screen "blink your eyes" banner every 30 s for 5 s
- Starts when YouTube opens (and on TV boot); runs only while a video is playing
- 4-digit parent PIN required to stop it
- Optional Gemini check on the video title to skip videos that are not for kids
- Tiny green/red status dot (on/off)

## Build
Create `local.properties` (not committed):

```
sdk.dir=/path/to/android/sdk
gemini.key=YOUR_GEMINI_API_KEY   # optional; without it every video counts as kids'
```

```
./gradlew assembleDebug
adb connect <TV_IP>:5555
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell appops set com.example.blinktv SYSTEM_ALERT_WINDOW allow
adb shell appops set com.example.blinktv GET_USAGE_STATS allow
adb shell appops set com.example.blinktv PROJECT_MEDIA allow   # silent screen capture: a frame is sent to Gemini to tell kids videos apart
adb shell pm grant com.example.blinktv android.permission.DUMP
```

The Gemini key is compiled into the APK: fine for a home project, do not share the APK.
