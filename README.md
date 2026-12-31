<img src="docs/logo.svg" alt="Celia Agent logo" width="112">

# Celia Agent

Coding agents on your Android phone: chat, code editor, Git and a Linux terminal in one app.

- One-line message box that grows as you type
- Context, permissions and effort beside the model name
- Full-width messages, quick motion, and Jasmine, Rose, Sea and Amber colors

[Download](https://github.com/Esl4mali/celia-agent/releases)

## Build

JDK 21, Android SDK 37, NDK 27.1.12297006 and Go 1.26.5 or newer.

```bash
git submodule update --init --depth 1 termux-am termux-terminal-emulator
./gradlew :app:assembleDebug
```

## License

[GPL-3.0](LICENSE). Copyright and third-party notices are in [NOTICE](NOTICE).
