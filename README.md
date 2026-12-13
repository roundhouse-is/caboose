<picture>
  <source media="(prefers-color-scheme: dark)" srcset="site/brand/lockup-on-dark.svg">
  <img src="site/brand/lockup-on-light.svg" alt="Caboose" height="64">
</picture>

**Gets it done. With your AI.** An assistant app for your phone. A [Roundhouse](https://roundhouse.is/) project.

[Website](https://caboose.roundhouse.is/) · [Releases](https://github.com/roundhouse-is/caboose/releases) · [Docs](docs/index.md)

<p>
  <img src="site/brand/screen-chat.webp" width="270" alt="A chat in Caboose. Asked to plan a weekend, it made a document. Asked to wake someone in time for the market, it gave the alarm to the clock app.">
  <img src="site/brand/screen-document.webp" width="270" alt="The document Caboose made: a weekend plan with times for each day and a packing list.">
</p>

Type or talk, and Caboose does the work:

- writes documents and makes pictures
- works with your mail, your calendar and the services you connect
- searches the web and answers with its sources
- sets alarms and timers, and runs jobs on a timetable
- talks with you in Live, and looks through the camera when you turn it on

You choose the AI that powers it: [Roundhouse](https://roundhouse.is/), which it works best with, your own computer with Lemonade, Ollama or LM Studio, or a hosted service that speaks the OpenAI API.

Chats, memory and media are stored on the phone. There is no Caboose server: the app talks to your AI server and to the services you connect. By default, it asks before it changes something on the phone or in a connected service, or sends a message. You can turn that off.

## Get it

The Android app is on the [releases page](https://github.com/roundhouse-is/caboose/releases) and needs Android 10 or newer. The iPhone app is a test version for iOS 26.1 or newer. The link to it is on [caboose.roundhouse.is](https://caboose.roundhouse.is/#need).

## Build it

Requires JDK 17+, Android SDK platform 37.1 and a device on Android 10 or newer.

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
