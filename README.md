<div align="center">

# Prism (Custom Fork)

**Your music, refracted — enhanced with Liquid Glass, AI Lyrics Analysis, and Studio Audio Tools.**<br>
An independent Android YouTube Music client forked from [Yigder/Prism](https://github.com/Yigder/Prism), licensed under **GPL-3.0-or-later**.

![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3ddc84?logo=android&logoColor=white)
[![License: GPL-3.0-or-later](https://img.shields.io/badge/license-GPL--3.0--or--later-blue)](LICENSE)
[![Upstream: Yigder/Prism](https://img.shields.io/badge/upstream-Yigder%2FPrism-7c4dff)](https://github.com/Yigder/Prism)

</div>

> [!NOTE]
> This project is a community fork of **[Yigder/Prism](https://github.com/Yigder/Prism)**. It is an independent, unofficial app and is not affiliated with, endorsed by, or connected to Google, YouTube, or YouTube Music.

## What's New in This Fork

In addition to everything in upstream Prism (word-by-word lyrics, offline downloads, Sing vocal removal, Replay & Rewind, DJ mode, Listen Together), this fork adds:

### AI-Powered Lyrics, Translation & Comments (BYOK)
- **AI Deep Lyrics Analysis (`AI 가사 해석`)**: Unified section-driven Cubic Bezier emotion arc synced to real playback timestamps, live-following section cards (`따라가기`), one-tap timestamp jumps, separated pronunciation (`readingNative` / `readingKo`) + nuance cards, and shareable PNG image cards.
- **AI Lyrics & Title Translation**: Bring-your-own-key support for **Google Gemini** and **OpenAI-compatible** endpoints (API keys are encrypted at rest via Android Keystore AES-256-GCM), smart batched list/title translation with Japanese kanji locale rendering (`ja` Han unification fix), and one-tap literary refinement.
- **YouTube Embedded Captions**: Automatically imports official video subtitles with timestamps as synced karaoke lyrics and translates them seamlessly.
- **YouTube Comments, Batch Translate & AI Summary**: Browse song/MV comments with Top/Newest sorting, one-tap translate-all, and AI summaries of top-liked reactions.

### Visual Craft & Liquid Glass UI
- **Liquid Glass Design System**: Frosted translucent surfaces, concentric corner radii (`AppCorners`), floating navigation bar, card-style mini player, and readable high-opacity reading sheets.
- **60 Automatic Mood Effects**: AI + multilingual keyword-matched dynamic mood backdrops (rain, cherry blossom, aurora, neon city, ocean, starry night, etc.) with soft central readability attenuation and automatic pause when reading modals open.
- **Dual App Identity**: Switch app name and launcher icon between **Prism** and **YT Music**, with crisp official-style notification icons.

### Audio, Playback, Charts & Network Enhancements
- **5ms Lookahead True-Peak Limiter Loudness Normalization**: Smoothly normalizes quiet and loud tracks without clipping distortion, accurately handling YouTube loudness metadata.
- **Subwoofer Bass Haptics**: Real-time low-frequency audio haptic feedback with automatic Bluetooth A2DP/BLE audio latency compensation.
- **DRC Bypass (`DRC 해제`)**: Optionally deprioritizes dynamic-range-compressed (`drc=1`) streams in favor of full-dynamic audio tracks.
- **SponsorBlock Integration**: Automatically skips non-music segments (intros, outros, sponsor reads, intermissions) in music videos.
- **Apple Music Charts with Scored YTM Matching**: Browse real-time Apple Music country charts with scored YouTube Music candidate matching (prioritizing official/Topic tracks and filtering out covers/karaoke/live variants).
- **Built-in Browse/Search Proxy**: Configure a custom HTTP/SOCKS proxy exclusively for YouTube Music browsing and search while keeping audio streaming direct, complete with a built-in connection test.

## Privacy & Security

- No analytics, ads, or third-party telemetry servers.
- Listening history, playlists, settings, and caches stay on your device.
- Optional AI features communicate directly with the user-configured provider (Gemini / OpenAI-compatible). Your API key is stored locally and encrypted with **Android Keystore (AES-256-GCM)**.

## Upstream Credits & License

This fork is built upon **[Yigder/Prism](https://github.com/Yigder/Prism)** and inherits its open-source dependencies and credits (including NewPipe Extractor, Haze, Coil, Media3 ExoPlayer, AutoEq, LRCLIB, Better Lyrics, and more — full list in *Settings → Backup & about → Open-source licenses*).

Copyright (C) 2026 Yigder and fork contributors.

This program is free software: you can redistribute it and/or modify it under the terms of the **[GNU General Public License v3.0 or later](LICENSE)** as published by the Free Software Foundation. It is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY.
