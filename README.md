# Miracast

An Android app for casting your phone to a smart TV.

## Features

- **Mirror screen**: opens your phone's built-in screen cast (Miracast / Smart View / Cast) so you can mirror your whole screen to a TV.
- **Cast media**: finds DLNA TVs on your Wi-Fi and plays a photo, video or song from your phone on the TV, with play, pause and stop controls.
- Short sound feedback for taps, success and errors.

Built with Kotlin and Jetpack Compose.

## How it works

Screen mirroring over Miracast is handled by Android itself, so the app opens the system cast screen instead of implementing the protocol. Media casting uses SSDP to discover TVs, a small HTTP server on the phone to serve the chosen file, and UPnP AVTransport commands to tell the TV what to play.

## Build

1. Install Android Studio and open this folder.
2. Let it sync Gradle (it creates the Gradle wrapper for you).
3. Run the `app` configuration on a phone connected to the same Wi-Fi as your TV.

Requires Android 7.0 (API 24) or newer.

## Limitations

- Keep the app open while casting media, because the phone serves the file to the TV.
- The phone and TV must be on the same Wi-Fi network.
- Not every TV supports DLNA, and TVs differ in which file formats they play.
- This is an early version and has not been tested on a real TV yet.
