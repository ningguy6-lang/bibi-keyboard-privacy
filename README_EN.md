<div align="center">

<img src="images/icon_new.svg" width="128" height="128" alt="Logo">

# BiBi Keyboard Privacy

An independently maintained Android voice keyboard based on [BiBi Keyboard v4.7.0 by BryceWG](https://github.com/BryceWG/BiBi-Keyboard/tree/e8ba6247aed66ce91fcda9bf6c8ff8129232c023). This edition removes analytics and automatic input-field context reads and adds password-encrypted backups. The original author and third-party attributions are listed in [NOTICE](NOTICE).

English | [简体中文](README.md)

[Features](#-features) • [UI Showcase](#-ui-showcase) • [Quick Start](#-quick-start)

</div>

## 📱 UI Showcase

<div align="center">
<img src="images/readme-showcase-en.png" width="100%" alt="BiBi Keyboard onboarding, voice keyboard, and smart settings">
</div>

<table>
<tr>
<td width="33%" align="center"><b>Easy Setup</b><br/><sub>Step-by-step guidance for IME and permission setup</sub></td>
<td width="34%" align="center"><b>Voice-first Typing</b><br/><sub>Open the keyboard and hold the microphone to speak</sub></td>
<td width="33%" align="center"><b>Smart Enhancements</b><br/><sub>Manage recognition, AI polish, and history</sub></td>
</tr>
</table>

## ✨ Features

<table>
<tr>
<td width="50%">

### 🎤 Voice Recognition

- **Press & Hold Recording** - Simple and intuitive recording
- **Smart Auto-Stop** - Automatically stops recording on silence
- **API Recognition** - Uses the API you configure by default and sends audio to the selected recognition provider
- **Multi-Engine Support** - 18 ASR vendors (12 cloud + 6 local)
- **Local ASR Models** - SenseVoice / FunASR Nano / Qwen3-ASR / Parakeet / FireRedASR / X-ASR for offline use
- **Local Backup Engine** - Use a configured offline model when network recognition fails
- **AI Text Polish** - Optional cloud polish uses the current transcription and selected prompt

</td>
<td width="50%">

### 🟣 Floating Ball Input ⭐

- **Accessibility Input** - Insert recognized text into supported fields on Android 13 and later
- **Hold to Record** - Press and hold to record, release to stop
- **Seamless Integration** - Maintain your original typing habits
- **Visual Feedback** - Recording/processing status at a glance

</td>
</tr>
<tr>
<td width="50%">

### 📝 Smart Input

- **Text Editing Panel** - Shortcuts for cursor movement, selection and editing
- **Custom Keyboard Layout** - Freely rearrange key pools and panels
- **Clipboard Sync** - Confirm to encrypt the current text with your file password and send it to your own HTTPS WebDAV server. Preview downloaded text before copying it.
- **IME Bridge** - Record and insert text through a compatible LSPosed/LSPatch module
- **Fcitx5/Trime Integration** - Invoke BiBi recognition from modified Fcitx5-Android/Trime
- **External Speech Input Interface** - Supports Android SpeechRecognizer, with a signature permission for the dedicated AIDL interface

</td>
<td width="50%">

### 🎨 User Experience

- **Material3 / Miuix** - Modern settings UI with Monet and Miuix styles
- **Multi-language Support** - Simplified Chinese, Traditional Chinese, English, Japanese, and Arabic
- **Keyboard Height Adjustment** - Three height levels to choose from
- **Auto Enter After ASR** - Optionally send automatically after recognition in chat apps
- **Device backup** - Move settings, provider profiles, prompts, saved dictation and recordings, clipboard history and installed offline models using a local encrypted file or your own HTTPS WebDAV server. Including provider API keys is optional and off by default. Restore on another Android device with the same file password. Android’s ZipOutputStream writes the archive directly into a Google Tink AES-256-GCM stream. The platform derives a 32-byte key from the file password and a random salt with 600,000 PBKDF2-HMAC-SHA256 iterations. Manual clipboard uploads are also encrypted with Tink. Appearance, keyboard layouts and diagnostic logs can also be exported as individual password-encrypted files. Open layouts in the layout editor and view logs under Backup and restore.
- **Vibration Feedback** - Microphone / keyboard button vibration

</td>
</tr>
</table>

## 🚀 Quick Start

### 📋 System Requirements

- Android 8.0 (API 26) or higher
- Microphone permission (for voice recognition)
- Overlay permission (optional, for floating ball feature)
- Accessibility permission (optional, for automatic text insertion)
- LSPosed / LSPatch (optional, for integration with any third-party IMEs)

### 📥 Installation Steps

1. **Download & Install**
   - Use an APK built from this source tree
   - Install on your Android device

2. **Enable Input Method**

   ```
   Settings → System → Language & Input → Virtual Keyboard → Manage Keyboards → Enable "BiBi Keyboard"
   ```

3. **Configure ASR Service**
   - Open BiBi Keyboard settings
   - Select ASR vendor
   - Enter your API key

4. **Start Using**
   - Switch to BiBi Keyboard in any input field
   - Long press the microphone button to start voice input

### Build locally

Install JDK 21 and Android SDK Platform 37, then run `./gradlew :app:testDebugUnitTest :app:assembleDebug`. The debug APK is written to `app/build/outputs/apk/debug/`.

### 🎨 Tech Stack

```
Kotlin plugins 2.4.21
Android SDK (Compile SDK 37, Target SDK 36, Min SDK 26)
Jetpack Compose + Material Design 3 / Miuix
Coroutines (async processing)
OkHttp 5.5.0 (network requests)
SharedPreferences (data storage)
sherpa-onnx (local ASR models)
```

## 📄 License

This project is licensed under the **Apache 2.0 License**, see the [LICENSE](LICENSE) file for details.

```
Apache 2.0 License - Free to use, modify, distribute, must retain copyright notice
```

## 🙏 Acknowledgments

Thanks to the following open-source projects for their technical support:

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) - Provides technical support for local ASR models, making offline voice recognition possible
- [TEN-VAD](https://github.com/TEN-framework/ten-vad) - Provides the current VAD model support
- [Phosphor](https://github.com/phosphor-icons/homepage) - Provides almost all icons used in the software
- [miuix](https://github.com/compose-miuix-ui/miuix) - Provides Miuix-style Compose UI components, icons, and preference components
- [WaveLineView](https://github.com/Jay-Goo/WaveLineView) - Provides beautiful wave animation implementation for audio visualization, making recording experience more fluid and visually appealing
- [foxlet-translate](https://github.com/yinvoke/foxlet-translate) - Provides technical support for offline translation, making offline translation possible
- Thanks to the author NURKE(南㲺) of the "Completion Project" icon pack for designing the new application icon for this project
