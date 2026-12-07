# Scrim

Scrim is an Android app for finding movies and keeping a watchlist. It comes with 9,825 films and works offline.

## Features

**Home** shows featured movies and popular picks. Tap a movie to see its poster, release year, genres and description.

**Browse** lets you search by title and filter by genre and release year. You can use search and filters together.

**Swipe** shows one movie at a time. Swipe left to skip it, right to save it for later or up to mark it as watched. The buttons below the movie do the same thing.

**Dice** picks a random movie. You can roll again, save the pick or mark it as watched.

**Watchlist** keeps your saved movies in two tabs called To Watch and Watched. You can move movies between the tabs, and your list stays saved when you close the app.

**Profile** is where you create an account and sign in. Each account has its own watchlist on the device.

## How Scrim uses SQLite

Scrim uses Java and XML for its screens and Android’s SQLite tools to read and save data. The app copies the bundled movie database onto the device the first time it runs. Browse reads that database to search by title and filter by genre and year. Swipe and Dice also pick films from the same catalog. SQLite stores local accounts and each account’s watchlist, including which films were watched. As part of the project, we tested how grouping writes, recording changes, reading while writing, freeing storage and adding indexes affect database performance.

## Run the app

1. Open this folder in Android Studio.
2. Install Android SDK Platform 36 and set the Gradle JDK to 17.
3. Start an emulator in Device Manager, select it and click Run.
