# Media List

Java and XML starter for the CS4411 Android project. Open the empty media list,
tap **Add media** to preview the form, and tap **Cancel** to return.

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

Open **Media List** from the emulator's app drawer.
