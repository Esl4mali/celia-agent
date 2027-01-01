<div align="center">

<img src="docs/logo.svg" alt="Celia Agent logo" width="104">

# Celia Agent

*Coding agents on your Android phone and PC: chat, code editor, Git, and a built-in Linux terminal in one unified workspace.*

[![Website](https://img.shields.io/badge/Website-Celia%20Agent-0B4F3C?style=flat-square)](https://esl4mali.github.io/celia-agent/)
[![Download APK](https://img.shields.io/github/v/release/Esl4mali/celia-agent?style=flat-square&label=Android%20APK)](https://github.com/Esl4mali/celia-agent/releases)
[![PC Version](https://img.shields.io/badge/PC%20(Mac%20%2F%20Win%20%2F%20Linux)-Celia%20Agent%20PC-2563EB?style=flat-square)](https://github.com/Esl4mali/celia-agent-pc)
[![License](https://img.shields.io/badge/License-GPLv3-blue?style=flat-square)](LICENSE)

</div>

---

## Preview

| Android App | PC Browser IDE |
| :---: | :---: |
| ![Celia Agent Android](docs/screenshots/celia-android-showcase.jpg) | ![Celia Agent PC](docs/screenshots/celia-pc-showcase.jpg) |

## Highlights & Celia Additions

- **Multi-agent workspace**: Run Antigravity (AGY), Claude Code, Codex, OpenCode, DeepSeek, and Local LLMs in one app.
- **Claude Code motion & calm steps**: Single-line pulsing star (`· ✢ * ✶ ✻ ✽`) with smooth shimmer — raw tool calls stay folded until you tap to expand.
- **Dynamic vendor model cards & crisp agent taglines**: Every model shows its official vendor positioning (automatically adapting to new versions) alongside concise, smart agent descriptions.
- **Collapsible My Agents & fluid transitions**: Fold `My Agents` just like project folders with smooth spring animations across the drawer, pickers, and lists.
- **Smart task-aware memory & token budgets**: Global memory stays light for simple preferences, while each project automatically loads its own dedicated memory to save context tokens.
- **Live ecosystem**: Browse and install trending skills, MCP servers, and plugins directly from GitHub.
- **Desktop companion ([Celia Agent for PC](https://github.com/Esl4mali/celia-agent-pc))**: Run `celia` from your Mac, Windows, or Linux terminal to open the desktop browser workspace and sync live via **Connect Phone**.

## Download

- **Android (arm64 APK)**: [Latest Release (v1.0.0)](https://github.com/Esl4mali/celia-agent/releases)
- **macOS / Linux (Browser)**:
  ```sh
  curl -fsSL https://raw.githubusercontent.com/Esl4mali/celia-agent-pc/master/install-web.sh | sh
  ```
- **Windows (PowerShell)**:
  ```powershell
  irm https://raw.githubusercontent.com/Esl4mali/celia-agent-pc/master/install-web.ps1 | iex
  ```

## Build from Source

Requires JDK 21, Android SDK 37, NDK 27.1.12297006, and Go 1.26.5+.

```bash
git submodule update --init --depth 1 termux-am termux-terminal-emulator
./gradlew :app:assembleDebug
```

## Privacy

This repository contains **no personal accounts, tokens, API keys, or user settings**. All credentials and conversations remain local on your device.

## License

[GPL-3.0](LICENSE). Forked from [AntiGem](https://github.com/antigem/antigem). Copyright and third-party notices are in [NOTICE](NOTICE).
