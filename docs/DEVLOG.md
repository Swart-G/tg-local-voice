# Development log

## 2026-11-12 — Google local ASR и исследование Samsung
- Scope: asr, app, tools/device_smoke.py, docs.
- Changed: создано и установлено диагностическое приложение, подключён Advanced ru-RU, загружена модель; исследованы Samsung APK. ADB авторизован после действий пользователя на телефоне.
- Why: проверить локальную расшифровку и NPU до интеграции в Telegram.
- Verification: assembleDebug/lintDebug прошли для первоначального приложения; WAV и Opus успешно распознаны; повреждённый файл/тишина дали ожидаемые ошибки. QNN HTP runtime подтверждён с оговорками в отдельном отчёте. Ранний eSpeak fixture дал неверный текст, результат не засчитан.
- Status: partial
- Follow-up: пользователь выбрал AyuGram; создан плагин и Activity-result контракт, их проверка продолжается. Samsung UI route не запускался.
- References: GOOGLE_DEVICE_VALIDATION.md, SAMSUNG_RECORDER_RESEARCH.md, DECISIONS.md.

## 2026-11-12 — Плагин AyuGram и Activity-result bridge
- Scope: ayugram/local_voice.plugin, app/MainActivity, bridge-test, tools.
- Changed: реализованы перехват кнопки, локальный пункт меню, временный content URI grant, nonce, проверка исходного аккаунта/сообщения, возврат текста в кэш. Companion возвращает результат и обрабатывает отмену; общая mutex сериализует экземпляры ASR.
- Verification: assembleDebug/lintDebug успешны (0 ошибок, 9 предупреждений UI/target/backup/icon). Отдельный Android UID: success 1981 мс, invalid 125 мс, no-grant 96 мс; уточнённый тест отмены после inference_start — 654 мс, recovery 2182 мс. 9 host-тестов проверки результата прошли. bridge-test удалён с телефона после проверки. Плагин скопирован в Download, пока не установлен в клиент.
- Status: partial
- Follow-up: проверка реального AyuGram Full и сохранения текста в чате. Host-тесты не проверяют Android hooks.
- References: artifacts/bridge-20261112-002846, artifacts/bridge-20261112-002951 (ignored), tools/test_plugin_contract.py.

## 2026-11-12 — Причина ошибки установки AyuGram
- Scope: read-only PackageManager/installer sessions, статический анализ APK.
- Changed: установлено, что существующий AyuGram находится в Secure Folder, а не user 0. Версия 13.1.1/72379 — Lite: isPluginEngineSupported возвращает false, Python runtime отсутствует. Установка октябрьского Full 12.10.6/71129 отклонена как downgrade. Первоначальная ссылка на /62 была устаревшей; текущий официальный Full опубликован в /65 (20261104).
- Verification: dumpsys package показал INSTALL_FAILED_VERSION_DOWNGRADE и состояния пользователей; apkanalyzer подтвердил версии и stub plugin engine. Сохранённый пользователем первый APK оказался 20261005, поэтому не устанавливался повторно.
- Status: blocked
- Follow-up: получить свежий Full 20261104, проверить versionCode/подпись и установить без удаления Secure Folder или понижения версии.
- References: https://t.me/AyuGramReleases/65; локальные APK/smali в ignored artifacts.

## 2026-11-12 — Full установлен, плагин загружен
- Scope: AyuGram Full, ayugram/local_voice.plugin, tools/ayugram_deploy.py, README.
- Changed: подтверждён Full 13.1.1/72379 с Python runtime в основном профиле. Включены система плагинов и режим разработчика; SDK 1.4.6.4. В этой версии режим разработчика автоматически поднимает loopback server 42690. Плагин установлен по USB и включён.
- Why: пользователь не находил отдельный переключатель сервера; такого переключателя здесь не требуется. write_plugin/enable_plugin подтверждают постановку работы в очередь, поэтому немедленная активация первоначально дала Plugin not found. Скрипт теперь опрашивает состояние до появления/активации плагина с таймаутом 30 с.
- Verification: get_plugins: local_voice enabled=true, error=null; runtime log: hooks registered; cloud transcription blocked. 9 host-тестов прошли. Скрипт --status проверен на устройстве. SDK также выдал TypeError в собственном callback (None вместо str), однако загрузка и последующая активация завершились. Полный путь реального голосового и persistence ещё не проверены.
- Status: partial
- Follow-up: пользователь проверяет «Расшифровать локально» на уже скачанном голосовом; после проверки закрыть dev server.
- References: tools/ayugram_deploy.py, ayugram/local_voice.plugin, README.md.

## 2026-11-12 — Подтверждён полный путь реального голосового
- Scope: AyuGram plugin → companion → локальный кэш сообщения.
- Changed: пользователь запустил «Расшифровать локально» на скачанном голосовом. Google Advanced вернул текст; плагин применил результат к исходному сообщению. Пользователь подтвердил, что текст виден под голосовым и сохранился после выхода из чата и повторного открытия.
- Verification: companion inference_success, elapsed_ms=16161; runtime local_voice: local activity started → result applied. Во время этого запуска AICore логировал QnnNanov4LlmExecutor; Server ASR Disabled. Содержимое голосового/текста не извлекалось и не сохранялось в документацию. Полный перезапуск процесса и штатная кнопка отдельно не проверены.
- Status: completed (базовый сценарий через контекстное меню)
- Follow-up: расширенная проверка аудио и восстановления процесса — при дальнейшей разработке. Режим разработчика выключен после проверки; плагин оставлен включённым.
- References: README.md, PROJECT_STATE.md, GOOGLE_DEVICE_VALIDATION.md.

## 2026-11-12 — Штатная кнопка и поток без Activity
- Scope: local_voice 0.2.0–0.3.2, TranscriptionService, manifest, stream smoke client, host tests, deploy polling.
- Changed: 0.2.0 открыла штатную кнопку voice-scoped предикатом isFreeTranscribeInChat; пользователь подтвердил её работу. По следующему запросу транспорт заменён на bound service/Messenger. Текст обновляется частями в сообщении, финал сохраняется; повторное нажатие отменяет запрос, URI grant отзывается и binding освобождается. Deploy ожидает версию и enabled state.
- Why: ранее доступность кнопки зависела от Premium/trial, а Activity-result контракт возвращал только финал и открывал companion.
- Verification: сборка/lint успешны (0 ошибок, 10 предупреждений). 22 host-теста прошли. Отдельный UID: success 7 partials/2171 мс, no-grant/invalid — ожидаемые ошибки, cancel после partial — 1403 мс без финала, recovery 2115 мс. Runtime 0.3.0 упал из-за дополнительного Java receiver в dynamic_proxy AyuGram; после исправления 0.3.1 отдельный IPC probe внутри AyuGram подтвердил ServiceConnection и Handler callbacks. Пользователь подтвердил поток без Activity; runtime 5 partials/2328 мс. 0.3.2 корректирует loading после финала/отмены, host-тесты и загрузка пройдены. Приватное аудио/текст в документы не извлекались.
- Cleanup: временный IPC probe и тестовое приложение удалены; режим разработчика выключен. Companion оставлен установленным — он содержит службу и нужен для расшифровки.
- Status: completed (штатная кнопка и потоковый сценарий); расширенная corpus/process-death проверка не выполнялась.
- Follow-up: при развитии проверить длинные/шумные сообщения, process death и секретные чаты.
- References: STREAM_BRIDGE.md; ignored artifacts/stream-20261112-010024, local_voice-0.2.0.plugin (rollback source).

## 2026-11-12 — Google SDK перенесён целиком в плагин
- Scope: `embedded`, `ayugram/local_voice.plugin`, `ayugram/embedded_loader.py`, builder/deployer, synthetic probe, README и проектная документация. SIGNAL не изменялся.
- Changed: собран single-file плагин 0.4.3 (853 163 байта) с R8 DEX Google SDK и Kotlin adapter; приватный read-only архив, SHA-256, атомарная запись, изолированный boot-parent classloader. ML Kit инициализируется явно. Вместо companion Service используется framework Messenger внутри AyuGram; поток/кэш/отмена сохранены. Модель остаётся в Google AICore.
- Why: пользователь подтвердил требование «всё внутри плагина» и отсутствие отдельного приложения. Первая проверка SDK напрямую прошла, но reload 0.4.0/0.4.1 вызвал `cannot create ... proxy from ... instance`: Chaquopy кэширует классы по имени и конфликтует при разных classloader. В 0.4.2 собственные Java объекты перестали пересекать Python-границу, загрузчики переиспользуются по хэшу.
- Verification: `:embedded:assembleRelease :embedded:lintRelease` PASS; lint 0 errors/1 OldTargetApi warning для промежуточного APK. R8 предупреждает о Kotlin metadata и отсутствующих grpc service provider классах; runtime распознавание проверено. 23 host-теста PASS. Synthetic suite внутри AyuGram: success/missing/invalid/BUSY/cancel-after-partial/recovery PASS. Пользователь подтвердил штатную кнопку/поток 0.4.2 при отключённом companion; runtime 18 partials/5071 мс. После удаления companion и перезапуска процесса финальная 0.4.3: success 1693 мс/6 partials, invalid 16 мс, cancel 335 мс/1 partial, recovery 1833 мс/6 partials, suite PASS.
- Diagnostic limitation: первый fresh-process прогон 0.4.2 дал success, затем единичную ошибку SDK после invalid fixture перед partial cancel-фазы. Этот FAIL сохранён, причина не установлена. Повторные серии и финальный fresh-process прогон PASS. 0.4.3 добавляет numeric GenAiException/AICore codes без текста/путей; не заявляется исправление неповторившейся ошибки SDK.
- Cleanup: `dev.local.voice` удалён через `pm uninstall --user 0`, пакет отсутствует в user 0; Secure Folder не менялся. Synthetic probe удалён, development mode выключен. Google services и модель оставлены. Rollback source 0.3.2 сохранён в ignored artifacts; companion исходники/APK сохранены локально.
- Status: completed; расширенная оценка длинных/шумных голосовых и секретных чатов не выполнялась. Коммиты/push не выполнялись.
- Follow-up: наблюдать редкие ошибки Google SDK по numeric diagnostics; проверять хуки и внутренний ML Kit init при обновлениях.
- References: EMBEDDED_ENGINE.md; ADR-0005; ignored artifacts/embedded-device-verification.log, embedded-build.log, local_voice-0.3.2.plugin.

## 2026-11-15 — Кружки, нормализация и суммаризация внутри FCMWeb
- Scope: `embedded/VideoAudio`, `LocalTextEditor`, `TextEditPolicy`, UI-хуки, `transcript_archive.py`, builder, synthetic probe и тесты. Использован существующий проект `/home/rodip/telegram-local-asr`; SIGNAL и установленный Telegram не менялись.
- Changed: добавлена расшифровка скачанных кружков — audio remux MP4→M4A без перекодирования, тот же Advanced ASR/stream. В меню ручная «Нормализация» (паразиты/повторы/пунктуация) и «Суммаризация» (краткое содержание). Исходник до AI-редактирования сохраняется приватно/атомарно и возвращается через меню. Отмена/ошибка восстанавливают предыдущее отображение. Промежуточная 0.5.3 имела перефразирование; пользователь попросил суммаризацию, финальная 0.5.4 реализует сокращение, включая объединение итогов частей длинного текста.
- Why: пользователь уточнил, что под аудиосообщениями подразумевал кружки, и выбрал ручную обработку текста. Для русского используется direct Gemini Nano / ML Kit Prompt beta5: готовый Rewriting API русский не заявляет.
- Diagnostics: реальные кружки лежали в MEDIA_DIR_CACHE, обычный getPathToMessage не находил файл. После fallback на forced-cache ASR прошёл. Дополнительно native round caption требовал videoTranscriptionsOpen: перехват getter в 0.5.2 менял значок, но MessageObject.isVoiceTranscriptionOpen оставался false (совместимо с ART inlining, JIT-трасса не получена). 0.5.3 вызывает штатный openVideoTranscription и пересчитывает ячейку. До fix: 97 символов в owner, captionHeight=0; после: captionLayout создан, высота 294, currentCaption 97 символов. Приватное содержимое не извлекалось.
- Verification: пользователь подтвердил «Работает» после 0.5.3; runtime реальные rephrase 1038 мс и normalize 5066 мс, без извлечения текста. Финальная 0.5.4 synthetic suite PASS: round 2891 мс/6 partials, normalize 1200 мс, summarize 1096 мс, long summary 4574 мс, cancel после partial 336 мс, recovery 1163 мс. В известной фразе сохранены время, количество и отрицание. Первые проверки выявили замену «2»→«два» и ложную атрибуцию просьбы адресату в summary; инструкции уточнены, повторные примеры прошли. Это не доказывает безошибочность на любом тексте.
- Build/checks: `:embedded:assembleRelease :embedded:testReleaseUnitTest :embedded:lintRelease` PASS; 5 Kotlin policy-тестов, 34 Python contract/archive теста PASS. Lint 0 errors / 1 OldTargetApi warning; прежние R8 Kotlin metadata/grpc service-provider warnings остаются. Плагин установлен/включён в FCMWeb Full 13.1.1, версия 0.5.4. Серверная расшифровка блокируется, новых фоновых служб нет.
- Limits: ручная AI-правка до 12k символов, части до 1400, countTokens guard, STOP required, квоты/foreground AICore. Проверки цифр/ссылок не обеспечивают смысловую эквивалентность; исходник доступен для возврата. Аппаратная трасса text-generation NPU отдельно не получена; прежние QNN/HTP свидетельства относятся к ASR. Секретные/исчезающие и длинные шумные реальные записи не проверялись.
- Cleanup: synthetic и layout probes удалены, dev mode выключен после проверки; исходный bundled 0.4.3 и APK сохранены в ignored artifacts для отката. Коммиты/push не выполнялись.
- Status: completed.
- References: ROUND_AND_TEXT.md; ADR-0006; ignored artifacts/round-text-device-verification.log, summary-build.log, local_voice-0.4.3.plugin.
