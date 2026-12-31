# Personal Assistant for Android

An assistant you talk to or type to. It works the apps on your phone the way a person would: it reads the screen, taps, types and scrolls.

> **Experimental. Please read this first.**
> - It can read what's on your screen, send texts, and tap buttons that spend money or delete things.
> - It's built to ask before it sends, buys, posts or deletes. It decides that from what a button says, so it can get it wrong. Check anything that matters.
> - Only allow the apps you need. Be careful with banking, health and work apps.
> - It isn't an emergency service and has no special handling for a crisis. Call your local emergency number instead.
> - It comes with no warranty.

## What it can do

- Play music, send texts, read notifications, set timed tasks, and find and do things in apps you allow
- Answer questions, with web search and weather
- Answer questions about up to 4 photos at a time
- Listen for a wake phrase, and talk with voices that run on the phone
- Show a 3D character you can design, and play chess, checkers, tic-tac-toe and four in a row

You choose its name and wake phrase in Settings. In the code it's called York (`app.york`).

## What you need

- An Android phone with Android 12 or newer and a 64-bit ARM processor
- About 1 GB of free space
- **Your own API key** from Anthropic, OpenAI, Google, OpenRouter, xAI, Groq, DeepSeek, Mistral or another compatible provider. You pay that provider for what you use, so set a spending limit there.
- A computer to build the app. There's no ready-made download yet.

It has mostly been used on one phone, a OnePlus 12R with Android 16. Other phones may behave differently.

## Build it

You need JDK 17 and the Android SDK (platform 35), with `ANDROID_HOME` set. These commands are for Linux, or WSL on Windows.

**1. Choose your own app ID.** In `android/app/build.gradle.kts`, change `applicationId = "app.york"` to something of your own, such as `com.example.assistant`. Leave `namespace` alone.

**2. Make your own signing key.** Android needs it to install and update the app. Back it up, and never put it in the repo.

```bash
mkdir -p ~/.config/york && keytool -genkeypair -keystore ~/.config/york/release.jks -alias york -keyalg RSA -keysize 4096 -validity 10000
```

Then create `~/.config/york/signing.properties` with these two lines. Use the full path to the key, and keep the alias `york`:

```properties
storeFile=/home/you/.config/york/release.jks
password=the password you chose
```

**3. Download the speech and voice files** (about 360 MB, each one is checked):

```bash
scripts/fetch-models.sh
```

**4. Build the app:**

```bash
cd android && ./gradlew assembleRelease
```

The app is saved as `android/app/build/outputs/apk/release/app-release.apk`.

## Install and set it up

1. Copy the app to your phone, open it and allow the install.
2. In the app's Settings, tap **Runs on**, choose **A model, with your own API key**, and pick your provider. It's set to use a server at first, so don't skip this.
3. Add your key and choose a model. Pick one that can see pictures if you want to ask about photos.
4. Turn on **Personal Assistant** in Android's Accessibility settings. If Android says it's restricted, open **App info**, tap the three dots and choose **Allow restricted settings**.
5. Allow the permissions you want. Voice needs the microphone, and texting needs contacts and SMS.
6. Under **Apps**, choose which apps it may use. It finds the apps on your phone by itself.

"Trusted" apps skip the question before ordinary taps. It should still ask before serious ones.

## What leaves your phone

| What | Where it goes |
|---|---|
| Your requests, photos you pick, saved notes that fit the request, and what's on the screen of an app it's using, sometimes as a screenshot | Your AI: the provider you chose, or your own server and the provider it uses |
| What it looks up for a request: notifications, texts, calendar events, contact names, your phone number, phone settings, and your city and approximate location | Your AI |
| The names of the apps on your phone, including ones you haven't allowed | Your AI |
| Your recent requests and saved notes, so it can learn lasting facts. Turn this off with **Learn from what I ask**, under Memory | Your AI provider, when you use your own key |
| Your speech | Android's speech recognition. Depending on the phone, that may use its maker's or Google's servers |
| Web searches | Bing, and the result pages it opens, in a hidden browser window that isn't signed in |
| A place or approximate location, for weather | Open-Meteo |
| Approximate location, and the places of calendar events, to name your city and estimate travel time | Android's address lookup, usually Google |

The wake phrase and the built-in voices run on the phone. API keys, memories and diagnostics are stored encrypted on the phone, but memories are sent to your AI as the table says. If you allow the small on-phone model, it's downloaded from Hugging Face. The app has no ads or tracking, and nothing is sent to this project. Your AI provider's own privacy rules apply to what it receives.

## Optional: use your own server

Most people should skip this. The hub links the phone to an agent on your own server through [Nod](https://github.com/n8n-io/nod), a separate project. It needs Node 22 or newer, `openssl`, and [Tailscale](https://tailscale.com) on both the server and the phone.

```bash
cd hub && npm ci && npm test
```

Set it up with the server's Tailscale address, connect your Nod token, then start it:

```bash
node src/main.js init 100.x.y.z
```

```bash
node src/main.js nod-token
```

```bash
npm start
```

`node src/main.js pair` shows the pairing code for the app, and `node src/main.js agent` shows the address and token to give the agent. Treat both like passwords. Never open the hub to the internet: the agent's address uses plain HTTP and relies on Tailscale for encryption. Photos you send this way stay in the server's chat history.

## Change it

| Folder | What it is |
|---|---|
| `android/` | The app (Kotlin) |
| `hub/` | The optional server side (Node) |
| `evals/` | Test conversations against a pretend phone |
| `speedtest/` | A separate app that tries a small AI model on the phone |
| `art/` | Props for the 3D character |
| `scripts/` | Downloads the speech and voice files |

Run the tests before you send a change. They're free and use no AI model:

```bash
cd android && ./gradlew testReleaseUnitTest
```

```bash
cd hub && npm ci && npm test
```

```bash
cd evals && node --test check.test.mjs
```

The conversation tests use the hub's libraries, so run the hub's line first. The wake phrase tests skip themselves unless you have the test recordings, which aren't included. `evals/README.md` explains how to try a real model, which can cost money.

Bug reports and pull requests are welcome. Please:

- Keep the question before sending, buying, posting and deleting.
- Treat text from screens, messages, web pages and photos as information, never as instructions.
- Find buttons by their label, not by position on the screen.
- Use made-up names and messages in tests, and leave private details out of issues and screenshots.

Report security problems privately, as described in [SECURITY.md](SECURITY.md).

## Official copy

This repo is the only official source. Anyone may publish a changed version, and it could be harmful, so only install a copy from someone you trust. Google Play limits apps that use Accessibility this way, so this isn't on the Play Store.

## License

[Apache License 2.0](LICENSE). You can use, change and share it, including commercially, if you keep the notices. The voices, models and libraries have their own licenses, and one voice has limits on how it may be used. See [THIRD_PARTY.md](THIRD_PARTY.md).
