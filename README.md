# Swan Assistant
An Android voice assistant (Kotlin). Say "Hey Swan" or tap the floating bubble. Drag it to move it, hold it to close.

Commands: "open <app>", "search <topic>", "set a timer for 5 minutes", "what time is it". Anything else goes to OpenAI if you enter an API key in the app.

## Build
Push to GitHub, open **Actions**, pick the latest run and download `swan-apk`. Or open the folder in Android Studio.

Never commit an API key. The key you type is stored unencrypted in the app's private storage.
