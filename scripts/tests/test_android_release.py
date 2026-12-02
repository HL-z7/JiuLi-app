import importlib.util
from pathlib import Path
import unittest
from tempfile import TemporaryDirectory
from unittest.mock import patch

spec = importlib.util.spec_from_file_location("android_release", Path(__file__).parents[1] / "android_release.py")
release = importlib.util.module_from_spec(spec)
spec.loader.exec_module(release)


class VersionTests(unittest.TestCase):
    def test_version_strategy_and_android_code(self):
        self.assertEqual(release.version('versionCode = 10\nversionName = "0.10.0"'), ("0.10.0", 10))
        self.assertEqual(release.bump("0.10.9", "patch"), "0.10.10")
        self.assertEqual(release.bump("0.10.9", "minor"), "0.11.0")
        self.assertEqual(release.bump("0.10.9", "major"), "1.0.0")
        with self.assertRaises(ValueError):
            release.version('versionName = "not-a-version"')

    def test_release_body_contains_chinese_changes_without_pull_requests(self):
        history = ("feat: 内部描述\x1fRelease-Note: 框架运行时可以保存普通文件。\n"
                   "Release-Note: 保存冲突时保留修改稿。\n\x1e\n"
                   "fix(editor): 修正字号恢复\x1f\x1e\n"
                   "chore: 发布 v0.13.9\x1fRelease-Source: earlier\x1e")
        with patch.object(release, "git", side_effect=["v0.13.10\nv0.13.8\nv0.13.9", history]) as git:
            body = release.release_body("head", "v0.13.10", "abc")
        self.assertIn("## 更新内容", body)
        self.assertIn("- 框架运行时可以保存普通文件。", body)
        self.assertIn("- 保存冲突时保留修改稿。", body)
        self.assertIn("- 修复：修正字号恢复", body)
        self.assertNotIn("chore:", body)
        self.assertIn("v0.13.9...v0.13.10", body)
        self.assertEqual(git.call_args.args[-1], "v0.13.9..head")


class ReleaseSafetyTests(unittest.TestCase):
    def setUp(self):
        self.temp = TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.build = self.root / "build.gradle.kts"
        self.build.write_text('versionCode = 10\nversionName = "0.10.0"\n')
        self.output = self.root / "out"
        self.outputs = self.root / "github-output"
        for name, value in (("ROOT", self.root), ("BUILD", self.build), ("OUTPUT", self.output)):
            item = patch.object(release, name, value)
            item.start()
            self.addCleanup(item.stop)
        item = patch.dict(release.os.environ, {"GITHUB_REPOSITORY": release.REPO,
                          "GITHUB_OUTPUT": str(self.outputs), "RELEASE_BUMP": "auto"})
        item.start()
        self.addCleanup(item.stop)

    def fake_git(self, *args):
        if args == ("rev-parse", "HEAD"):
            return "source"
        if args == ("tag", "--list", "v*"):
            return "v0.10.0"
        if args[:3] == ("log", "-1", "--format=%B"):
            return "previous release"
        if args[:3] == ("rev-list", "-n", "1"):
            return "previous"
        if args[0] == "show":
            return 'versionCode = 10\nversionName = "0.10.0"'
        raise AssertionError(args)

    def test_existing_version_bumps_both_numbers(self):
        with patch.object(release, "git", side_effect=self.fake_git):
            release.prepare()
        self.assertEqual(release.version(self.build.read_text()), ("0.10.1", 11))
        self.assertIn("skip=false", self.outputs.read_text())

    def test_rejects_new_version_with_reused_android_code(self):
        self.build.write_text('versionCode = 10\nversionName = "0.11.0"')
        with patch.object(release, "git", side_effect=self.fake_git):
            with self.assertRaisesRegex(ValueError, "exceed"):
                release.prepare()
        self.assertFalse(self.output.exists())

    def test_published_retry_does_not_increment(self):
        def git(*args):
            if args[:3] == ("log", "-1", "--format=%B"):
                return "chore: release\n\nRelease-Source: source"
            return self.fake_git(*args)
        with patch.object(release, "git", side_effect=git), patch.object(release, "api", return_value={"draft": False}):
            release.prepare()
        self.assertIn("skip=true", self.outputs.read_text())
        self.assertEqual(release.version(self.build.read_text()), ("0.10.0", 10))

    def test_draft_retry_reuses_tagged_commit(self):
        def git(*args):
            if args == ("rev-parse", "HEAD"):
                return "source" if not calls else "previous"
            if args[:2] == ("checkout", "--detach"):
                calls.append(args)
                return ""
            if args[:3] == ("log", "-1", "--format=%B"):
                return "chore: release\n\nRelease-Source: source"
            return self.fake_git(*args)
        calls = []
        with patch.object(release, "git", side_effect=git), patch.object(release, "api", return_value={"draft": True}):
            release.prepare()
        data = release.json.loads((self.output / "version.json").read_text())
        self.assertTrue(data["reuse"])
        self.assertEqual(data["version_code"], 10)
        self.assertEqual(calls, [("checkout", "--detach", "v0.10.0")])

    def test_refuses_another_repository(self):
        with patch.dict(release.os.environ, {"GITHUB_REPOSITORY": "someone/else"}):
            with self.assertRaisesRegex(ValueError, "restricted"):
                release.prepare()

    def test_concurrent_main_update_cannot_publish(self):
        self.output.mkdir()
        (self.output / "version.json").write_text(release.json.dumps({
            "version": "0.10.1", "source_sha": "source", "tag": "v0.10.1", "reuse": False,
            "changed": True,
        }))
        apk = self.root / "app/build/outputs/apk/release/app-release.apk"
        apk.parent.mkdir(parents=True)
        apk.write_bytes(b"fixture")
        with patch.object(release, "git", return_value="newer refs/heads/main") as git, patch.object(release, "api") as api:
            with self.assertRaisesRegex(RuntimeError, "advanced"):
                release.publish()
        api.assert_not_called()
        self.assertFalse(any(call.args[0] in ("commit", "push", "tag") for call in git.call_args_list))


if __name__ == "__main__":
    unittest.main()
