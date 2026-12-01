<div align="center">

<img src="images/icon_new.svg" width="128" height="128" alt="Logo">

# 「说点啥」隐私版（BiBi Keyboard Privacy）

这是基于 [BryceWG 的 BiBi Keyboard v4.7.0](https://github.com/BryceWG/BiBi-Keyboard/tree/e8ba6247aed66ce91fcda9bf6c8ff8129232c023) 独立维护的 Android 语音输入法。本版移除了统计上报和自动读取输入框上下文的链路，并增加了密码加密备份。原作者和第三方组件的署名见 [NOTICE](NOTICE)。

简体中文 | [English](README_EN.md)

[功能特性](#-功能特性) • [界面预览](#-界面预览) • [快速开始](#-快速开始)

</div>

## 📱 界面预览

<div align="center">
<img src="images/readme-showcase.png" width="100%" alt="说点啥的新手引导、语音键盘与智能设置界面">
</div>

<table>
<tr>
<td width="33%" align="center"><b>开箱即用</b><br/><sub>分步引导完成输入法与权限配置</sub></td>
<td width="34%" align="center"><b>语音即输</b><br/><sub>打开键盘，长按麦克风即可自然表达</sub></td>
<td width="33%" align="center"><b>智能增强</b><br/><sub>识别、AI 润色与历史记录集中管理</sub></td>
</tr>
</table>

## ✨ 功能特性

<table>
<tr>
<td width="50%">

### 🎤 语音识别

- **长按录音** - 简单直观的录音操作
- **智能判停** - 静音自动停止录音，无需手动操作
- **API 识别** - 默认使用自行配置的 API，录音发送给所选识别服务
- **多引擎支持** - 18 个 ASR 供应商（12 个云端 + 6 个本地）
- **本地 ASR 模型** - SenseVoice / FunASR Nano / Qwen3-ASR / Parakeet / FireRedASR / X-ASR，离线可用
- **本地备用引擎** - 网络识别失败时可使用已配置的离线模型
- **AI 文本润色** - 可选云端润色，仅处理本轮转写和所选提示词

</td>
<td width="50%">

### 🟣 悬浮球输入 ⭐

- **无障碍直接输入** - 在支持的 Android 13 及更新版本输入框中插入识别结果
- **长按录音** - 支持按住录音、松手停止
- **无缝集成** - 保持原有输入习惯
- **视觉反馈** - 录音/处理状态一目了然

</td>
</tr>
<tr>
<td width="50%">

### 📝 智能输入

- **文本编辑面板** - 通过快捷键移动光标、选择和编辑文本
- **自定义键盘布局** - 自由调整按键池与面板布局
- **剪贴板同步** - 手动确认后，用自己设置的文件密码加密当前文本，再上传到自己配置的 HTTPS WebDAV。下载后可预览再复制。
- **IME Bridge** - 通过兼容的 LSPosed/LSPatch 模块联动录音和文字插入
- **小企鹅/同文输入法联动** - 支持修改版小企鹅/同文直接调用「说点啥」识别能力
- **外部语音输入接口** - 支持 Android SpeechRecognizer，专用 AIDL 接口要求签名权限

</td>
<td width="50%">

### 🎨 用户体验

- **Material3 / Miuix** - 现代化设置界面，支持 Monet 与 Miuix 风格
- **多语言支持** - 简体中文、繁体中文、英文、日语、阿拉伯语
- **键盘高度调节** - 三档高度自由选择
- **识别完成后自动回车** - 聊天场景可自动发送
- **换机备份** - 通过本地加密文件或自己的 HTTPS WebDAV 迁移设置、模型配置、提示词、已保存的听写和录音、剪贴板历史及离线模型。服务商 API Key 可在每次备份时选择，默认关闭。新安卓设备用同一文件密码恢复。完整备份使用 Android 的 ZipOutputStream，逐项写入 Google Tink 的 AES-256-GCM 加密流。系统用 PBKDF2-HMAC-SHA256 从文件密码和随机盐派生 32 字节密钥（60 万轮）。手动上传的剪贴板文本也使用 Tink 加密。外观、键盘布局和诊断日志也可单独导出为密码加密的文件。布局在布局编辑器中导入，日志可在「备份与恢复」中解密查看。
- **振动反馈** - 麦克风与按键振动反馈

</td>
</tr>
</table>

## 🚀 快速开始

### 📋 系统要求

- Android 8.0 (API 26) 或更高版本
- 麦克风权限（语音识别）
- 悬浮窗权限（可选，用于悬浮球功能）
- 无障碍权限（可选，用于自动插入文本）
- LSPosed / LSPatch（可选，用于与任意第三方输入法联动）

### 📥 安装步骤

1. **下载安装**
   - 使用这份源码构建的 APK
   - 安装到 Android 设备

2. **启用输入法**

   ```
   设置 → 系统 → 语言和输入法 → 虚拟键盘 → 管理键盘 → 启用"「说点啥」"
   ```

3. **配置 ASR 服务**
   - 打开说点啥设置
   - 选择你使用的 ASR 供应商
   - 填入 API 密钥

4. **开始使用**
   - 在任意输入框切换到说点啥
   - 长按麦克风按钮开始语音输入

### 本地构建

安装 JDK 21 和 Android SDK Platform 37，然后运行 `./gradlew :app:testDebugUnitTest :app:assembleDebug`。调试安装包位于 `app/build/outputs/apk/debug/`。

### 🎨 技术栈

```
Kotlin plugins 2.4.21
Android SDK (Compile SDK 37, Target SDK 36, Min SDK 26)
Jetpack Compose + Material Design 3 / Miuix
Coroutines (异步处理)
OkHttp 5.5.0 (网络请求)
SharedPreferences (数据存储)
sherpa-onnx (本地 ASR 模型)
```

## 📄 许可证

本项目采用 **Apache 2.0 许可证**，详见 [LICENSE](LICENSE) 文件。

```
Apache 2.0 License - 自由使用、修改、分发，需保留版权声明
```

## 🙏 致谢

感谢以下开源项目为本项目提供的技术支持：

- [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) - 提供了本地 ASR 模型的技术方案支持，使离线语音识别成为可能
- [TEN-VAD](https://github.com/TEN-framework/ten-vad) - 提供了现有的 VAD 模型支持
- [Phosphor](https://github.com/phosphor-icons/homepage) - 提供了软件内几乎所有 Icons
- [miuix](https://github.com/compose-miuix-ui/miuix) - 提供了 Miuix 风格的 Compose UI 组件、图标与偏好设置组件
- [WaveLineView](https://github.com/Jay-Goo/WaveLineView) - 提供了录音波形动画的实现方案，使音频可视化效果更加流畅美观
- [foxlet-translate](https://github.com/yinvoke/foxlet-translate) - 提供了离线翻译功能的支持，使离线翻译成为可能
- 感谢《补全计划》图标包作者南㲺为本项目设计了全新的应用图标
