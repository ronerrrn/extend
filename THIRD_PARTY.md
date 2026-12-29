# Компоненты Extend

Версии пакетов npm и значения integrity закреплены в [package-lock.json](package-lock.json). В рабочей сети приложение не загружает библиотеки с CDN.

| Компонент | Источник, лицензия и использование |
|---|---|
| Virtual Display Driver, релиз 25.7.23 | [VirtualDrivers](https://github.com/VirtualDrivers/Virtual-Display-Driver/releases/tag/25.7.23), [MIT](https://github.com/VirtualDrivers/Virtual-Display-Driver/blob/master/LICENSE). Отдельно устанавливаемый UMDF/IddCx-драйвер. В `dist` и `Extend-Setup.exe` его бинарные файлы не входят — установщик загружает официальный подписанный архив релиза 25.7.23 с GitHub с проверкой SHA-256 и подписи SignPath Foundation. |
| Inno Setup 6 (инструмент сборки) | [jrsoftware/issrc](https://github.com/jrsoftware/issrc), [Inno Setup License](https://jrsoftware.org/files/is/license.txt). Используется только на этапе сборки установщика Windows `Extend-Setup.exe`. |
| [libdatachannel 0.25.0](https://github.com/paullouisageneau/libdatachannel/tree/v0.25.0) | Неизменённая библиотека WebRTC x64 из релиза проекта. MPL-2.0, текст в LICENSE-libdatachannel. [Исходный код версии](https://github.com/paullouisageneau/libdatachannel/releases/tag/v0.25.0). |
| [nv-codec-headers](https://github.com/FFmpeg/nv-codec-headers/tree/n12.2.72.0) | Объявления NVENC API 12.2. Уведомление в LICENSE-nvEncodeAPI. Энкодер загружается из установленного драйвера NVIDIA. |
| [Node.js](https://github.com/nodejs/node) | Исполняемый файл Windows x64 для сервера сопряжения. MIT и лицензии компонентов в LICENSE-node для версии сборки. |
| Electron 45.8.2 | [Проект Electron](https://github.com/electron/electron), MIT. Файлы LICENSE и LICENSES.chromium.html поставляются рядом с Extend.exe. Включает Chromium, Node.js, WebRTC и их зависимости. |
| NVIDIA Management Library | [NVML](https://docs.nvidia.com/deploy/nvml-api/), компонент установленного драйвера NVIDIA с его лицензией. Собственный модуль `build/gpu.exe` читает счётчики через системную DLL. Библиотека и SDK NVIDIA в сборку не входят. Для работы без диагностики GPU эта библиотека не нужна. |
| ws 8.23.4 | [websockets/ws](https://github.com/websockets/ws), MIT. Уведомление в resources/app/node_modules/ws/LICENSE. |
| js-sha256 1.1.0 | [emn178/js-sha256](https://github.com/emn178/js-sha256), MIT. Уведомление в resources/app/node_modules/js-sha256/LICENSE.txt. Используется браузерный модуль HMAC, на хосте используется node:crypto. |
| qrcode-generator 2.0.4 | [kazuhikoarase/qrcode-generator](https://github.com/kazuhikoarase/qrcode-generator), MIT. Код генерируется локально. Уведомление ниже и в заголовке dist/qrcode.js. |

## Компоненты Android-приложения (`android/`)

Все зависимости закреплены в [android/gradle/libs.versions.toml](android/gradle/libs.versions.toml). Сторонние рекламные, аналитические и облачные SDK не используются.

| Компонент | Источник, лицензия и использование |
|---|---|
| `io.github.webrtc-sdk:android` 150.7871.10 | [webrtc-sdk/android](https://github.com/webrtc-sdk/android) (Maven Central), [BSD-3-Clause](https://webrtc.googlesource.com/src/+/refs/heads/main/LICENSE). Нативный WebRTC (ветка Chromium M150) с аппаратным декодированием `MediaCodec`, `SurfaceViewRenderer` и выравниванием 16 KB. |
| Jetpack Compose BOM 2026.06.01, Material 3, AndroidX Core/Activity/Lifecycle | Google AndroidX, [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0). Нативный интерфейс и управление жизненным циклом. |
| AndroidX CameraX 1.7.0 (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`) | Google AndroidX, [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0). Предпросмотр камеры и передача YUV-кадров для сканирования QR. |
| ZXing Core 3.5.4 (`com.google.zxing:core`) | [zxing/zxing](https://github.com/zxing/zxing), [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0). Локальное офлайн-декодирование QR-кода без Google Play Services. |
| Kotlin 2.2.10 и `kotlinx-coroutines` 1.11.0 | JetBrains, [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0). Язык реализации и асинхронные корутины. |
| JUnit 4.13.2 (только тесты) | [junit-team/junit4](https://github.com/junit-team/junit4), EPL-1.0. Используется только при выполнении `test`, в APK не входит. |

## Проверка драйвера

Официальный архив VirtualDisplayDriver-x86.Driver.Only.zip содержит INF для NTamd64 с версией 11.30.4.434. SHA-256 архива `e24210692b442b39af763536330ce78b423f19342b7a7792c26de3944e418b3a` получен из GitHub Releases. Отпечаток сертификата SignPath Foundation `3CF8CF26D8BA266C3A483AB7D26D4A818E317D76`. Скрипт проверяет хеш и статус Authenticode каталога. Windows проверяет пакет при установке. Во время разработки соответствие INF и DLL каталогу отдельно проверено через signtool verify /pa /c из Windows SDK.

При выборе рассматривались [SudoVDA](https://github.com/SudoMaker/SudoVDA) и [virtual-display-rs](https://github.com/VirtualDrivers/virtual-display-rs). Выбран вариант с проверенным сертификатом релиза и открытой лицензией, который заработал на Windows 10 без добавления доверенного корня. Альтернативные драйверы в Extend не входят.

## QR Code Generator for JavaScript

Copyright (c) 2009 Kazuhiko Arase

MIT License

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
