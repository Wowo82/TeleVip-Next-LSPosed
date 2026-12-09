# TeleVip Next

<p>
  <img src="https://img.shields.io/badge/Platform-Android%208.1%2B-green" alt="Android 8.1+">
  <img src="https://img.shields.io/badge/Framework-LSPosed%20%2F%20Modern%20Xposed-blue" alt="LSPosed / Modern Xposed">
  <img src="https://img.shields.io/badge/Package-com.magiii.televipnext-blueviolet" alt="Package">
  <img src="https://img.shields.io/badge/License-GPL--3.0-orange" alt="GPL-3.0">
</p>

Take full control of Telegram — more privacy, fewer limits. Free and open-source.

---

## ✨ Features

### 🔒 Privacy & Ghost Mode
- **Hide "Seen" Status** independently for Private Chats and Channels/Groups
- **Mark Read After Send**
- **Hide "Typing..." Indicator**
- **Hide Story View Status**
- **Hide Phone Number** (`Off` / `Hide` / `Spoiler`) in Settings & Profile UI
- **Hide Online Status** (stay offline while showing real server Last Seen on profiles)

### 💬 Messages & Chats
- **Message Filters & Shadow Ban** — filter by keywords, regex, or message types (`Compact` / `Blur` / `Hide` modes), shadow-ban senders or forwarded sources, per-chat whitelists, and JSON import/export
- **Third-Party Translator Provider** — translate messages (including Telegram 13.4+ rich channel messages) via Google, Bing, Yandex, DeepL, or OpenAI-compatible APIs with whole-chat translate unlock and automatic fallback
- **Show Deleted Messages & Centralized Vault** — independent per-account vault unifying deleted messages, edit history, and optional deleted media snapshots with remote wipe guard, customizable deleted badges (trash icon, label, deletion time, 5 color presets), bubble highlighting, in-chat Deletion Info & Jump-to-Message, ignore-own / ignore-bots / per-chat exclusions, chat shortcut, automatic cleanup, and `.zip` / `.json` Vault Backup & Restore (with account protection)
- **Show Message ID** alongside timestamps (auto-hides temporary negative IDs while sending)
- **Save Message Edit History** locally in the unified Vault with in-menu diff & history viewer
- **Auto-Reveal Spoilers** — view spoiler-masked messages, captions, photos, videos, and notifications like normal messages while preserving compose previews, Hide Phone spoilers, View-Once/Stars media, and 18+ sensitive content filters
- **Local Unlimited Pinned Chats** with automatic top-N cloud sync

### ⚡ Connections & Speed
- **Download Speed Boost** (`Off` / `Fast` / `Ultra`)
- **Upload Speed Boost**
- **MTProto Proxy Scraper** — one-tap proxy fetching from `@ProxyMTProto` or custom channel sources, configurable fetch modes/limits, and dead proxy cleanup
  *(Features already natively built into your client are automatically shown disabled; double-tap them in TeleVip Next settings to jump directly to the client's native option, or unlock them under **Credits → Experimental**)*

### 📸 Media & Stories
- **Disable Stories**
- **Show Media File Size** across photos, videos, albums, self-destruct media, documents, voice, and optional stickers
- **Save Secret / Self-Destructing Media**
- **Prevent Media Deletion**
- **Save Protected Stories** to gallery
- **Save Voice Messages** (Voice-to-Music saving)

### 🎨 UI & Customization
- **Interface Styles & Seasonal Christmas Atmosphere** — switch between `Clean`, `Liquid Glass`, and `Neon Aurora`, plus seasonal Christmas visuals (Santa-hat Ghost, 2-layer snowfall, twinkling fairy lights & holiday charms with `Auto` / `On` / `Off` control)
- **Pull-to-Search** — pull down anywhere in TeleVip Next Settings for instant cross-tab search
- **Hide Pinned Messages** banner
- **Per-Slot Bottom Bar Tabs** (customize or hide Contacts, Calls/Settings, News Feed, and Profile tabs)
- **Mutual Contact Badge** across chats, contacts, and profiles
- **Hide New Chat Button (+)**
- **Hide Sponsored Ads**
- **Disable Pull Up to Next Channel**, **Disable Channel Swipe Back** & **Disable Profile Swipe Back**
- **Hide Proxy Sponsor** channel
- **Always Show Proxy** button (`Off` / `In Menu` / `Top Bar`)
- **Always Show Downloads** button in main toolbar
- **Show Time Seconds** in chat & profile timestamps
- **Show ID & DC in Profile** (with estimated account creation / chat join date, synced with built-in client options to prevent duplicates)
- **Disable Number Rounding** (`5.3K` → `5300`)
- **Custom Calendar** (Gregorian / Hijri / Jalali)
- **Liquid Glass Studio** (Android 13+, Telegram 13.2.2+): 4 modes (Default / On / Off / Disable Blur), presets (`iOS 26`, `Crystal`, `Subtle`), live sliders for tint opacity, translucent message bubble opacity, refraction intensity, edge lens thickness, refractive index, chromatic dispersion, and surface expansion
- **In-App Language Picker & RTL Support** — 42 languages (`Auto`, English, Bahasa Indonesia, Русский, Tiếng Việt, العربية, فارسی, עברית, اردو, Español, Français, Deutsch, Italiano, Português, Türkçe, Українська, 日本語, 한국어, 中文, ไทย, हिन्दी, and more)

### 🛠️ Other Features
- **Settings Backup & Restore** — export and import full module settings as `.json` file or clipboard with `Merge` or `Reset & Apply` modes
- **Direct Bug Reporting & Diagnostics** — one-tap diagnostic report composer in **Credits → Report Bug** sending directly to `@televipnext_bot` with automatic privacy-safe diagnostic logs and client detection
- **Remove Content Saving Restrictions** (allows saving & forwarding protected content, including in Forum topics and MonoForum)
- **Copy Attribution** (toggle where copied messages came from)
- **Local Telegram Premium** unlock
- **Hide App Update Prompts** (including Telegram Beta & newer Telegram builds)
- **Disable App Logging** (stops Telegram from writing unnecessary debug & network log files)
- **Fix TL Scheme Parse Errors**

---

## 📱 Supported Clients (21)

### Official Telegram (3)

| Client | Package | Tested |
|---|---|---|
| **Telegram** | `org.telegram.messenger` | Up to `v13.4.5` |
| **Telegram** `Web` | `org.telegram.messenger.web` | Up to `v13.4.6` |
| **Telegram** `Beta` | `org.telegram.messenger.beta` | Up to `v13.4.5` |

### Third-Party Clients (18)

| Client | Package | Tested |
|---|---|---|
| **Cherrygram** | `uz.unnarsx.cherrygram` | Up to `v13.2.2` |
| **entinyGram** | `ua.entaytion.entinygram` | Up to `v13.4.0` |
| **exteraGram** | `com.exteragram.messenger` | Up to `v13.2.2` |
| **Forkgram** | `org.forkgram.messenger` | Up to `v13.2.3.0` |
| **Forkgram** `Beta` | `org.forkclient.messenger.beta` | Up to `v13.4.7.0` |
| **Forkgram Classic** | `org.forkgram.classic` | Up to `v13.3.1.0` |
| **iMe** | `com.iMe.android` | Up to `v13.2.2` |
| **iMe** `Web` | `com.iMe.android.web` | Up to `v13.2.2` |
| **Mercurygram** | `it.belloworld.mercurygram` | Up to `v13.4.3.0.2` |
| **Momogram** | `momo.gram` | Up to `v13.2.2-2` |
| **Nagram** | `xyz.nextalone.nagram` | Up to `v13.2.2` |
| **Nagram X Fork** | `fork.risin42.nagramx` | Up to `v13.2.2` |
| **Nekogram** | `tw.nekomimi.nekogram` | Up to `v13.4.4` |
| **Nicegram** | `app.nicegram` | Up to `v1.66.1` |
| **Plus Messenger** | `org.telegram.plus` | Up to `v13.4.3.0` |
| **Telegraph** | `ir.ilmili.telegraph` | Up to `v13.2.2.2` |
| **Turrit** | `org.telegram.group` | Up to `v1.9.0.5.0` |
| **XPlus** | `com.xplus.messenger` | Up to `v13.3.2` |

> Note: TeleVip Next automatically adapts to obfuscated and updated Telegram builds — keeping all 21 official and third-party clients working smoothly across updates.

---

## 📦 Installation

1. Install **LSPosed / Vector** (Xposed framework).
2. Install **TeleVip Next** (`com.magiii.televipnext`).
   - *If you previously used legacy `com.my.televip`, uninstall it first to avoid duplicate hooks.*
3. Open **LSPosed Manager** → **Modules** → enable **TeleVip Next**.
4. Select your Telegram client(s) in the module scope and force-stop/relaunch Telegram.
5. Open Telegram **Settings** to access **TeleVip Next** settings.

---

## 📢 Community & Updates

- Telegram Channel: https://t.me/televipnext
- Bug Report Bot: https://t.me/televipnext_bot
- Source Code: https://github.com/doandat943/TeleVip-Next-LSPosed

---

## ⚠️ Disclaimer

This module is provided for educational purposes only. Modifying client behavior may violate Telegram's Terms of Service. Use at your own risk.

---

## 📄 License

Licensed under the **GNU General Public License v3.0 (GPLv3)**. See [LICENSE](./LICENSE).

## 🙏 Credits

- Built upon [TeleVip-LSPosed](https://github.com/mustafa1dev/TeleVip-LSPosed) by [**@mustafa1dev**](https://github.com/mustafa1dev).
- Developed & maintained by [**@doandat943**](https://github.com/doandat943).
- **Contributors & Translations:**
  - [**しらたま (@imshiratama)**](https://github.com/imshiratama) — Contributor (PR [#4](https://github.com/doandat943/TeleVip-Next-LSPosed/pull/4))
  - [**@riolove1**](https://github.com/riolove1) — Japanese (`日本語`) localization
  - [**@ronaldiputra09**](https://github.com/ronaldiputra09) — Indonesian (`Bahasa Indonesia`) localization
- **Special Thanks:**
  - **小囡囡** — Ideas
  - **CarlosR7** — Tester
  - **Crowdboy Web** — Helper
