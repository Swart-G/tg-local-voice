# Google Advanced: проверка на S26 Ultra

Дата: 2026-11-12. Проверялось на физическом устройстве через авторизованный ADB.
Личные голосовые и переписка не использовались: только синтетическая контрольная фраза.

## Конфигурация

- Samsung SM-S948B, SoC SM8850, Android 17 / API 37, One UI 9.0.
- AICore: `26.10.15.7.release.qc.prod_aicore_20261015.00_RC07`.
- Google Speech Services: `googletts.google-speech-apk_20261014.00_p0.999754440`.
- ML Kit `genai-speech-recognition:1.0.0-alpha2`, locale `ru-RU`, только `MODE_ADVANCED`.
- Загруженная speech feature 267: Nano V4 fast, variant 6, version 9, размер 60 313 253 байт по сервисному логу.
- В этой первичной проверке использован companion без INTERNET (с 0.4.2 SDK перенесён в процесс AyuGram, см. EMBEDDED_ENGINE.md). Google требует runtime RECORD_AUDIO даже при AudioSource.fromFile/fromUri. Пользователь выдал разрешение; AudioSource.fromMic в приложении не используется.

## Результаты

Фраза: «Привет. Это проверка локальной расшифровки голосового сообщения. Встречаемся завтра в десять утра возле метро.»
Создана офлайн Google TTS голосом `ru-ru-x-ruf-local`; продолжительность 7,692 с.

| Вход | Результат | Время распознавания |
|---|---|---|
| Natural TTS WAV | Текст корректен, «десять» нормализовано в «10:00» | 1864 мс |
| Тот же звук, OGG/Opus 48 kHz mono | Тот же текст | 2078 мс |
| Повтор OGG/Opus с захватом runtime-логов | Тот же текст | 2045 мс |
| Повреждённый файл | GenAiException UNKNOWN, ожидаемый отказ | 25 мс |
| 2 секунды тишины OGG | NO_SPEECH_DETECTED, ожидаемый отказ | 164 мс |
| Ранние eSpeak WAV/Opus/PCM | Неверные слова, проверка качества провалена | Не используется как успешный тест |

Для естественного TTS буквальный WER 14,3% из-за различия «десять утра»/«10:00 утра»; это один синтетический пример, не оценка качества на реальных сообщениях.
Артефакты: `artifacts/20261112-001558`, `-001702`, `-001736`, `-001811`, `artifacts/natural-fixture/` (локальные, исключены из Git).

## Доказательства NPU backend

При первом распознавании AICore открыл `libQnnHtpV81Skel.so` в домене `cdsp` (00:10:40.821), создал `QnnNanov4LlmExecutor` (00:10:42.204) и `QnnNanov4AudioEncoder` (00:10:42.525).
В повторном успешном тесте 00:17:03–05 фиксируются вызовы QnnNanov4LlmExecutor и FastRPC QOS с тем же HTP handle, одновременно с генерацией токенов. Speech Services и AICore сообщают `Server ASR Disabled`.

По [документации Qualcomm](https://docs.qualcomm.com/doc/80-63442-10/topic/backend.html), QnnHtp Skel — библиотека исполнения графа на Hexagon HTP. Это подтверждает использование QNN/Hexagon HTP в проверенном процессе распознавания.

Ограничения доказательства:

- ML Kit не предоставляет принудительный выбор NPU и отчёт о размещении каждой операции. Advanced — выбор модели, не универсальная гарантия NPU.
- В первом запуске также есть предупреждение LiteRT `NPU accelerator could not be loaded and registered: kLiteRtStatusErrorNotFound` и fallback для embedding manager. Они не отменяют наблюдаемый запуск QNN HTP, но запрещают утверждать, что абсолютно все операции выполняются только на NPU.
- `dumpsys npu` не показал активных запросов; аппаратные счётчики sysfs недоступны shell. Per-op hardware trace не получен.
- Режим полёта не включался. Отсутствие INTERNET у приложения само по себе не исключает сеть у системного сервиса; дополнительно проверены локальный runtime и отключённый server ASR.

Сырые локальные свидетельства: `artifacts/aicore-first-recognition.log`, `artifacts/hardware-check/`. В них нет пользовательских голосовых; в репозиторий они не включены. UI и smoke-тест не выдают аппаратную проверку одной конфигурации за автоматическое подтверждение на любом устройстве.

## Воспроизведение

```bash
./gradlew :app:assembleDebug :app:lintDebug
python3 tools/device_smoke.py --install --case speech --format opus --fixture artifacts/natural-fixture/sample.wav
python3 tools/device_smoke.py --case invalid
python3 tools/device_smoke.py --case silence
```

Первичная [документация ML Kit](https://developers.google.com/ml-kit/genai/speech-recognition/android).
