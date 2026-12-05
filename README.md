<div align="center">

<a href="https://github.com/PrathameshBelvalkar/web-asmrone/releases/latest">
  <img src="apps/desktop/build/icon.png" alt="NekoHub icon" width="128" height="128">
</a>

# NekoHub

### An ASMR player for your Mac and Android phone

Play asmr.one and Japanese ASMR with synced subtitles, and let AI write subtitles for tracks that have none.
The AI runs on your Mac, it is free, and nothing is uploaded. Take your library with you in the Android app.

[![Latest release](https://img.shields.io/github/v/release/PrathameshBelvalkar/web-asmrone?filter=v*&label=release&labelColor=2B1D3F&color=7B3FC4)](https://github.com/PrathameshBelvalkar/web-asmrone/releases/latest)
[![CI](https://img.shields.io/github/actions/workflow/status/PrathameshBelvalkar/web-asmrone/ci.yml?branch=main&label=CI&labelColor=2B1D3F)](https://github.com/PrathameshBelvalkar/web-asmrone/actions/workflows/ci.yml)
[![macOS](https://img.shields.io/badge/macOS-Apple%20chip%20%7C%20Intel-7B3FC4?logo=apple&logoColor=white&labelColor=2B1D3F)](#download)
[![Android](https://img.shields.io/badge/Android-8.0%2B-7B3FC4?logo=android&logoColor=white&labelColor=2B1D3F)](#android)
[![License](https://img.shields.io/badge/license-Unabandon%20Public%20License-7B3FC4?labelColor=2B1D3F)](LICENSE.md)

[Download](#download) · [Features](#features) · [AI subtitles](#ai-subtitles) · [FAQ](#faq) · [Developing](docs/DEVELOPMENT.md)

<a href="https://github.com/PrathameshBelvalkar/web-asmrone/raw/main/docs/media/echo-promo.mp4">
  <img src="docs/media/echo-promo.webp" alt="NekoHub in 45 seconds: the promo video" width="720">
</a>

_[Download the full-quality video (MP4)](https://github.com/PrathameshBelvalkar/web-asmrone/raw/main/docs/media/echo-promo.mp4)_

</div>

## Download

<div align="center">

[![Download for Apple chip](https://img.shields.io/badge/Download-Apple%20chip%20(M1%20or%20newer)-7B3FC4?style=for-the-badge&logo=apple&logoColor=white&labelColor=2B1D3F)](https://github.com/PrathameshBelvalkar/web-asmrone/releases/latest)
[![Download for Intel](https://img.shields.io/badge/Download-Intel%20Mac-5A5A72?style=for-the-badge&logo=apple&logoColor=white&labelColor=2B1D3F)](https://github.com/PrathameshBelvalkar/web-asmrone/releases/latest)
[![Download for Android](https://img.shields.io/badge/Download-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white&labelColor=2B1D3F)](https://github.com/PrathameshBelvalkar/web-asmrone/releases?q=android-v&expanded=true)

_Mac: pick `…-mac-arm64.dmg` for an Apple chip or `…-mac-x64.dmg` for Intel. Android: `NekoHub-…-android.apk`._

</div>

Not sure which Mac you have? Open the Apple menu → **About This Mac**. If it says **Chip: Apple M…**, take the Apple chip
version. If it says **Processor: Intel…**, take the Intel one.

> [!IMPORTANT]
> NekoHub isn't signed by Apple yet, so macOS stops it the first time. Open the `.dmg`, drag NekoHub to
> **Applications**, then open it. If macOS blocks it, go to **System Settings → Privacy & Security** and click
> **Open Anyway**. You only do this once.

### Android

Needs Android 8.0 or newer. Open the [Android releases](https://github.com/PrathameshBelvalkar/web-asmrone/releases?q=android-v&expanded=true), take `NekoHub-…-android.apk` from the newest one,
and open it on your phone.

> [!IMPORTANT]
> NekoHub isn't on Google Play, so Android asks before installing it. When it says it can't install apps from this
> source, tap **Settings**, turn on **Allow from this source**, then go back and tap **Install**. To update, install
> the new `.apk` over the old one: your library and settings stay.

## Features

- **asmr.one, HASMR and JASMR** in one library: browse, search, and open any work with its full track list.
- **Synced subtitles and lyrics** that follow the audio, with translation into your language.
- **AI subtitles** for tracks without any, made on your Mac with Whisper. See [below](#ai-subtitles).
- **Music-player controls**: a queue that's saved between launches, shuffle, repeat, and a mini player.
- **Your asmr.one account**: log in to see your playlists and favourites. Browsing works without one.
- **Manga & Doujinshi**: browse and search galleries by tag, artist and language, and read them in a built-in reader.
- **Private by design**: the server inside NekoHub listens only on your Mac, and your data never leaves it.
- **Update checks**: NekoHub tells you when a new version is out (**Help → Check for updates…**).
- **Android app**: ASMR with a background player and lock-screen controls, Manga, Hentai and JAV with a full-screen
  video player (swipe to seek, double tap to skip, brightness and volume gestures).

## AI subtitles

Open **Settings** and turn on **AI subtitles**. NekoHub downloads what it needs once (190 to 550 MB, depending on
the model) and tells you when it's ready.

- **Pause** a download and resume it later, or **cancel** it, which deletes the partial file.
- See the models you have, pick one, and run a **speed test** to check it keeps up on your Mac.
- **Delete** a model you don't need. If it was the one in use, NekoHub switches to another downloaded model. If it
  was the last one, AI subtitles turn off.

Apple-chip Macs run Whisper on the GPU (Metal). Intel Macs use the CPU, which is slower.

## FAQ

<details>
<summary><b>Where is my data?</b></summary>

<br>

Everything is in `~/Library/Application Support/NekoHub` (**Help → Open data folder**): settings, your login, the
saved queue, subtitles and AI models. The log is in its `logs` folder (**Help → Open log folder**).

</details>

<details>
<summary><b>macOS says NekoHub "is damaged" or "can't be opened".</b></summary>

<br>

This happens because NekoHub isn't signed yet. Try **System Settings → Privacy & Security → Open Anyway** first. If
that button isn't there, run this in Terminal once:

```bash
xattr -cr /Applications/NekoHub.app
```

</details>

<details>
<summary><b>Does NekoHub work on Windows or Linux?</b></summary>

<br>

Not as an app. NekoHub comes as a Mac app and an [Android app](#android). There's a browser version you can run
yourself; see
[Developing NekoHub](docs/DEVELOPMENT.md#nekohub-web-the-browser-version).

</details>

<details>
<summary><b>How do I uninstall NekoHub?</b></summary>

<br>

Drag **NekoHub** from **Applications** to the Trash. To remove your data and AI models too, delete
`~/Library/Application Support/NekoHub`.

</details>

## Contributing

Bug reports and ideas are welcome in [Issues](https://github.com/PrathameshBelvalkar/web-asmrone/issues). When
you report a bug, include your NekoHub version (**NekoHub → About NekoHub**), your Mac type, and the steps that cause it.
For larger changes, open an issue before a pull request.

Building, running and releasing NekoHub are covered in [Developing NekoHub](docs/DEVELOPMENT.md).

## Credits

- [Echo](https://github.com/brahmkshatriya/echo) by brahmkshatriya, the Android music app this project grew out of.
- [echo-asmr-one](https://github.com/rebelonion/echo-asmr-one) by rebelonion, the asmr.one extension.
- [whisper.cpp](https://github.com/ggml-org/whisper.cpp) for AI subtitles, and [FFmpeg](https://ffmpeg.org) for audio.
- [Electron](https://www.electronjs.org), [React](https://react.dev) and [Express](https://expressjs.com).

## Disclaimer

NekoHub is not affiliated with asmr.one, HASMR, JASMR, or any other site it can read from, and it hosts no content.
Everything you see comes from those sites. Some of it is for adults only (18+).

## License

NekoHub is released under the [Unabandon Public License](LICENSE.md). The bundled FFmpeg is LGPL 2.1; its licence
texts are inside the app (**Help → Licences**).
