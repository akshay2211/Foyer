<p align="center">
  <img src="marketing/out/play/feature-graphic.png" width="100%" alt="foyer — a quiet home for your phone. A text-first launcher with a fully on-device AI assistant, shown on a phone with a thin clock and a plain text app list."/>
</p>

<p align="center">
  a quiet, text-first Android launcher with a fully on-device AI assistant.<br/>
  <a href="https://foyerlauncher.com">foyerlauncher.com</a>
</p>
<p align="center">
  <a href="https://play.google.com/store/apps/details?id=com.foyerlauncher.foyer"><img src="https://img.shields.io/badge/Google%20Play-get%20it%20now-414141?logo=google-play&logoColor=white" alt="Get it on Google Play"/></a>
  <a href="https://github.com/akshay2211/Foyer/actions/workflows/ci.yml"><img src="https://github.com/akshay2211/Foyer/actions/workflows/ci.yml/badge.svg" alt="CI status"/></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-blue.svg" alt="License: GPL-3.0"/></a>
  <a href="#building"><img src="https://img.shields.io/badge/min%20sdk-24-success.svg" alt="Min SDK 24"/></a>
</p>

Foyer is a minimal home screen in the spirit of Niagara Launcher and
Minimalist Phone — plain-text app list, no icon grid, no widgets, no noise —
plus the thing neither has: a natural-language assistant that runs **entirely
on your phone**. Type or say "turn on wifi and open spotify" and it happens.
Nothing is sent to a server, no account exists, and airplane mode changes
nothing.

## Features

<table>
  <tr>
    <td width="50%" align="center">
      <a href="marketing/out/play/01-home.png"><img src="marketing/out/play/01-home.png" alt="Home screen: a thin clock, today's screen time, and a plain-text list of favourite apps"/></a>
      <br/><b>Text-first home</b><br/>
      <sub>A thin clock, up to 10 favourites and two corner shortcuts — no icon grid, no widgets, no noise.</sub>
    </td>
    <td width="50%" align="center">
      <a href="marketing/out/play/02-say.png"><img src="marketing/out/play/02-say.png" alt="The assistant: you type 'turn on wifi and open spotify' and Foyer runs both steps"/></a>
      <br/><b>On-device assistant</b><br/>
      <sub>Voice or typed — "turn on wifi and open spotify" just happens. Obvious commands resolve instantly in deterministic code; the rest goes to a local LLM. Nothing ever leaves the phone.</sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <a href="marketing/out/play/03-drawer.png"><img src="marketing/out/play/03-drawer.png" alt="App drawer: text search matching 'in' with an a-to-z fast-scroll rail"/></a>
      <br/><b>Search, not scroll</b><br/>
      <sub>The full app list is one swipe away — fuzzy search, user-taught aliases, and a configurable A-to-Z fast-scroll rail.</sub>
    </td>
    <td align="center">
      <a href="marketing/out/play/04-edit.png"><img src="marketing/out/play/04-edit.png" alt="Home edit mode: the clock and favourites blocks on a dotted grid with resize handles and grid-size chips"/></a>
      <br/><b>Arranged your way</b><br/>
      <sub>Long-press for Pixel-style edit mode — move and resize the clock and favourites on a grid, in three densities.</sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <a href="marketing/out/play/05-wallpaper.png"><img src="marketing/out/play/05-wallpaper.png" alt="Theme from wallpaper: a photo, the switch turned on, and the two colours pulled from it"/></a>
      <br/><b>Themed from your photos</b><br/>
      <sub>Add a wallpaper picked privately — no storage permission — and optionally let Foyer theme itself from that photo's own colours.</sub>
    </td>
    <td align="center">
      <a href="marketing/out/play/06-clocks.png"><img src="marketing/out/play/06-clocks.png" alt="The four clock styles: digital, bold, rotating dial, and plain hands"/></a>
      <br/><b>Four clocks</b><br/>
      <sub>Digital, bold, a rotating dial, or plain hands — all previewed live as you choose.</sub>
    </td>
  </tr>
  <tr>
    <td align="center">
      <a href="marketing/out/play/07-appearance.png"><img src="marketing/out/play/07-appearance.png" alt="Appearance settings: accent swatches, three fonts, and background tones"/></a>
      <br/><b>Make it yours</b><br/>
      <sub>Accent swatches, three fonts, and curated background tones.</sub>
    </td>
    <td align="center">
      <a href="marketing/out/play/08-light.png"><img src="marketing/out/play/08-light.png" alt="The same home screen in the full light theme"/></a>
      <br/><b>Light or dark</b><br/>
      <sub>The whole launcher in a full light theme, or quiet dark.</sub>
    </td>
  </tr>
</table>

<p align="center"><sub>The app UI above is rebuilt in HTML from the same design tokens, not screenshotted — the <a href="https://foyerlauncher.com">live demo</a> runs it for real.</sub></p>

### And the parts a screenshot can't show

- **Bring your own model** — Foyer ships no model weights. Paste a direct
  link to any MediaPipe `.task` model (one-tap suggestions included for
  Qwen 2.5 and Gemma 3) and it downloads, self-tests, and runs locally.
- **An assistant that converses** — multi-turn follow-ups, disambiguation
  ("did you mean…?"), and app inventory answers straight from the local
  index.
- **Mindful usage** — screen time and unlock counts under the clock, per-app
  daily limits with a conscious 5-minute bypass, mark-as-distracting,
  focus mode with a countdown, and a usage summary screen.
- **Stays out of your way** — app hiding, work/private profile support,
  swipe and double-tap gestures, and backup/restore to a JSON file you own.

## Install

Foyer is live on Google Play:
**[Get it on Google Play](https://play.google.com/store/apps/details?id=com.foyerlauncher.foyer)**.
Prefer to sideload? Every [GitHub release](https://github.com/akshay2211/Foyer/releases)
carries the same signed APK. Building from source is covered under
[Building](#building) below.

---

## Privacy

Everything stays on the phone. No network calls except the model download
you explicitly start. No analytics, no accounts, no notification access.
The only permissions requested are explained at the point of use
(microphone for voice, usage access for screen-time features, notifications
for the limit-reached nudge).

## Architecture

Single-activity Jetpack Compose (foundation-only home; Material 3
Expressive settings themed from the app palette), plain
snapshot-state holders persisted to SharedPreferences, and a two-tier AI
pipeline — a deterministic router first, the model as semantic fallback:

```
com.foyerlauncher.foyer/
├── MainActivity                     # manifest components
├── ui/      screens, components, theme
├── data/    LauncherStore, Apps, UsageTracker
└── ai/      router/  (deterministic: FastRouter, CommandRouter, AppIndex…)
             engine/  (Assistant, LlmEngine via MediaPipe, ModelDownloader)
```

The choices (including why there is no ViewModel/Hilt/Room layer) are
deliberate and documented in [docs/DESIGN_GUIDE.md](docs/DESIGN_GUIDE.md).

## Building

Requirements: JDK 17+, Android Studio (current stable). Min SDK 24,
target SDK 36, Kotlin 2.2, AGP 9.2.

```sh
./gradlew assembleDebug          # build
./gradlew testDebugUnitTest      # unit tests
./gradlew lintDebug              # android lint
```

To try the assistant you'll need a MediaPipe `.task` model — enable
"on-device ai" in settings and tap one of the suggestions (the Qwen models
download without any account).

## Contributing

Contributions are welcome — see [CONTRIBUTING.md](CONTRIBUTING.md) for the
ground rules (DCO sign-off required) and
[docs/DESIGN_GUIDE.md](docs/DESIGN_GUIDE.md) for the design principles that
pull requests are reviewed against.

## Security

Found a vulnerability? Please don't open a public issue — see
[SECURITY.md](SECURITY.md) for how to report it privately.

## License

[GPL-3.0](LICENSE) © Akshay Sharma
