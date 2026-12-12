"""Exercise the real bootstrap against an offline Git mirror of the verified build input."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

SCRIPT = Path("scripts/library.sh").resolve()
PIN = "fbcca024bbd9c61d5fc2dd877355ce1823316638"
SOURCE = Path(os.environ.get("API_RESPONSE_CHECKOUT") or f".deps/{PIN}").resolve()
URL = "https://github.com/astudilloalex/java-shared-libraries.git"


class Bootstrap(unittest.TestCase):
    def setUp(self):
        workspace = tempfile.TemporaryDirectory()
        self.addCleanup(workspace.cleanup)
        self.root = Path(workspace.name)
        self.target = self.root / ".deps" / PIN
        self.env = dict(os.environ, GIT_CONFIG_COUNT="1", GIT_ALLOW_PROTOCOL="file",
                        GIT_CONFIG_KEY_0=f"url.{SOURCE.as_uri()}.insteadOf",
                        GIT_CONFIG_VALUE_0=URL, REAL_GIT=shutil.which("git"),
                        PATH=f"{self.root}:{os.environ['PATH']}")
        self.env.pop("API_RESPONSE_CHECKOUT", None)
        script = self.root / "git"
        script.write_text("""#!/usr/bin/env bash
set -eu
if [[ " $* " == *" fetch "* ]]; then
    echo fetch >> fetches
    case ${FAULT:-} in
        fail) exit 47 ;;
        interrupt) kill -TERM "$PPID"; exit 143 ;;
        kill) kill -KILL "$PPID"; exit 137 ;;
        delay) sleep .3 ;;
    esac
fi
"$REAL_GIT" "$@"
if [[ " $* " == *" checkout "* && ${FAULT:-} == wrong ]]; then
    "$REAL_GIT" -C "$2" -c user.name=Test -c user.email=test@example.org commit --allow-empty -qm wrong
fi
""")
        script.chmod(0o755)

    def invoke(self, success=True, **env):
        run = subprocess.run([SCRIPT], cwd=self.root, env=self.env | env,
                             capture_output=True, text=True, timeout=20)
        self.assertEqual(success, run.returncode == 0, run.stderr)
        return run

    def head(self):
        return subprocess.check_output(["git", "-C", self.target, "rev-parse", "HEAD"], text=True).strip()

    def assert_clean(self):
        self.assertFalse(self.target.exists())
        if self.target.parent.exists():
            self.assertFalse([p for p in self.target.parent.iterdir() if p.is_dir()])

    def test_initial_and_repeated_download(self):
        self.invoke()
        self.assertEqual(PIN, self.head())
        self.invoke(FAULT="fail")
        self.assertEqual("fetch\n", (self.root/"fetches").read_text())

    def test_failed_fetch_and_retry(self):
        self.invoke(False, FAULT="fail")
        self.invoke()
        self.assertEqual(PIN, self.head())

    def test_interruption_cleanup(self):
        self.invoke(False, FAULT="interrupt")
        self.assert_clean()
        self.invoke()

    def test_sigkill_recovers_and_reclaims_only_own_stage(self):
        self.invoke(False, FAULT="kill")
        unrelated = self.target.parent/"other-checkout"
        unrelated.mkdir()
        self.invoke()
        self.assertEqual({unrelated, self.target}, set(self.target.parent.iterdir()))
        self.assertEqual(PIN, self.head())

    def test_incomplete_managed_checkout(self):
        subprocess.check_call(["git", "init", "-q", self.target])
        self.invoke()
        self.assertEqual(PIN, self.head())

    def test_missing_head_inside_parent_worktree(self):
        subprocess.check_call(["git", "init", "-q", self.root])
        subprocess.check_call(["git", "-C", self.root, "-c", "user.name=Test",
                               "-c", "user.email=test@example.org", "commit", "-qm", "parent", "--allow-empty"])
        (self.target/".git").mkdir(parents=True)
        self.invoke()
        self.assertEqual(PIN, self.head())

    def test_wrong_fetch_is_never_published(self):
        self.invoke(False, FAULT="wrong")
        self.assert_clean()

    def test_existing_wrong_revision_and_dirty_checkout_are_preserved(self):
        self.invoke()
        change = self.target / "local-file"
        change.write_text("preserve")
        self.invoke(False)
        self.invoke(False, API_RESPONSE_CHECKOUT=self.target)
        self.assertEqual("preserve", change.read_text())
        subprocess.check_call(["git", "-C", self.target, "add", "local-file"])
        subprocess.check_call(["git", "-C", self.target, "-c", "user.name=Test",
                               "-c", "user.email=test@example.org", "commit", "-qm", "different"])
        wrong = self.head()
        self.invoke(False)
        self.invoke(False, API_RESPONSE_CHECKOUT=self.target)
        self.assertEqual(wrong, self.head())

    def test_explicit_checkout_never_repaired(self):
        supplied = self.root / "supplied"
        subprocess.check_call(["git", "init", "-q", supplied])
        self.invoke(False, API_RESPONSE_CHECKOUT=supplied)
        self.assertFalse((supplied/".git/FETCH_HEAD").exists())
        self.invoke(API_RESPONSE_CHECKOUT=SOURCE)
        self.assertFalse(self.target.exists())

    def test_concurrent_workers_share_one_verified_download(self):
        first = subprocess.Popen([SCRIPT], cwd=self.root, env=self.env | {"FAULT": "delay"})
        try:
            self.invoke()
        finally:
            result = first.wait(timeout=20)
        self.assertEqual(0, result)
        self.assertEqual(PIN, self.head())
        self.assertEqual("fetch\n", (self.root/"fetches").read_text())


if __name__ == "__main__":
    unittest.main()
