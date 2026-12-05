<!-- Filled in by .github/scripts/release-notes.mjs --android <tag>. Placeholders: {{VERSION}} {{TAG}} {{REPO}} {{CHANGES}} {{CHECKSUMS}} -->
<p align="center">
  <img src="https://raw.githubusercontent.com/{{REPO}}/{{TAG}}/apps/desktop/build/icon.png" alt="NekoHub icon" width="96" height="96">
</p>

<p align="center">
  <a href="https://github.com/{{REPO}}/releases/tag/{{TAG}}"><img alt="Downloads" src="https://img.shields.io/github/downloads/{{REPO}}/{{TAG}}/total?label=downloads&labelColor=2B1D3F&color=7B3FC4"></a>
  <img alt="Android" src="https://img.shields.io/badge/Android-8.0%2B-7B3FC4?logo=android&logoColor=white&labelColor=2B1D3F">
</p>

## Changelog

{{CHANGES}}

## Download

| Device | App |
|---|---|
| Android 8.0 or newer | [**NekoHub-{{VERSION}}-android.apk**](https://github.com/{{REPO}}/releases/download/{{TAG}}/NekoHub-{{VERSION}}-android.apk) |

> [!IMPORTANT]
> NekoHub isn't on Google Play, so Android asks before installing it. Open the downloaded `.apk`, and when Android says
> it can't install apps from this source, tap **Settings**, turn on **Allow from this source**, then go back and tap
> **Install**. Already have NekoHub? Install this one over it; your library and settings stay.

Looking for the Mac app? It's in the [latest release](https://github.com/{{REPO}}/releases/latest).

<details>
<summary>SHA-256 checksum</summary>

```
{{CHECKSUMS}}
```

Check a download with `shasum -a 256 <file>` (Mac/Linux) or `certutil -hashfile <file> SHA256` (Windows).

</details>
