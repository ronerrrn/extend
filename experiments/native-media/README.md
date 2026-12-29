# Extend · Native Media 0.4.0-alpha

Отдельный стенд Windows x64. Штатные Electron, Android, веб-клиент, драйвер и установщик остаются на v0.3.1. В [отчёте](REPORT.md) приведены измерения, архитектура и ограничения.

## Быстрый запуск уже собранного стенда

В обычной интерактивной PowerShell из корня ветки закройте Extend. Оставьте основной дисплей физическим, а единственный MttVDD отключённым в параметрах Windows. В домашней сети разрешите штатную работу TCP 8787 и динамического UDP в соответствии с политикой ПК. Отключать защиту не нужно.

```powershell
node experiments/native-media/host.cjs --check
node experiments/native-media/host.cjs --desktop --record=motion60
```

Первая команда кратко проверяет окно и регистрацию уведомлений Windows. Вторая подключает MttVDD и показывает QR на ПК. Перенесите окно на второй монитор через Win+Shift+→. Подключите Extend Android v0.3.1 по QR или откройте указанный в панели адрес в браузере телефона и введите код. «Новый код» отзывает доступ. «Завершить» или Ctrl+C останавливает сеанс и запускает восстановление. Не закрывайте консоль принудительно. Повторный запуск проверяет журнал. При отказе из-за смены топологии проверьте дисплеи вручную.

Другие режимы запускают по одному.

```powershell
node experiments/native-media/host.cjs --list
node experiments/native-media/host.cjs --pattern --record=synthetic
node experiments/native-media/host.cjs --desktop --portrait --record=portrait
node experiments/native-media/host.cjs --desktop --fps=120 --record=fast
```

- При нескольких адресах выберите физическую сеть через `--ip=<IPv4 ПК>`. Список адресов остаётся на ПК.
- `--pattern` генерирует на GPU синий фон, красный угол и белую полосу. Рабочий стол и DXGI Duplication в этом режиме не используются.
- `--desktop` запрашивает 1920×1080, `--portrait` — 1080×1920. По умолчанию верхняя граница 60 FPS. Для `--fps=120` при уровне H.264 ≥5.1 сохраняется 1080p, при 4.2 или 5.0 GPU масштабирует поток до 720p120. При меньшем уровне действует ограничение 30 или 60 FPS. Частота дисплея Windows остаётся прежней. Панель показывает реальную скорость отправителя, лимит и уровень H.264. Например, `120→60` означает снижение лимита. В записи `fpsRequested` — запрос, `avcLevel` — уровень в десятых, `fpsLimit` — лимит отправителя, `shown` — вывод телефона.
- Без `--record` статистика видна только в окне. При записи числовые отчёты и разрешённые названия кодеков попадают в `.cache/native-session/<метка>-<время>.jsonl`. После переподключения начинается новый `run`. Не публикуйте QR, коды, журнал восстановления или сетевые дампы.
- Браузер загружает страницу по HTTP. Используйте только доверенную локальную сеть. Изображение передаётся по DTLS-SRTP.

## Сборка с нуля

Нужны Node.js x64 ≥22.12, Visual Studio с C++20, Windows SDK, CMake ≥3.24, Ninja, .NET Framework 4.8, рабочий драйвер NVIDIA с NVENC API 12.2 и штатный MttVDD 25.7.23. Для проверенной конфигурации использованы MSVC 19.51, SDK 10.0.26100.0 и драйвер 582.78. На этапе подготовки нужен интернет. Из **Developer PowerShell for VS** с целевой архитектурой x64 в корне репозитория выполните

```powershell
npm.cmd ci --ignore-scripts
npm.cmd run build
node experiments/native-media/prepare.cjs
cmake -S experiments/native-media -B build/native -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build build/native --config Release --parallel 3
ctest --test-dir build/native -C Release --output-on-failure
node --test experiments/native-media/*.test.cjs
npm.cmd test
```

Для генератора Visual Studio замените `-G Ninja -DCMAKE_BUILD_TYPE=Release` на `-A x64` в новом каталоге сборки. Запускающий скрипт ищет бинарные файлы в `build/native/Release`. Не смешивайте генераторы в одном каталоге. В PowerShell при ошибке команды устраните причину до перехода к следующей.

Подготовка сверяет SHA-256 исходного заголовка [nv-codec-headers n12.2.72.0](https://github.com/FFmpeg/nv-codec-headers/tree/n12.2.72.0) и [архива libdatachannel 0.25.0 x64](https://github.com/paullouisageneau/libdatachannel/releases/tag/v0.25.0). Лицензия заголовка указана в самом файле, libdatachannel распространяется по MPL-2.0. DLL NVENC и NVML загружаются из System32. Сторонние бинарники, SDK и записи исключены из Git. Публичный дистрибутив не создаётся.

## Проверки

- `media-tests` проверяет выбор дисплея и идентичность устройства, бюджет восстановления, частоты, RTP-часы и статистику. Доступен и на системах без Windows.
- `gpu-test` читает контрольные пиксели **только синтетической** текстуры после GPU-конвертации и четырёх поворотов. `nvenc-test` разбирает NAL, профиль, уровень, SPS/PPS и IDR. `rtp-test` сравнивает содержимое NAL до пакетизации и после сборки FU-A. Отсутствие NVIDIA означает пропуск аппаратных тестов.
- Node-тесты проверяют обработку SDP, ограниченный IPC, авторизацию, повторное подключение, отзыв ключа и безопасную запись. В `offer.test.cjs` WebSocket моделируется, C++ и формирование предложения настоящие. Нужен физический LAN-интерфейс.
- Для дополнительной проверки на локальном Chrome с включённой песочницей выполните команды ниже при остановленных Extend и прототипе. Тест запускает синтетический источник, проверяет цвет после декодирования, подписанные показатели, восстановление и отзыв. Зависимость теста ставится отдельно от приложения. Не включайте отладочные журналы браузера или Playwright во время сопряжения.

```powershell
npm.cmd install --prefix .cache/browser-tests --ignore-scripts --no-audit --no-fund playwright-core@1.58.2
node experiments/native-media/smoke.cjs
```

Сценарии физических испытаний и сравнения с v0.3.1 описаны в [протоколе](BENCHMARK.md).
