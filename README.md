<p align="center"><img src="docs/logo.svg" width="130" alt="Dante logo"></p>
<h1 align="center">Dante</h1>
<p align="center">A music player for the files already on your Android phone.</p>

<p align="center"><img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="19%" alt="Home"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="19%" alt="The player"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="19%" alt="Mood map"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="19%" alt="Memory lane"> <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="19%" alt="Party"></p>

Dante plays the songs you already have. So do plenty of other apps, so this page sticks to what I haven't seen elsewhere.

- **Nine circles.** Dante listens to a few seconds of every song and sorts your library from Still to Inferno. Drag the heat slider to your mood and press shuffle.
- **Mood map.** Your library as a map, calm to wild and old to new. Draw a line and Dante plays the songs along it.
- **It can DJ.** It finds the beat in your songs and lays the next one on top, beat on beat. Party builds a whole set, and you can save the set as one audio file.
- **Every song has its own shape.** The cover is cut to a shape that comes from the song's heat and beat.
- **Memory lane.** Open March and hear what March sounded like.
- **Turn the cover like a record,** guess your own songs from two seconds, let two songs fight for your top 50, or seal a playlist until a day you choose.
- **Skip the intro, keep the file.** Any song can start later, end sooner or play louder.
- **Amharic songs, typed in English letters.** "tizita", "tizeta" and ትዝታ all find the same song. The app speaks Amharic too.

## Two editions

The code here is the F-Droid edition. The APKs under [Releases](https://github.com/RobGold99/dante-releases/releases) are another edition of the same app: they use Samsung's font, update themselves, and can time plain lyrics by listening to the song. Those three parts can't be shared under a free licence, so they aren't here. In this edition you time lyrics by tapping along, or find lyrics that are already timed.

The two are signed with different keys. To move from one to the other, back up in Dante, uninstall, install the other one and restore the backup.

## What goes online

Nothing about your music, until you say so. Dante starts offline and asks the first time you want something looked up. After that it sends song titles and artist names to [LRCLIB](https://lrclib.net), [MusicBrainz](https://musicbrainz.org), the [Cover Art Archive](https://coverartarchive.org), Deezer and iTunes. With your own AcoustID key it can also send a sound fingerprint. Files, playlists and history stay on the phone. All of it is in [`Online.kt`](app/src/main/java/studio/gezat/dante/Online.kt).

## Build it

The screens are web pages inside a Kotlin app. You need Node 22, JDK 17 and the Android SDK.

```sh
npm ci
npm run build
gradle assembleRelease
```

`npm run try` opens the screens in a browser with made-up songs.

## Licence

Dante is free software under the [GNU General Public License 3](LICENSE). Other people's work in it: AndroidX and Media3, Kotlin and Material Symbols (Apache 2.0), Preact (MIT), TagLib (MPL 1.1) through Kyant's Android library (Apache 2.0), Chromaprint's fingerprint method (MIT), AutoEq headphone results (MIT) and Google Sans Flex ([OFL 1.1](ui/fonts/OFL.txt)).

Made by Roba with 😀
