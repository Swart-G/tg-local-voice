# Samsung Voice Recorder как посредник к Samsung ASR

Исследование APK: 2026-11-11. Оценка UI automation дополнена: 2026-11-12.

**Решение:** не использовать Samsung Recorder как подтверждённый фоновый backend Telegram-клиента. Доступный стороннему APK контракт «передать файл → получить транскрипт» не найден. Для отдельного эксперимента обоснован маршрут через интерфейс Recorder: M4A → Transcribe → Share текста обратно.

## Статус и границы доказательств

| Утверждение | Статус |
|---|---|
| Recorder 21.5.91.33 установлен; его APK и манифест разобраны | Проверено по Package Manager и APK, скопированному с устройства |
| Управляющий сервис и провайдеры транскриптов требуют подпись/privileged permissions | Проверено по manifest и Package Manager |
| Bixby CapsuleProvider проверяет UID, пакет и подпись на production user build | Проверено по коду |
| IntelliVoice получает реального вызывающего по Binder UID; сначала проверяет динамическую `FT_SPEECH_RECOG` policy | Проверено по коду |
| Точная запись сертификата Recorder в динамической policy AI Core | Не извлекалась; отдельно не доказана |
| В Recorder есть импорт не-Samsung M4A; его режим допускается кодом проверки транскрипции | Проверено по коду; не проверено исполнением |
| M4A из Telegram успешно импортируется, транскрибируется и возвращается в клиент | Не запускалось |
| Accessibility/Shizuku/root обеспечивают рабочий автоматический Samsung backend на этом S26 Ultra | Не проверено; только оценка возможностей |
| Samsung ASR выполняет модель на NPU в предлагаемом сценарии | Не проверено |

На телефоне в рамках этого исследования выполнены только `adb shell pm path com.sec.android.app.voicenote` и `adb pull` указанного APK. Не устанавливались приложения, не запускались Activity/ContentProvider/ASR, не менялись настройки, не читались личные аудио или транскрипты. SIGNAL не изменялся.

## Объект исследования и локальные свидетельства

- Package: `com.sec.android.app.voicenote`.
- versionName: `21.5.91.33`; versionCode: `2021591330`; minSdk: 35; targetSdk: 37.
- APK SHA-256: `c99c98e761be53e176cee650e5e3569358a4d023642ae433dab4b6da49f75454`.
- Manifest разобран `apkanalyzer manifest print`; выбранные классы — `apkanalyzer dex code`. Файлы `.compact.smali` отличаются только удалёнными пустыми строками и псевдостроками `.line`.
- Локальные свидетельства: `/tmp/s26-asr-audit-o_mebzch/recorder-research/`; исходные свидетельства IntelliVoice: `/tmp/s26-asr-audit-o_mebzch/`.
- Временные APK и декомпилированные файлы не включены в репозиторий. Пути нужны только для воспроизводимости локального анализа; код приложения и сборка от них не зависят. `/tmp` может очищаться, поэтому существенные выводы, имена классов и методов приведены ниже.

## Экспортированные интерфейсы Recorder

| Компонент | Проверенный контракт | Значение для клиента |
|---|---|---|
| `com.sec.android.app.voicenote.service.VoiceNoteService` | `exported=true`, permission `com.sec.android.app.voicenote.Controller` | bind/start управления защищён `signature\|privileged` |
| `com.sec.android.app.voicenote.service.FastConvertService` | Нет `exported=true` и intent-filter | Внутренний сервис распознавания; обычному стороннему APK напрямую не экспортирован |
| `com.sec.android.app.voicenote.data.VNProvider` | Read/write: `com.sec.android.app.voicenote.data.VNProvider.permission.read` / `.write` | Прямой query защищён `signature\|privileged` |
| `com.sec.android.app.voicenote.data.VRProvider` | Те же read/write permissions, authority `com.sec.android.app.voicenote.provider` | Прямое чтение библиотеки не является публичным контрактом |
| `com.sec.android.app.voicenote.data.VNAIProvider` | Read/write: `com.sec.android.app.voicenote.data.VNAIProvider.READ_PERMISSION` / `.WRITE_PERMISSION` | Прямой query транскриптов защищён `signature\|privileged` |
| `com.sec.android.app.voicenote.activity.QuickPlayerActivity` | `exported=true`; ACTION_VIEW; `content://`; MIME `audio/mp4`, `audio/mpeg`, `audio/amr`, `audio/3gpp` | Доступен UI открытия аудио; Telegram OGG/Opus среди MIME не перечислен |
| `com.sec.android.app.voicenote.activity.SimpleActivity` | Экспортирует `voicenote.intent.action.SPEECH_TO_TEXT` и `MediaStore.RECORD_SOUND` | Эти действия не образуют API транскрипции готового файла |
| `SettingsActivity`, `TranscriptionAssistActivity`, alias `AliasVoiceTranscriptionActivity` | Действия `transcript_assist`, `summarize_transcripts` и настройки языков | Входы в настройки, не обработчики аудио |
| `com.samsung.android.sdk.bixby2.provider.CapsuleProvider` | Экспортирован, но `call()` проверяет UID → packages и подпись | Не является свободно вызываемым Bixby proxy |

В manifest protectionLevel указанных Recorder permissions равен `0x3`; текущий Package Manager расшифровывает его как `signature|privileged`. Это не runtime-разрешение, выдаваемое обычным пользовательским диалогом. Значение типа подтверждается [документацией Android](https://developer.android.com/guide/topics/manifest/permission-element).

Кодовые опорные точки в локальном `AndroidManifest.xml`: определения permissions — строки 118–146; VoiceNoteService — 649; FastConvertService — 675; QuickPlayerActivity — 1449; провайдеры — 1544–1578.

### Почему SPEECH_TO_TEXT и ACTION_VIEW не дают фоновый результат

`SimpleActivity.parseIntent(Intent)` при `voicenote.intent.action.SPEECH_TO_TEXT` устанавливает `mLaunchMode=5`. В этой ветке нет извлечения входного аудиофайла из Intent. `onRecordDone(long)` и `onRecordResult(int,long)` вызывают `setResult(RESULT_OK, intent)` с URI новой записи только для `mLaunchMode=2`, соответствующего `MediaStore.RECORD_SOUND`. Возврата текста транскрипции в этих методах нет.

`QuickPlayerActivity.notPassPreCondition()` принимает только ACTION_VIEW. `QuickPlayControllerDialog.goToMainApp(int,boolean)` открывает обычную `VNMainActivity`, передавая `quick_play_id`, позицию и состояние воспроизведения. Это переход интерфейса; callback с текстом в исходное приложение не найден.

`VNAIProvider.query()` содержит чтение `transcript_text`, однако оно защищено read permission. В просмотренном `VNAIProvider.call()` есть настройки summary, версия БД и передача данных поиска; метода ASR или возврата готового транскрипта через `call` не найдено. Само наличие read/write permission в manifest не доказывает защиту каждой произвольной реализации `call`; вызовы провайдера не тестировались.

### Bixby: нужная команда существует, но доступ ограничен

`BixbyActionHandler` обрабатывает `viv.voiceRecorderApp.TranscribeVoiceRecordedFile` через `handleStartTranscribeAction()` и `VoiceRecordingTranscribeAction.executeAction()`. Последний вызывает `AiOperationExecutor.execute()` для записи из внутренней библиотеки; `sendResponse()` возвращает статус `result: success`, а не готовый текст.

`CapsuleProvider.call()` получает `Binder.getCallingUid()`, затем `PackageManager.getPackagesForUid()`. Он допускает конкретные пакеты Bixby agent, Routines и MDX; на `Build.TYPE == "user"` проверяет сертификат через собственный `b(Signature[])`. Поэтому отсутствие manifest permission у CapsuleProvider не делает этот интерфейс публичным. Локальный файл `com.samsung.android.sdk.bixby2.provider.CapsuleProvider.compact.smali`: production-флаг — строки 15–21, проверки — 138–248.

## Ограничение IntelliVoice: динамическая policy и подпись

`com.samsung.android.intellivoiceservice.asr.CallerPackageInfoResolver.a()`:

1. Определяет реального вызывающего через Binder UID и PackageManager, не через доверенную строку из Bundle клиента.
2. Вызывает `AccessVerifier.c("FT_SPEECH_RECOG", callerPackage)`.
3. Если динамическая policy не разрешила feature, перебирает пакеты реального UID и сравнивает `PackageInfo.signatures[0]` с ожидаемым `Signature` из fallback map.

`CallerPackageInfoResolver$1` содержит в fallback только `com.samsung.android.incallui`, `com.samsung.android.honeyboard`, `com.samsung.android.svoiceime` и `com.samsung.android.ttsservice`. **Recorder в этом списке отсутствует.** Его допуск идёт другим, динамическим путём; `PolicyVerifyManager.verifyFeature(feature,package)` передаёт `FEATURE` и `PACKAGE_NAME` провайдеру AI Core с методом `verify_feature`.

Реализация policy на стороне AI Core и её запись для Recorder не извлекались. Поэтому нельзя заявлять, что в данном исследовании отдельно доказана проверка конкретного сертификата Recorder именно динамическим `FT_SPEECH_RECOG` gate. Проверка подписи в fallback, реальный UID в IntelliVoice и подпись в Recorder Bixby доказаны по коду.

Из этого следует:

- Подстановка имени Samsung-пакета в параметрах запроса не меняет вызывающий Binder UID.
- Переименование собственного APK не даёт ему UID уже установленного Recorder.
- Пересборка или переподпись Recorder не сохраняет Samsung-подпись, теряет signature permissions и не заменяет установленный APK обычным обновлением. Android требует совместимый сертификат для обновления того же applicationId: [правила обновлений](https://developer.android.com/google/play/app-updates).
- Доказанного способа получить допуск своего клиента простой сменой package name нет. Это не утверждение об отсутствии любых уязвимостей во всех компонентах Samsung.

## Положительное свидетельство: импорт внешнего M4A

Следующая цепочка найдена в текущем APK:

1. `VNMainActivityHelper.importVRFile()` запускает `VRDatabaseUpdater.syncVRProviderWithMediaProvider()`. Это внутренняя синхронизация библиотеки, не экспортированный import API.
2. `VRDatabaseUpdater.lambda$startSync$3()` выбирает аудио из `MediaStore.Audio.Media.EXTERNAL_CONTENT_URI` через `QueryArguments.getBaseQuery()`.
3. Базовый фильтр допускает расширения `.3ga`, `.amr`, `.m4a`; перечисленные в коде аудио MIME; ненулевой размер; длительность не более `36000099` мс.
4. `UpdateCallable.importNoneSamsungM4aFile()` явно создаёт запись для внешнего M4A с `recordingMode=-1`; ветка вызывается при отсутствии Samsung recording metadata.
5. `RecordMode.NORMAL_MODES` включает `-1`.
6. `BixbyHelper.isNormalFile()` проверяет normal mode, наличие on-device ASR, предел длительности и `M4aReader.isM4A()`. Отдельного запрета внешнего M4A в этом predicate нет.

Локальные опорные точки: `VNMainActivityHelper.compact.smali:925`, `VRDatabaseUpdater.compact.smali:587`, `QueryArguments.compact.smali:272`, `UpdateCallable.compact.smali:225` и `:612`, `RecordMode.compact.smali:115`, `BixbyHelper.compact.smali:831`. Полные package names соответствуют указанным выше классам и каталогам `main`, `data`, `common.util`, `common.constant`, `bixby.helper`.

Это обосновывает проверку маршрута **OGG/Opus → корректный M4A → библиотека/QuickPlayer Recorder → Transcribe → Share текста**. Сам импорт не доказывает, что конкретный файл будет успешно транскрибирован или что кнопка будет доступна в конкретном состоянии UI. Необходимы проверка на синтетическом аудио и контроль полученного текста. Ничего из этого на телефоне не запускалось.

Samsung документирует пользовательский выбор записи и Transcribe, а также интерфейс работы с результатом: [Transcript Assist](https://www.samsung.com/ae/support/mobile-devices/how-to-use-transcript-assist-speech-to-text-and-transformation/), [Voice Recorder with Galaxy AI](https://www.samsung.com/us/support/answer/ANS10000942/). Эти источники не документируют API импорта с callback для сторонних приложений.

## UI automation, Accessibility, Shizuku и root

Следующая оценка основана на документации платформы и найденных проверках кода. **Ни один вариант не установлен, не включён и не проверен на данном телефоне.** Термин «может» ниже означает технически возможный класс действий при указанных предпосылках, а не готовую реализацию.

| Подход | Что может дать | Что не предоставляет само по себе |
|---|---|---|
| Ручная работа через UI | Открыть M4A, выбрать язык, запустить Transcribe, поделиться текстом в наш клиент | Фоновый вызов, стабильный callback, подтверждение NPU |
| AccessibilityService | После включения пользователем — читать доступные узлы UI и текст, выполнять действия на узлах, жесты; потенциально автоматизировать маршрут Transcribe → Share | Подпись Samsung, UID Recorder, доступ к его приватной БД, разрешение на закрытый Binder; гарантию доступности всего текста или работы при заблокированном экране |
| UI Automator / ADB-тест | Управлять видимым интерфейсом в диагностическом тесте и проверять переходы | Обычный production SDK; устранение зависимости от UI или Samsung policy |
| Shizuku в ADB-режиме | Выполнять поддерживаемые действия и Binder-вызовы от shell identity; возможный транспорт для собственной автоматизации UI | Root, Samsung signing key, identity Recorder, автоматический допуск к `FT_SPEECH_RECOG` или всем signature permissions |
| Shizuku в root-режиме | Использовать права уже существующего root-процесса | Самостоятельное получение root или автоматическое исправление app-level gate |
| Root / in-process instrumentation | При подходящей конфигурации возможны отдельные эксперименты с локальным состоянием приложения и инструментированием его процесса | Стабильный публичный API, гарантию работоспособности на этой прошивке, автоматическое снятие SELinux и policy-проверок, доказательство NPU |

### Accessibility: наиболее прямой путь к пользовательской автоматизации

Android предоставляет чтение иерархии при `canRetrieveWindowContent=true` и жесты при `canPerformGestures=true`; API включает `AccessibilityNodeInfo.performAction()` и `AccessibilityService.dispatchGesture()`. Основание: [руководство AccessibilityService](https://developer.android.com/guide/topics/ui/accessibility/service), [API reference](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService).

Для Recorder можно предположить конечный автомат: открыть нужный M4A → дождаться записи → нажать Transcribe → дождаться конца → открыть Share → передать текст в activity нашего клиента. ASR в этом случае запускает настоящий Recorder со своим UID; автоматизация лишь нажимает UI. Проверка допуска IntelliVoice не обходится.

Остаются существенные неизвестные: какие accessibility nodes предоставляет версия 21.5.91.33; доступен ли полный транскрипт или только видимые строки; как ведут себя язык, ошибки, экраны входа и загрузки моделей. Рабочий UI-маршрут потребует доступного интерактивного экрана и не сможет сам снять защищённую блокировку. Изменения интерфейса, локаль и ручные действия пользователя способны нарушить сценарий. Возврат через Share предпочтительнее предположения о свободном фоновом доступе к clipboard.

### Shizuku: shell identity не равна Recorder identity

[Официальный Shizuku API](https://github.com/RikkaApps/Shizuku-API) прямо описывает запуск Java/JNI с root или shell/ADB identity. В нерутованном режиме нужен старт через ADB; после перезагрузки требуется повторный запуск согласно текущему руководству. Реальная доступность конкретного метода зависит от прав этого процесса и прошивки. [Архитектура Shizuku](https://shizuku.rikka.app/introduction/) описывает посредничество между приложением и system server, а не подписание APK ключом производителя.

Следовательно, Shizuku может быть средством выполнять разрешённые shell-действия, но не превращает запрос в запрос `com.sec.android.app.voicenote`. Не найдено оснований утверждать, что shell UID автоматически разрешён Samsung ASR или Recorder CapsuleProvider. Нельзя обещать, что `pm grant` через Shizuku выдаст нашему приложению произвольные Samsung signature permissions. В рассматриваемом сценарии полезность Shizuku ограничена инфраструктурой UI-теста, пока конкретный дополнительный доступ не доказан отдельной проверкой.

### Root: отдельный исследовательский проект

Root не является названием одного достаточного разрешения. Android SELinux распространяется и на root-процессы: [AOSP SELinux](https://source.android.com/docs/security/features/selinux). Возможности чтения приватных файлов, взаимодействия с процессом и инструментирования зависят от доменов SELinux и конкретной root-конфигурации.

Работа внутри процесса настоящего Recorder теоретически отличается от переподписанного клона: вызовы могут выполняться с identity установленного приложения. Однако способ такого инструментирования, его совместимость, получение текста и влияние на ASR на этом телефоне не исследованы. Сам по себе root или запуск Binder-запроса как UID 0 не доказывает прохождение Samsung app-level policy. Доступность разблокировки bootloader/root для этой модели и прошивки также не проверялась. Готового root-обхода в рамках работы нет; инструкции по модификации телефона не выполнялись.

## Рекомендация и следующие проверяемые шаги

Основной backend Telegram продолжать через доступный Google API. Требование NPU проверять отдельно по документированным гарантиям и наблюдаемому исполнению; «on-device» само по себе не доказывает NPU.

Для Samsung возможен отдельный эксперимент без подмены identity: на синтетическом русском аудио проверить импорт M4A, доступность Transcribe и ручной Share текста в тестовый клиент. Лишь после успешного ручного прохода имеет смысл оценивать Accessibility-автоматизацию. Её следует считать UI-интеграцией с дополнительными пользовательскими разрешениями и ограничениями, а не незаметным фоновым ASR API.

Официальный допуск к Samsung ASR требует отдельно выяснить entitlement для стороннего приложения. [Galaxy On-Device AI Partner Portal](https://aisdk.developer.samsung.com/overview) — направление для проверки, но публичная страница не доказывает выдачу именно `FT_SPEECH_RECOG` нашему клиенту.

Это целевой разбор относящихся к задаче компонентов, а не полный аудит безопасности Samsung Recorder. Отсутствие найденного публичного контракта не является доказательством отсутствия всех возможных уязвимостей.
