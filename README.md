<picture>
  <source media="(prefers-color-scheme: dark)" srcset="site/brand/lockup-on-dark.svg">
  <img src="site/brand/lockup-on-light.svg" alt="Caboose" height="64">
</picture>

**Gets it done. With your AI.** An assistant app for your phone. A [Roundhouse](https://roundhouse.is/) project.

[Website](https://caboose.roundhouse.is/) · [Releases](https://github.com/roundhouse-is/caboose/releases) · [Docs](docs/index.md)

<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="site/brand/demo-chat-dark.webp">
    <img src="site/brand/demo-chat-light.webp" height="470" alt="A chat in Caboose. Asked to plan a weekend, it made a document. Asked to wake someone in time for the market, it gave the alarm to the clock app.">
  </picture>
  <img src="site/brand/demo-live-look.webp" height="470" alt="Live, listening, with the camera on a packet of tea and a Look button.">
  <img src="site/brand/demo-live-answer.webp" height="470" alt="Live, speaking: The packet says four minutes. I started a timer.">
</p>

Ask in a chat, or tap Live and talk. These three are the demos of the [website](https://caboose.roundhouse.is/), drawn after the app.

<p>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="site/assets/img/folder-trip-dark.webp">
    <img src="site/assets/img/folder-trip-light.webp" width="250" alt="A trip folder in Caboose: the next train on top, with its time, the booking number and the code of the ticket to scan.">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="site/assets/img/folder-bills-dark.webp">
    <img src="site/assets/img/folder-bills-light.webp" width="250" alt="The folder Your bills: what to pay next on a large card with Pay, the bills after it, and those that need a look.">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="site/assets/img/folder-shopping-dark.webp">
    <img src="site/assets/img/folder-shopping-light.webp" width="250" alt="The folder Your shopping: orders and when they arrive, and the prices it watches.">
  </picture>
</p>

Folders for a trip, your bills and your shopping. These are real screens with made-up data.

Type or talk, and Caboose does the work:

- keeps a trip, your bills, your shopping, your health papers or a repair in a folder of its own, reads the mail about it, and tells you when it is your turn
- works with your mail, your calendar and the services you connect
- searches the web, reads pages and answers with its sources
- writes documents and makes pictures
- sets alarms and timers, and runs jobs on a timetable
- talks with you in Live, and looks through the camera when you turn it on

The [features page](https://caboose.roundhouse.is/features/) has the full list, with what each one needs and what leaves your phone.

You choose the AI that powers it: [Roundhouse](https://roundhouse.is/), which it works best with, your own computer with Lemonade, Ollama or LM Studio, or a hosted service that speaks the OpenAI API.

Chats, memory and media are stored on the phone. There is no Caboose server: the app talks to your AI server and to the services you connect. By default, it asks before it changes something on the phone or in a connected service, or sends a message. You can turn that off.

## Get it

The Android app is on the [releases page](https://github.com/roundhouse-is/caboose/releases) and needs Android 10 or newer. The iPhone app is a test version for iOS 26.1 or newer. The link to it is on [caboose.roundhouse.is](https://caboose.roundhouse.is/#need).

## Build it

Requires JDK 21 or newer, Android SDK platform 37.1, the Android NDK 28.2.13676358, [rustup](https://rustup.rs) and a device on Android 10 or newer.

```sh
make setup
make android/install
```

The iPhone app is in `ios/` and is built on a Mac. It does not do everything yet that the Android app does, see [docs/design/iphone.md](docs/design/iphone.md). To build it, see [docs/contribution/iphone-app.md](docs/contribution/iphone-app.md).

The first start asks what powers Caboose and helps to connect it. Details are in [docs/usage/build-and-run.md](docs/usage/build-and-run.md).

## Documentation

The docs are an [OKF](https://github.com/GoogleCloudPlatform/knowledge-catalog/blob/main/okf/SPEC.md) bundle in `docs/`, starting at [docs/index.md](docs/index.md).

## Contributing

Read [AGENTS.md](AGENTS.md) and [docs/contribution/working-procedure.md](docs/contribution/working-procedure.md). `make check` must pass before a change is pushed.

## License

Apache License 2.0. See [LICENSE](LICENSE).
