# Decisions

## ADR-0001 — Google Advanced как локальный ASR
- Date: 2026-11-12
- Status: accepted
- Context: пользователь требует локальную расшифровку Telegram с NPU на S26 Ultra.
- Decision: ML Kit Advanced / Gemini Nano, русский; без Basic и облачного fallback.
- Rationale: распознавание Opus на устройстве работает; QNN/HTP подтверждён логами.
- Alternatives: Samsung IntelliVoice отклоняет сторонний пакет; Recorder не предоставляет найденного публичного file-to-text API.
- Consequences: alpha SDK, runtime RECORD_AUDIO даже для файлов; нельзя гарантировать NPU для каждой операции/любого устройства.
- References: GOOGLE_DEVICE_VALIDATION.md, SAMSUNG_RECORDER_RESEARCH.md.

## ADR-0002 — Интеграция с AyuGram через плагин
- Date: 2026-11-12
- Status: superseded (транспорт заменён ADR-0004; выбор плагина сохранён)
- Context: пользователь выбрал AyuGram, поскольку получение собственных Telegram API-ключей затруднено.
- Decision: плагин для AyuGram Full вызывает локальный companion Activity через explicit Intent с временным content URI grant и получает результат через Activity result. Обновляется локальный кэш сообщения.
- Rationale: актуальный Full поддерживает плагины; публичный AyuGram4A старый и имеет намеренно пропущенные классы. Плагин не требует пересборки Telegram или API-ключей.
- Alternatives: форк старого AyuGram4A; форк официального Telegram; приложение только через «Поделиться» без возврата в сообщение.
- Consequences: требуется AyuGram Full и совместимый SDK; UI на время обработки переходит в companion. Хуки внутренних методов требуют проверки на установленной версии. Пока плагин включён, серверная расшифровка блокируется, включая неподдерживаемые круглые видео; обычные голосовые поддерживаются.
- References: ../ayugram/local_voice.plugin; https://t.me/AyuGramReleases/65; https://plugins.exteragram.app/docs.

## ADR-0003 — Штатная кнопка для локальной расшифровки
- Date: 2026-11-12
- Status: accepted
- Context: пользователь хочет запускать локальную расшифровку штатной кнопкой, которая до 0.2.0 появлялась только после получения текста через меню.
- Decision: для voice MessageObject перехватывать TranscribeButton.isFreeTranscribeInChat; штатный onTap уже направлен в companion.
- Rationale: ChatMessageCell.updateWaveform проверяет этот предикат до собственных ограничений waveform, quick reply, repost preview, send state, webpage и TTL; showTranscribeLock также учитывает его. Это открывает локальную функцию на уровне сообщения и сохраняет ограничения UI.
- Alternatives: глобальная подмена UserConfig.isPremium затрагивает посторонние функции; прямое изменение useTranscribeButton после layout потребовало бы синхронизации ширины waveform и повторения защит клиента.
- Consequences: зависимость от внутренних методов Full 13.1.1; серверная расшифровка остаётся заблокированной, Premium-статус не меняется. После обновления нужно заново открыть чат для пересоздания ячеек.
- References: ../ayugram/local_voice.plugin, ../tools/test_plugin_contract.py; статический анализ установленного APK (ignored artifacts/ayugram-chat-message-cell.smali).

## ADR-0004 — Bound service и поток прямо под голосовым
- Date: 2026-11-12
- Status: superseded by ADR-0005
- Context: после проверки штатной кнопки пользователь попросил убрать открытие companion и показывать stream сразу в сообщении.
- Decision: заменить транспорт плагина на explicit bound service + Messenger с reply binder. Partial-снимки обновляют MessageObject/NotificationCenter в памяти; финал сохраняется прежним finishTranscription. ADR-0002 заменён в части транспорта.
- Rationale: адаптер Google уже предоставляет partial/final callbacks; bound service работает без открытия Activity и прекращает запрос при отключении клиента.
- Alternatives: прозрачная Activity сохраняла бы переход между приложениями; локальный HTTP server потребовал бы network permission и лишней поверхности доступа.
- Consequences: служба остаётся в установленном companion; нужна отдельная первичная настройка модели/разрешений. UID, nonce, sequence, URI grants и отмена проверяются с обеих сторон. Работа в фоне/уничтожение процесса не гарантируют завершение, повтор возможен.
- References: STREAM_BRIDGE.md, ../app/src/main/java/dev/local/voice/TranscriptionService.kt, ../ayugram/local_voice.plugin.

## ADR-0005 — Весь адаптер и SDK в плагине AyuGram
- Date: 2026-11-12
- Status: accepted
- Context: пользователь явно просит удалить отдельное приложение и разместить всё внутри плагина.
- Decision: собирать R8 DEX payload из `embedded`, включать в один `.plugin`, загружать private read-only архив через DexClassLoader с boot parent. Явно инициализировать ML Kit, передавать готовый локальный файл. Между Python и Kotlin — framework Messenger внутри процесса, без Android Service. ADR-0004 заменён; прежний код сохранён для отката.
- Rationale: проверенный Google Advanced доступен из UID AyuGram. Плагин меньше 1 МБ, модель остаётся общей системной. Изоляция загрузчика предотвращает конфликты версий Kotlin/GMS с клиентом. Только framework-типы обходят подтверждённый конфликт Java proxy Chaquopy при повторной загрузке.
- Alternatives: отдельный companion не удовлетворяет запросу; собственный APK AyuGram усложняет обновления; Elyx допустим, но single-file достаточно для небольшого payload и уже проверенного установщика. Прямой возврат EmbeddedEngine объектом отвергнут после реального reload failure.
- Consequences: микрофонное разрешение требуется AyuGram; Google AICore/Speech Services остаются обязательными. ML Kit init internal API закреплён на текущей версии. Код наследует разрешения AyuGram; прежняя характеристика companion без INTERNET неприменима. Весов модели внутри плагина нет, гарантия NPU на каждую операцию не появляется.
- References: EMBEDDED_ENGINE.md; ../embedded; ../ayugram/embedded_loader.py; ../tools/build_embedded_plugin.py.

## ADR-0006 — Кружки и ручная правка текста локальным Gemini Nano
- Date: 2026-11-15
- Status: accepted
- Context: пользователь уточнил, что хочет расшифровку видеосообщений-кружков, а нормализацию предпочёл запускать вручную из меню.
- Decision: MP4 remux audio track → временный M4A → существующий Google Advanced ASR. Для нормализации и отдельной суммаризации — ML Kit Prompt beta5, ru SystemInstruction, streaming, без облачного fallback. Исходник сохраняется до AI-правки и доступен через меню восстановления. После проверки 0.5.3 пользователь заменил пункт перефразирования на суммаризацию: в 0.5.4 меняется и само действие, не только подпись.
- Rationale: MediaExtractor/MediaMuxer обходят отсутствие заявленного MP4 input в speech SDK, не требуют внешнего декодера. Готовый Rewriting API не заявляет русский; direct model access поддерживается на S26 Ultra и подтвердился в runtime. Ручной запуск сохраняет выбор пользователя и не тратит inference на каждую расшифровку.
- Alternatives: автоматическая нормализация отклонена пользователем; облачная нейронка не соответствует локальному сценарию; перезапись без сохранения исходника не позволяет откатить смысловые ошибки модели.
- Consequences: отдельный native open-state для round captions, несколько ограниченных по контексту вызовов для длинного текста, лимит 12k символов, foreground/quota AICore. Guards чисел/ссылок не доказывают смысловую эквивалентность. В приватных files хранится оригинал перед явной AI-правкой; новые ASR-результаты сбрасывают старую копию. Хуки и ML Kit версии требуют проверки при обновлениях.
- References: ROUND_AND_TEXT.md; ../embedded/src/main/java/dev/local/embedded/VideoAudio.kt; LocalTextEditor.kt; TextEditPolicy.kt; ../ayugram/transcript_archive.py.
