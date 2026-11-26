"""Host contract checks; Android binder, hooks and UI require device tests too."""
import importlib.machinery
import importlib.util
import pathlib
import sys
import types
import unittest
from unittest.mock import Mock

for name in ("base_plugin", "hook_utils", "android_utils", "java", "java.lang", "java.io",
             "android", "android.content", "android.os", "android.widget", "androidx", "androidx.core",
             "androidx.core.content", "org", "org.telegram", "org.telegram.messenger",
             "org.telegram.ui", "org.telegram.ui.Components"):
    module = types.ModuleType(name)
    module.__getattr__ = lambda key: Mock() if key != "__path__" else []
    sys.modules[name] = module
sys.modules["base_plugin"].BasePlugin = object
sys.modules["base_plugin"].MethodHook = object
sys.modules["java"].dynamic_proxy = lambda _: object
sys.modules["java"].jarray = lambda _: list
sys.modules["java.lang"].Boolean = bool
sys.modules["java.lang"].Long = int
sys.modules["android.os"].Message = type("JavaMessage", (), {})
sys.modules["android.os"].IBinder = type("JavaBinder", (), {})
path = pathlib.Path(__file__).resolve().parents[1] / "ayugram/local_voice.plugin"
loader = importlib.machinery.SourceFileLoader("local_voice_test", str(path))
spec = importlib.util.spec_from_loader(loader.name, loader)
plugin = importlib.util.module_from_spec(spec)
loader.exec_module(plugin)


class ContractTest(unittest.TestCase):
    def setUp(self):
        self.p = plugin.LocalVoicePlugin()
        self.p.active = True
        self.p.engine = Mock()
        self.p._archive = Mock()
        self.p.log = Mock()
        self.p._notice = Mock()
        self.p._toggle = Mock()
        self.p._notify = Mock()
        self.message = Mock(currentAccount=1)
        self.message.getId.return_value = 17
        self.message.getDialogId.return_value = -345
        self.message.isVoice.return_value = True
        self.message.isRoundVideo.return_value = False
        snapshot = dict(voiceTranscription=None, voiceTranscriptionId=0,
                        voiceTranscriptionFinal=False, voiceTranscriptionOpen=False,
                        voiceTranscriptionForce=False, ttl=0, ttl_seconds=0)
        self.message.messageOwner = types.SimpleNamespace(**snapshot)
        self.p.pending = dict(token="test-request-uuid", key=(1, -345, 17),
            message=self.message, user=123, service_uid=456, sequence=0, local_id=-77,
            snapshot=snapshot, remote=None, partials=0, operation="asr", engine="google_advanced")
        self.p._cleanup = Mock(side_effect=lambda p: setattr(self.p, "pending", None))
        self.data = dict(request_id="test-request-uuid", engine="google_advanced",
                         text="Привет", sequence=1)
        bundle = Mock()
        bundle.getString.side_effect = self.data.get
        bundle.getInt.side_effect = self.data.get
        self.event = Mock(sendingUid=456, what=103)
        self.event.getData.return_value = bundle
        plugin.UserConfig.getInstance.return_value.getClientUserId.return_value = 123
        plugin.TranscribeButton.finishTranscription.reset_mock()
        plugin.TranscribeButton.finishTranscription.return_value = True

    def assert_no_write(self):
        self.p._stream_event(self.event)
        plugin.TranscribeButton.finishTranscription.assert_not_called()
        self.p._toggle.assert_not_called()

    def test_final_written_once(self):
        self.p._stream_event(self.event)
        plugin.TranscribeButton.finishTranscription.assert_called_once_with(self.message, -77, "Привет")
        self.p._toggle.assert_called_once_with(self.message, True)
        self.assertIsNone(self.p.pending)
        self.p._stream_event(self.event)
        self.assertEqual(plugin.TranscribeButton.finishTranscription.call_count, 1)

    def test_partial_is_shown_without_database_write(self):
        self.event.what = 102
        self.assert_no_write()
        self.assertEqual(self.message.messageOwner.voiceTranscription, "Привет")
        self.assertFalse(self.message.messageOwner.voiceTranscriptionFinal)
        self.p._notify.assert_called_once_with(self.message, "Привет", False, -77)
        self.assertIsNotNone(self.p.pending)

    def test_cancel_restores_preview_without_writing_partial(self):
        self.event.what = 102
        self.p._stream_event(self.event)
        self.event.what = 105
        self.data["sequence"] = 2
        self.data["error"] = "CANCELLED"
        self.assert_no_write()
        self.assertIsNone(self.message.messageOwner.voiceTranscription)
        self.assertFalse(self.message.messageOwner.voiceTranscriptionOpen)
        self.assertIsNone(self.p.pending)

    def test_error_restores_preview(self):
        self.event.what = 104
        self.data["error"] = "BUSY"
        self.assert_no_write()
        self.assertIsNone(self.p.pending)

    def test_wrong_uid_ignored(self):
        self.event.sendingUid = 999
        self.assert_no_write()
        self.assertIsNotNone(self.p.pending)

    def test_wrong_nonce_ignored(self):
        self.data["request_id"] = "other-request"
        self.assert_no_write()
        self.assertIsNotNone(self.p.pending)

    def test_reused_account_slot_rejected(self):
        plugin.UserConfig.getInstance.return_value.getClientUserId.return_value = 999
        self.assert_no_write()
        self.assertIsNone(self.p.pending)

    def test_changed_message_rejected(self):
        self.message.getId.return_value = 18
        self.assert_no_write()

    def test_wrong_engine_rejected(self):
        self.data["engine"] = "cloud"
        self.assert_no_write()

    def test_duplicate_sequence_ignored(self):
        self.p.pending["sequence"] = 1
        self.assert_no_write()
        self.assertIsNotNone(self.p.pending)

    def test_empty_and_oversize_result_rejected(self):
        for text in (" ", "x" * 100_001):
            self.setUp()
            self.data["text"] = text
            self.assert_no_write()

    def test_unload_cancels_pending_and_rejects_late_result(self):
        self.p.on_plugin_unload()
        self.assert_no_write()
        self.assertIsNone(self.p.pending)

    def test_native_button_available_without_text(self):
        param = Mock(args=[self.message])
        self.p._local_available(param)
        param.setResult.assert_called_once_with(True)

    def test_other_media_unchanged(self):
        self.message.isVoice.return_value = False
        param = Mock(args=[self.message])
        self.p._local_available(param)
        param.setResult.assert_not_called()

    def test_missing_owner_or_inactive_unchanged(self):
        for message, active in [(None, True), (Mock(messageOwner=None), True), (self.message, False)]:
            self.p.active = active
            param = Mock(args=[message])
            self.p._local_available(param)
            param.setResult.assert_not_called()

    def test_native_tap_starts_embedded_engine(self):
        self.p.pending = None
        plugin.get_private_field.return_value.getMessageObject.return_value = self.message
        self.p._start = Mock()
        param = Mock()
        self.p._tap(param)
        param.setResult.assert_called_once_with(None)
        self.p._start.assert_called_once_with(self.message)

    def test_native_tap_cancels_active_request(self):
        plugin.get_private_field.return_value.getMessageObject.return_value = self.message
        self.p._tap(Mock())
        self.assertIsNone(self.p.pending)
        self.p._toggle.assert_not_called()

    def test_native_tap_toggles_final_text_without_asr(self):
        self.p.pending = None
        self.message.messageOwner.voiceTranscription = "Привет"
        self.message.messageOwner.voiceTranscriptionFinal = True
        self.message.messageOwner.voiceTranscriptionOpen = True
        plugin.get_private_field.return_value.getMessageObject.return_value = self.message
        self.p._start = Mock()
        self.p._tap(Mock())
        self.p._start.assert_not_called()
        self.p._toggle.assert_called_once_with(self.message, False)

    def test_proxy_reply_accepts_standard_and_ayugram_receiver(self):
        callback = Mock()
        proxy = plugin.StreamReply(callback)
        event = plugin.Message()
        self.assertTrue(proxy.handleMessage(event))
        self.assertTrue(proxy.handleMessage(object(), event))
        self.assertEqual(callback.call_count, 2)
        callback.assert_called_with(event)

    def test_proxy_timeout_accepts_extra_java_receiver(self):
        parent = Mock()
        plugin.StreamTimeout(parent, "token").run(object())
        parent._abort.assert_called_once()

    def test_cancel_calls_embedded_engine(self):
        self.p._abort("test-request-uuid", None)
        self.p.engine.cancel.assert_called_once_with("test-request-uuid")

    def test_model_download_is_not_written_as_transcript(self):
        self.event.what = 106
        self.assert_no_write()
        self.assertIsNotNone(self.p.pending)
        self.p._notice.assert_called_once()

    def test_round_video_has_native_button_and_starts(self):
        self.message.isVoice.return_value = False
        self.message.isRoundVideo.return_value = True
        param = Mock(args=[self.message])
        self.p._local_available(param)
        param.setResult.assert_called_once_with(True)
        self.p.pending = None
        self.p._start = Mock()
        plugin.get_private_field.return_value.getMessageObject.return_value = self.message
        self.p._tap(Mock())
        self.p._start.assert_called_once_with(self.message)

    def test_text_final_backs_up_original_before_committing(self):
        self.p.pending.update(operation="normalize", engine="google_nano_text")
        self.p.pending["snapshot"]["voiceTranscription"] = "привет"
        self.data["engine"] = "google_nano_text"
        self.p._stream_event(self.event)
        self.p._archive.return_value.remember.assert_called_once_with((123,-345,17), "привет", "Привет")
        plugin.TranscribeButton.finishTranscription.assert_called_once_with(self.message,-77,"Привет")
        self.p._archive.return_value.discard.assert_not_called()

    def test_text_failure_restores_previous_final_and_does_not_commit(self):
        self.p.pending.update(operation="summarize", engine="google_nano_text")
        self.p.pending["snapshot"].update(voiceTranscription="исходный текст", voiceTranscriptionFinal=True)
        self.data["engine"] = "google_nano_text"
        self.event.what = 102
        self.p._stream_event(self.event)
        self.event.what = 104
        self.data.update(sequence=2, error="TEXT_NUMBERS_CHANGED")
        self.assert_no_write()
        self.assertEqual(self.message.messageOwner.voiceTranscription,"исходный текст")
        self.assertTrue(self.message.messageOwner.voiceTranscriptionFinal)

    def test_restore_does_not_start_model(self):
        self.p.pending = None
        self.message.messageOwner.voiceTranscription="нормализованный текст"
        self.message.messageOwner.voiceTranscriptionFinal=True
        self.p._archive.return_value.read.return_value={"original":"исходный текст"}
        self.p._edit(self.message,"restore")
        plugin.TranscribeButton.finishTranscription.assert_called_once_with(self.message,0,"исходный текст")
        self.p.engine.edit.assert_not_called()

    def test_text_preview_loading_can_be_cancelled(self):
        self.p.pending.update(operation="normalize",engine="google_nano_text")
        self.message.messageOwner.voiceTranscriptionFinal=False
        param=Mock(args=[self.message])
        self.p._is_transcribing(param)
        param.setResult.assert_called_once_with(True)
        plugin.get_private_field.return_value.getMessageObject.return_value=self.message
        self.p._tap(Mock())
        self.p.engine.cancel.assert_called_once()

    def test_media_resolution_uses_cache_when_default_is_missing(self):
        self.message.messageOwner.attachPath=""
        missing=Mock()
        missing.isFile.return_value=False
        cached=Mock()
        cached.isFile.return_value=True
        cached.length.return_value=100
        loader=plugin.FileLoader.getInstance.return_value
        loader.getPathToMessage.side_effect=lambda *args: cached if len(args)==3 else missing
        self.assertIs(self.p._media_file(self.message),cached)
        loader.getPathToMessage.side_effect=None

    def test_empty_cached_file_is_not_recognized(self):
        self.message.messageOwner.attachPath=""
        empty=Mock()
        empty.isFile.return_value=True
        empty.length.return_value=0
        loader=plugin.FileLoader.getInstance.return_value
        loader.getPathToMessage.return_value=empty
        loader.getPathToAttach.return_value=empty
        self.assertIsNone(self.p._media_file(self.message))

    def test_round_layout_populates_native_open_state(self):
        self.message.isRoundVideo.return_value=True
        self.message.messageOwner.voiceTranscriptionOpen=True
        plugin.TranscribeButton.openVideoTranscription.reset_mock()
        self.p._round_layout(Mock(args=[self.message]))
        plugin.TranscribeButton.openVideoTranscription.assert_called_once_with(self.message)
        plugin.TranscribeButton.openVideoTranscription.reset_mock()
        self.message.messageOwner.voiceTranscriptionOpen=False
        self.p._round_layout(Mock(args=[self.message]))
        plugin.TranscribeButton.openVideoTranscription.assert_not_called()

    def test_final_text_is_not_marked_loading(self):
        self.message.messageOwner.voiceTranscriptionFinal = True
        param = Mock(args=[self.message])
        self.p._is_transcribing(param)
        param.setResult.assert_not_called()


if __name__ == "__main__":
    unittest.main()
