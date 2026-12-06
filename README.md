# Scrim

Scrim is the Java and XML frontend for the CS4411 Android project. Home shows
featured films and Browse shows the full bundled SQLite catalog. Open a film
for its details, or sign in through Profile to manage your saved films in Watchlist.

The screen layouts are in `app/src/main/res/layout`. Their Java activities are in
`app/src/main/java/com/cs4411/medialist`.

## Run on a Mac

1. Install Android Studio and use SDK Manager to install Android SDK Platform 36.
2. Open this repository in Android Studio. Use JDK 17 for Gradle.
3. In Device Manager, create a Pixel emulator with an ARM64 image for Apple Silicon.
4. Select the emulator and click **Run**. You can edit the Java and XML files in VS Code.

With the Android SDK configured and an emulator running, you can also build and
install the debug app from the VS Code terminal.

```sh
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
./gradlew :app:installDebug
```

Open **Scrim** from the emulator's app drawer.
