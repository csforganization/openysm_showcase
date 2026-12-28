"""Only compare our own temporary copies. No user instances are needed."""

import os
from pathlib import Path
import shutil
import tempfile
import unittest

from compare_backup import compare, CopyError


class BackupComparison(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.source = Path(folder.name) / "备份"
        self.copy = Path(folder.name) / "待升级"
        self.level = Path("Survival 2026")
        self.storage = self.level / "openysm_showcase_server"
        self.body = self.storage / "saved-looks/example.look"
        self.config = Path("config/openysm_showcase_server")
        self.client = Path("config/openysm_showcase_client")
        for name in [self.body, self.storage / "server-scope", self.level / "level.dat", "server.properties",
                     self.config / "keys/server_index", self.config / "public-models/private-file",
                     self.client / "preferences/server-appearances/private-file"]:
            path = self.source / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b"x" * 262144 + b"private-data")
        shutil.copytree(self.source, self.copy)

    def test_separate_client_and_world_with_transient_cache(self):
        for config in (self.config, self.client):
            (self.copy / config / "cache").mkdir()
        self.assertEqual(sum(compare(self.source, self.copy, self.level).values()), 6)
        self.assertEqual(sum(compare(self.source, self.copy).values()), 1)
        (self.copy / self.storage / "server-scope").unlink()
        with self.assertRaisesRegex(CopyError, "世界身份"):
            compare(self.source, self.copy, self.level)
        self.assertEqual(sum(compare(self.source, self.copy).values()), 1)

    def test_bad_copies_are_never_repaired_or_named(self):
        with (self.copy / self.body).open("r+b") as file:
            file.seek(-1, 2)
            file.write(b"x")
        with self.assertRaisesRegex(CopyError, "内容不一致"):
            compare(self.source, self.copy, self.level)
        self.assertNotEqual((self.copy / self.body).read_bytes(), (self.source / self.body).read_bytes())
        (self.copy / self.client / "preferences/server-appearances/private-file").unlink()
        with self.assertRaises(CopyError) as result:
            compare(self.source, self.copy)
        self.assertNotIn("private", str(result.exception))
        (self.copy / self.body).unlink()
        with self.assertRaisesRegex(CopyError, "文件清单不同"):
            compare(self.source, self.copy, self.level)
        self.assertFalse((self.copy / self.body).exists())

    def test_missing_settings_unverified_world_and_aliases(self):
        (self.source / "usercache.json").write_bytes(b"[]")
        with self.assertRaisesRegex(CopyError, "账号缓存"):
            compare(self.source, self.copy, self.level)
        for level in (self.source, Path("../world"), Path(".")):
            with self.assertRaisesRegex(CopyError, "相对路径"):
                compare(self.source, self.copy, level)
        with self.assertRaisesRegex(CopyError, "不同"):
            compare(self.source, self.source)

    def test_world_and_template_settings_are_optional_but_must_match(self):
        for folder, label in ((self.level / "serverconfig", "世界覆盖配置"), (Path("defaultconfigs"), "开服模板")):
            relative = folder / "openysm_showcase_server-server.toml"
            for root in (self.source, self.copy):
                (root / folder).mkdir()
            (self.source / relative).write_bytes(b"[showcase]\nAllowUploads=false\n")
            with self.assertRaisesRegex(CopyError, label):
                compare(self.source, self.copy, self.level)
            shutil.copyfile(self.source / relative, self.copy / relative)
            self.assertEqual(compare(self.source, self.copy, self.level)[label], 1)

    @unittest.skipIf(os.name == "nt", "Windows may require elevated privileges for symlinks")
    def test_instance_root_must_also_be_an_independent_directory(self):
        alias = self.copy.with_name("别名")
        alias.symlink_to(self.copy, target_is_directory=True)
        with self.assertRaisesRegex(CopyError, "存在链接"):
            compare(self.source, alias, self.level)

    def test_independent_files_with_identical_contents_and_cross_named_hardlink(self):
        # A complete-looking copy can still alias the backup under another name.
        path = self.copy / self.config / "public-models/private-file"
        path.unlink()
        path.hardlink_to(self.source / self.body)
        with self.assertRaisesRegex(CopyError, "同一文件"):
            compare(self.source, self.copy, self.level)
        path.unlink()
        shutil.copyfile(self.source / self.body, path)
        self.assertEqual(sum(compare(self.source, self.copy, self.level).values()), 6)

    @unittest.skipIf(os.name == "nt", "Windows may require elevated privileges for symlinks")
    def test_rejects_links_and_non_directory_ancestors(self):
        (self.copy / self.body).unlink()
        (self.copy / self.body).hardlink_to(self.source / self.body)
        with self.assertRaisesRegex(CopyError, "同一文件"):
            compare(self.source, self.copy, self.level)
        shutil.rmtree(self.copy / self.storage)
        (self.copy / self.storage).symlink_to(self.source / self.storage)
        with self.assertRaisesRegex(CopyError, "存在链接"):
            compare(self.source, self.copy, self.level)
        (self.copy / self.storage).unlink()
        (self.copy / self.storage).touch()
        with self.assertRaisesRegex(CopyError, "类型异常"):
            compare(self.source, self.copy, self.level)
