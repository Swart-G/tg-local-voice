# Project State
Last updated: 2026-11-15

## Purpose and scope
Локальная расшифровка голосовых и кружков AyuGram, нормализация/суммаризация текста на Samsung S26 Ultra. Отдельный проект; SIGNAL не меняется.

## Current architecture
- `asr`: Kotlin adapter Google ML Kit Advanced / AICore, ru-RU.
- `embedded/VideoAudio`: извлечение звука кружка в M4A без перекодирования; `LocalTextEditor`: ML Kit Prompt beta5 / Gemini Nano, только локальная ручная правка.
- `embedded`: R8-оптимизированный SDK/адаптер. Статическая factory возвращает framework Messenger; собственные Java объекты не пересекают границу Python.
- `ayugram/local_voice.plugin` + `embedded_loader.py`: исходники UI-хуков и DEX-загрузчика. Builder формирует один устанавливаемый `artifacts/local_voice.plugin` (~1,1 МБ).
- Google модель обслуживается системным AICore. Отдельное наше приложение для работы больше не требуется.
- `app`, `bridge-test`: сохранённый прежний companion и межприложные smoke-тесты для отката/диагностики.

## Implemented capabilities
- implemented, device verified: русский ASR WAV/OGG/Opus; Advanced без Basic/cloud fallback.
- verified previously: QNN/Hexagon HTP backend наблюдался на данном устройстве; не per-op гарантия.
- implemented, user verified: штатная кнопка до первой расшифровки, поток под сообщением, финальная запись в локальный кэш. 0.4.2 работает при отключённом companion; пользователь подтвердил результат.
- implemented, device verified: embedded success, missing/invalid file, BUSY, cancel после partial и recovery. 34 host-теста и 5 Kotlin policy-тестов PASS.
- implemented, device verified: извлечение звука MP4-кружка и поток ASR; кэш и native layout реального кружка исправлены/проверены.
- implemented, device verified: ручные normalize/summarize через Gemini Nano, отмена/recovery. Приватный атомарный архив исходника по user/dialog/message, восстановление через меню. Пользователь подтвердил UI/исходник на 0.5.3; после уточнения меню перефразирование заменено суммаризацией, короткий и длинный синтетические примеры 0.5.4 прошли.
- completed research: ограничения Samsung Recorder/IntelliVoice, отдельный отчёт.

## In progress
Задача завершена. 0.5.4 установлена в FCMWeb Full 13.1.1 (`org.telegram.messenger.web`). Диагностические плагины удалены; dev server выключен после проверки.

## Blockers and limitations
- Русские голосовые и кружки; файл должен быть скачан. Обычные видео/музыкальные вложения не добавлялись.
- Ручная AI-правка до 12 000 символов; AICore требует foreground и ограничивает квоту. Guards чисел/ссылок и завершения генерации не гарантируют сохранение всего смысла. Исходник можно вернуть.
- Новая text-generation функция проверена локально через AICore; отдельной аппаратной NPU-трассы этого пути нет.
- Google SDK alpha/internal init API; NPU нельзя принудительно выбрать публичным API.
- Google требует разрешения микрофона у AyuGram даже для файла; запись микрофона не используется.
- Кэш Java proxy Chaquopy не различает одноимённые классы разных загрузчиков: прямой возврат EmbeddedEngine ломал reload в 0.4.0/0.4.1. В 0.4.2 используются только framework-типы и общий реестр DEX-загрузчиков по хэшу.
- Один быстрый запуск сразу после invalid fixture при первом перезапуске вернул ошибку SDK до partial; точная причина не установлена. Повторные серии, включая новый процесс с 0.4.3, прошли. Код ошибки добавлен в диагностику, скрытого retry/fallback нет.
- Длинные/шумные сообщения и секретные чаты отдельно не проверены. Уничтожение процесса прерывает незавершённую обработку.

## Next priorities
При дальнейшем развитии проверить длинные записи, шум, секретные чаты и совместимость обновлений AyuGram/Google SDK.

## References
- [Кружки и текст](ROUND_AND_TEXT.md)
- [Embedded engine](EMBEDDED_ENGINE.md)
- [Прежний streaming V2](STREAM_BRIDGE.md)
- [Google verification](GOOGLE_DEVICE_VALIDATION.md)
- [Samsung investigation](SAMSUNG_RECORDER_RESEARCH.md)
- [Decisions](DECISIONS.md)
