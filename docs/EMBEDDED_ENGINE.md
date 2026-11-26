# Google ASR внутри плагина

## Архитектура 0.4.x

`local_voice.plugin` содержит Python UI-хуки, загрузчик и Base64 ZIP с DEX Google SDK/адаптера. `tools/build_embedded_plugin.py` собирает один устанавливаемый `.plugin` из исходника и R8-оптимизированного `embedded` APK. APK служит только промежуточным контейнером сборки: на телефон он не устанавливается. Финальный плагин меньше 1 МБ; модель Gemini Nano в него не входит и обслуживается Google AICore.

При первом запросе архив проверяется SHA-256 и атомарно записывается в приватный `codeCacheDir/local_voice` AyuGram. Файл становится read-only до записи, как требует Android для dynamically loaded code. Повреждённый кэш восстанавливается из встроенных байтов. Загрузчик `DexClassLoader` использует boot parent, чтобы версии Kotlin, ML Kit и GMS плагина не смешивались с библиотеками клиента. Реестр загрузчиков по хэшу живёт в процессе Python и переживает reload плагина.

`MlKitContext.initializeIfNeeded(context, listOf(CommonComponentRegistrar()))` заменяет manifest/provider auto-init. Это SDK internal API, поэтому зависимость закреплена на проверенной версии. Через Python/Java границу проходят только framework-типы. `EmbeddedEngine.connect(Context)` возвращает Android `Messenger`; Kotlin engine остаётся внутри DEX. Это необходимо из-за кэша Java proxy в Chaquopy: два экземпляра одноимённого класса из разных загрузчиков дают `cannot create ... proxy from ... instance`. Ошибка воспроизведена в первых 0.4.0/0.4.1 после успешного первого probe.

Messenger здесь внутрипроцессный, Android Service/Activity/Intent/FileProvider не используются. Плагин передаёт путь к уже скачанному файлу в своём UID, nonce и reply Messenger. Команды: 1 start, 2 cancel, 3 close. Ответы: 101 accepted, 102 partial, 103 final, 104 error, 105 cancelled, 106 model download notice. Проверяются UID, nonce, sequence, аккаунт и сообщение. Partial остаётся в памяти, финал сохраняется штатным `TranscribeButton.finishTranscription`.

Google Advanced / ru-RU — единственный движок; облачного/Basic fallback нет. Если модель downloadable, SDK запрашивает её загрузку. Общий UI timeout 610 с отменяет запрос, включая загрузку. RECORD_AUDIO требуется SDK даже для файла; разрешение теперь выдаётся **AyuGram**, код микрофон не записывает. Плагин использует разрешения клиента, поэтому прежнее отсутствие INTERNET у companion больше не является свойством текущего пути. Сам плагин не делает сетевых запросов; системный Google runtime самостоятельно управляет моделью.

## Сборка и установка

```bash
./gradlew :embedded:assembleRelease
python3 tools/build_embedded_plugin.py
python3 tools/ayugram_deploy.py --install
```

Устанавливать нужно **собранный `artifacts/local_voice.plugin`**, а не одноимённый исходник из `ayugram/`. Скрипт по умолчанию берёт собранный файл. Нужен временно включённый development server, после установки его можно выключить. Single-file упаковка выбрана для существующего проверенного пути установки; Elyx тоже поддерживает бинарные assets, но для этого небольшого payload не требуется.

## Проверки

- Синтетический первый probe: 7 partials, 109 символов, 2473 мс внутри процесса AyuGram. Не использует companion.
- Повторная загрузка выявила конфликт Java proxy; исправление использует Messenger вместо возврата собственного Java объекта.
- `tools/embedded_probe.plugin`: success, missing file, invalid audio, cancel после partial, BUSY и recovery. Fixture берётся из `bridge-test/src/main/assets/sample.ogg`, реальные чаты не читаются.
- `tools/test_plugin_contract.py`: поток, привязка результата, отмена, финальная запись, хуки и Chaquopy callbacks. Эти тесты не заменяют телефон.
- Подтверждения последующих device-проверок и состояние миграции фиксируются в DEVLOG/PROJECT_STATE.

Воспроизведение синтетической серии при временно включённом dev server:

```bash
python3 tools/build_embedded_plugin.py --probe
python3 tools/ayugram_deploy.py --install --source artifacts/local_voice_embedded_probe.plugin --plugin-id local_voice_embedded_probe
adb logcat -d -v brief '[PyInvocationHandler]:D' LocalAsrEmbedded:I '*:S'
python3 tools/ayugram_deploy.py --remove --plugin-id local_voice_embedded_probe
```

Итоговый fresh-process прогон 0.4.3 после удаления companion: success 6 partials/1693 мс, missing 0 мс, invalid 16 мс, cancel после 1 partial/335 мс, recovery 6 partials/1833 мс; BUSY проверен в cancel-фазе. Пользователь ранее подтвердил реальное голосовое на 0.4.2: runtime 18 partials/5071 мс. Между ними 0.4.3 меняет только numeric error diagnostics.

В первом fresh-process прогоне 0.4.2 первый success прошёл, но cancel-фаза после invalid завершилась ошибкой SDK до partial. Серия отмечена FAIL и сохранена; конкретная причина не установлена. Последующие повторные серии и fresh-process 0.4.3 прошли. Не выдаём неповторившийся сбой за доказанно исправленную проблему; ошибок SDK автоматическими повторами не скрываем.

## Ограничения и откат

Системные Google AICore и speech services остаются обязательными. Это перенос нашего адаптера/SDK, не встраивание весов модели в Python и не изменение Samsung/Google пакетов. Наблюдавшийся QNN/HTP backend описан в GOOGLE_DEVICE_VALIDATION.md; публичный API не гарантирует NPU для каждой операции. Поведение после обновления клиента/SDK требует проверки.

Откат: установить/включить `dev.local.voice`, затем загрузить сохранённый `artifacts/local_voice-0.3.2.plugin` через `--source`. При удалении companion его диагностические настройки/файлы теряются, но модель AICore принадлежит Google runtime. Сохранённые расшифровки принадлежат кэшу AyuGram.

Источники: [Google Speech Recognition](https://developers.google.com/ml-kit/genai/speech-recognition/android), [DexClassLoader](https://developer.android.com/reference/dalvik/system/DexClassLoader), [development server](https://plugins.exteragram.app/docs/dev-server), [Elyx assets](https://plugins.exteragram.app/docs/elyx/assets). ML Kit init overload дополнительно проверен непосредственно в dependency JAR версии 18.11.0.
