# Потоковая расшифровка V2

Плагин 0.3.2 и `dev.local.voice.TranscriptionService` используют bound service + Android Messenger. Companion Activity не запускается. Приложение остаётся установленным для службы и первичной настройки модели/разрешения микрофона. Google Advanced выдаёт накопленный текст через callback адаптера; обновления ограничены частотой не чаще одного в 150 мс, финал отправляется всегда.

## Контракт

- Explicit component: `dev.local.voice/.TranscriptionService`; action `dev.local.voice.STREAM_V2`.
- Клиент привязывается с BIND_AUTO_CREATE | BIND_INCLUDE_CAPABILITIES и выдаёт READ grant только на выбранный content URI своего FileProvider. URI отзывается после завершения, ошибки или отмены.
- Запрос Messenger `what=1`, Bundle `request_id`, `uri`, `replyTo`. Отмена `what=2` с тем же ID, UID и reply binder.
- Ответы: 101 accepted, 102 partial, 103 final, 104 error, 105 cancelled. Каждый содержит request_id, engine=google_advanced, возрастающий sequence. Text — накопленный снимок, не дельта.
- Служба проверяет sendingUid через PackageManager: AyuGram; в debug также отдельный тестовый пакет. Проверяет content scheme, authority провайдера отправителя, URI grant и разрешение микрофона. Один активный запрос. Отмена/смерть binder/последний unbind прекращает job.
- Плагин проверяет UID службы, nonce, sequence, аккаунт/user ID и исходный message key. Текст ограничен 100 000 символов. Таймаут плагина 610 с; у адаптера recognition timeout 10 минут.

## Отображение и завершение

Плагин открывает область текста под голосовым, выставляет voiceTranscriptionFinal=false и публикует `voiceTranscriptionUpdate` на каждый полученный снимок. Отрицательный уникальный локальный ID исключает совпадение с нулевыми ID других сообщений при смене чата. После финала `finishTranscription` сохраняет результат в локальном кэше.

Промежуточный текст плагин в БД не пишет. При ошибке/отмене он восстанавливает прежние поля MessageObject. Повторное нажатие штатной кнопки отменяет активный запрос; после успеха кнопка сворачивает/разворачивает готовый текст. Другие запросы не отправляются в облако.

В SDK AyuGram 1.4.6.4 dynamic_proxy добавляет Java receiver в аргументы интерфейсного callback. Первоначальная 0.3.0 падала в ServiceConnection. В 0.3.1+ callbacks принимают переменные аргументы и выбирают Message/IBinder по типу. Исправление проверено отдельным временным IPC probe внутри реального AyuGram; probe удалён.

## Проверки 2026-11-12

`tools/stream_smoke.py` — отдельный UID, синтетическое OGG; приложение-клиент не уходило с переднего плана:

| Сценарий | Результат |
| --- | --- |
| Success | 7 partials; первый 583 мс; итог 2171 мс |
| Без URI grant | URI_PERMISSION_REQUIRED, 23 мс, без текста |
| Повреждённый файл | GenAiException, 79 мс, без текста |
| Отмена после первого partial | CANCELLED, 1403 мс; без финального текста |
| Повтор после отмены | 7 partials; итог 2115 мс |

В реальном AyuGram 0.3.1: native button → background binding → first partial shown → stream completed, 5 обновлений; служба завершила за 2328 мс. Пользователь подтвердил потоковое появление текста без открытия другого приложения. Затем 0.3.2 исправила снятие индикатора загрузки при финале/отмене; загрузка этой версии проверена, отдельное ручное повторение после этого небольшого исправления не запрашивалось. 22 host-теста прошли. Сборка и lint успешны, 0 ошибок/10 предупреждений. Полный restart/process death UI, длинные шумные записи и секретные чаты отдельно не проверены.

## Источники

- [Android bound services](https://developer.android.com/develop/background-work/services/bound-services)
- [Message.sendingUid](https://developer.android.com/reference/android/os/Message#sendingUid)
- [Chaquopy dynamic proxy](https://chaquo.com/chaquopy/doc/current/python.html#java.dynamic_proxy) — стандартный API; отличие установленного форка подтверждено runtime.
- Реальный код Full 13.1.1: ChatMessageCell.updateWaveform, ChatActivity.didReceivedNotification и TranscribeButton (локальный анализ APK в ignored artifacts).
