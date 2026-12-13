# Caboose

A mobile agent for Android and iPhone that works with the AI server you choose. It is built to work best with [Roundhouse](https://roundhouse.is/), and it also works with Lemonade, Ollama, LM Studio and hosted services that speak the OpenAI API.

Chat with tools, cards and charts, documents, web search, mail, calendar, MCP servers, pictures and Live voice. By default, Caboose asks before it changes something on the phone, sends a message or spends money.

Chats, memory and media are stored on the phone. There is no Caboose server: the app talks to your AI server and to the services you connect. Prompts are kept small and their start stays the same, so small and local models stay fast.

## Install

Requires JDK 17+, Android SDK 35 and a device on Android 10 or newer.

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
