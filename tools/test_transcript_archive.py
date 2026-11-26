import importlib.util
from pathlib import Path
import tempfile
import unittest

path = Path(__file__).resolve().parents[1] / 'ayugram/transcript_archive.py'
spec = importlib.util.spec_from_file_location('transcript_archive_test', path)
module = importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)

class ArchiveTest(unittest.TestCase):
    def test_original_survives_restart_and_multiple_edits(self):
        with tempfile.TemporaryDirectory() as root:
            archive = module.TranscriptArchive(root)
            key=(123, -345, 17)
            archive.remember(key, 'исходная расшифровка')
            archive.remember(key, 'исходная расшифровка', 'Нормализованный текст.')
            archive=module.TranscriptArchive(root)
            archive.remember(key, 'Нормализованный текст.', 'Перефразированный текст.')
            self.assertEqual(archive.read(key,'Перефразированный текст.')['original'], 'исходная расшифровка')
            self.assertEqual(archive.read(key,'исходная расшифровка')['original'], 'исходная расшифровка')

    def test_account_message_and_unrelated_content_are_isolated(self):
        with tempfile.TemporaryDirectory() as root:
            archive=module.TranscriptArchive(root)
            archive.remember((123,-345,17),'Старый текст','Новый текст')
            for key,text in [((124,-345,17),'Новый текст'),((123,-346,17),'Новый текст'),((123,-345,18),'Новый текст'),((123,-345,17),'Другая расшифровка')]:
                self.assertIsNone(archive.read(key,text))

    def test_corrupt_or_reset_backup_does_not_restore_wrong_original(self):
        with tempfile.TemporaryDirectory() as root:
            archive=module.TranscriptArchive(root)
            key=(123,-345,17)
            archive.remember(key,'оригинал')
            Path(archive._path(key)).write_text('{bad json')
            self.assertIsNone(archive.read(key,'оригинал'))
            archive.remember(key,'новый оригинал','новый вариант')
            self.assertEqual(archive.read(key,'новый вариант')['original'],'новый оригинал')
            archive.discard(key)
            self.assertIsNone(archive.read(key,'новый вариант'))

if __name__=='__main__': unittest.main()
