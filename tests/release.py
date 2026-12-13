"""Exercise release safeguards without network access or a VPS."""
import os
import subprocess
import sys
import tempfile
import unittest
from unittest import mock
from pathlib import Path


class ReleaseImage(unittest.TestCase):
    def test_native_release_builds_one_compatible_image_for_both_versions(self):
        script = Path("scripts/native.sh").read_text()
        self.assertIn("-Dquarkus.native.march=compatibility", script)
        self.assertIn("org.opencontainers.image.revision=", script)
        self.assertIn("for version in 18 19", script)
        self.assertIn('POSTGRES_VERSION=$version ./scripts/rollback.sh native "$image"', script)
        self.assertIn('docker tag "$2" "$name:$mode"', Path("scripts/rollback.sh").read_text())


APP = "measurement-reference-service"
VPS = Path("deploy/vps").resolve()
IMAGE = "ghcr.io/astudilloalex/" + APP + "@sha256:" + "a" * 64
SECRETS = dict(DB_PASSWORD="test#$=runtime", FLYWAY_DB_PASSWORD="test-$migration;")


class ProductionConfig(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.file = Path(folder.name) / (APP + ".env")

    def render(self, **overrides):
        self.assertTrue((VPS / "config.py").exists(), "Missing production settings renderer")
        values = {**SECRETS, "UNRELATED_KEY": "omit-me", **overrides}
        result = subprocess.run([sys.executable, "-B", VPS / "config.py", self.file],
                                env=values, text=True, capture_output=True)
        for value in SECRETS.values():
            self.assertNotIn(value, result.stdout + result.stderr)
        return result

    def test_six_values_and_private_mode(self):
        result = self.render()
        self.assertEqual(0, result.returncode, result.stderr)
        expected = Path("deploy", self.file.name + ".example").read_text()
        for key, value in SECRETS.items():
            expected = expected.replace("\n" + key + "=\n", "\n" + key + "=" + value + "\n")
        self.assertEqual(expected, self.file.read_text())
        self.assertEqual(0o600, self.file.stat().st_mode & 0o777)
        self.assertNotEqual(0, self.render().returncode)

    def test_pair_custom_private_urls(self):
        url = "postgresql://db-prod:5432/measurement_reference_service"
        result = self.render(DB_REACTIVE_URL=url, DB_JDBC_URL="jdbc:" + url)
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("DB_JDBC_URL=jdbc:" + url + "\n", self.file.read_text())

    def test_reject_unsafe_configuration_before_writing(self):
        for overrides in (dict(DB_USERNAME="postgres"), dict(FLYWAY_DB_USERNAME="other"),
                          dict(DB_PASSWORD=""), dict(FLYWAY_DB_PASSWORD="   "),
                          dict(DB_PASSWORD=SECRETS["FLYWAY_DB_PASSWORD"]),
                          dict(DB_PASSWORD="innocent\nINJECTED=true"),
                          dict(DB_JDBC_URL="jdbc:postgresql://other:5432/measurement_reference_service")):
            with self.subTest(keys=list(overrides)):
                self.assertNotEqual(0, self.render(**overrides).returncode)
                self.assertFalse(self.file.exists())
        for url in ("postgresql://localhost:5432/measurement_reference_service",
                    "postgresql://other:5432/other_database", "postgresql://host.example:5432/measurement_reference_service",
                    "postgresql://user@host:5432/measurement_reference_service"):
            self.assertNotEqual(0, self.render(DB_REACTIVE_URL=url, DB_JDBC_URL="jdbc:" + url).returncode)
            self.assertFalse(self.file.exists())


class Rollout(unittest.TestCase):
    def setUp(self):
        self.assertTrue((VPS / "rollout.py").exists(), "Missing transactional VPS installer")
        sys.path.insert(0, str(VPS))
        self.addCleanup(sys.path.pop, 0)
        import rollout
        self.module = rollout
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.stage = self.root / "stage"
        self.stage.mkdir()
        self.env = self.root / "deployment/env" / (APP + ".env")
        self.unit = self.root / ".config/containers/systemd" / (APP + ".container")
        self.template = (Path("deploy") / self.unit.name).read_bytes()
        (self.stage / self.unit.name).write_bytes(self.template)
        with mock.patch.dict(os.environ, SECRETS, clear=True):
            rollout.config.render(self.stage / self.env.name)
        self.calls = []
        self.mode = ""
        self.restart_count = 0
        self.patch("run", self.command)
        self.patch("probe", self.probe)
        self.patch("platform", mock.Mock(machine=lambda: "x86_64"))
        self.patch("SETTINGS", self.root / ".config/containers")
        home = mock.patch.object(Path, "home", return_value=self.root)
        home.start()
        self.addCleanup(home.stop)

    def patch(self, name, value):
        change = mock.patch.object(self.module, name, value)
        change.start()
        self.addCleanup(change.stop)

    def command(self, *args, **kwargs):
        self.calls.append(args)
        self.assertNotIn(SECRETS["DB_PASSWORD"], str(args))
        self.assertNotIn(SECRETS["FLYWAY_DB_PASSWORD"], str(args))
        if self.mode in args:
            raise RuntimeError("Simulated failure")
        if "restart" in args:
            self.assertEqual(APP + ".service", args[-1])
            self.restart_count += 1
            if self.mode == "activation" and self.restart_count == 1:
                raise RuntimeError("New service failed")
        if "psql" in args:
            self.assertIn("PGPASSWORD", args)
            self.assertEqual("postgresql", args[args.index("-h") + 1], "Exercise the private database connection")
            self.assertIn(kwargs["env"]["PGPASSWORD"], SECRETS.values())
            return "f" if self.mode == "permissions" else "t"
        if "inspect" in args:
            return self.inspection(args)
        return ""

    def inspection(self, args):
        if "image" in args:
            return '[{"Id":"image-id"}]'
        if args[-1] == "postgresql":
            return '[{"NetworkSettings":{"Networks":{"systemd-postgresql":{}}}}]'
        import json
        settings = {"Networks": {"internal-services": {}, "systemd-postgresql": {}},
                    "Ports": {"8080/tcp": [{"HostIp": "127.0.0.1", "HostPort": "8085"}]}}
        if self.mode == "public":
            settings["Ports"]["8080/tcp"][0]["HostIp"] = "0.0.0.0"
        if self.mode == "management":
            settings["Ports"]["9000/tcp"] = [{"HostIp": "127.0.0.1", "HostPort": "9000"}]
        return json.dumps([{"Image": "old" if self.mode == "stale" else "image-id",
                            "State": {"Running": True}, "NetworkSettings": settings}])

    def probe(self):
        if self.mode == "lookup":
            raise RuntimeError("Wrong catalog")

    def install(self, image=IMAGE, database="postgresql"):
        self.module.deploy(self.stage, image, database)

    def previous(self):
        for path in [self.unit, self.env]:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b"previous")
            path.chmod(0o600)

    def test_installs_one_digest_only_after_preflight_and_pull(self):
        self.install()
        self.assertIn("Image=" + IMAGE + "\n", self.unit.read_text())
        self.assertIn("PublishPort=127.0.0.1:8085:8080/tcp", self.unit.read_text())
        self.assertEqual(0o600, self.env.stat().st_mode & 0o777)
        self.assertEqual(0o600, self.unit.stat().st_mode & 0o777)
        self.assertEqual(1, self.restart_count)
        labels = [arg for args in self.calls for arg in args]
        self.assertLess(labels.index("psql"), labels.index("pull"))
        self.assertLess(labels.index("pull"), labels.index("restart"))
        self.assertIn(("podman", "healthcheck", "run", APP), self.calls)
        self.assertIn("is-active", labels)
        self.assertFalse(any(args[:2] == ("podman", "run") for args in self.calls))

    def test_bad_image_or_database_never_starts_rollout(self):
        for image in [IMAGE.replace("astudilloalex", "other"), IMAGE.split("@")[0] + ":latest"]:
            with self.assertRaises(ValueError):
                self.install(image)
        with self.assertRaises(ValueError):
            self.install(database="--privileged")
        (self.stage / self.env.name).chmod(0o644)
        with self.assertRaises(ValueError):
            self.install()
        self.assertEqual([], self.calls)

    def test_preflight_or_pull_failure_leaves_current_service_running(self):
        self.previous()
        for self.mode in ["permissions", "pull"]:
            with self.assertRaises((ValueError, RuntimeError)):
                self.install()
            self.assertFalse(any("systemctl" in args for args in self.calls))
            self.assertEqual(b"previous", self.unit.read_bytes())
            self.assertEqual(b"previous", self.env.read_bytes())

    def test_first_install_fails_closed(self):
        self.mode = "activation"
        with self.assertRaises(RuntimeError):
            self.install()
        self.assertFalse(self.unit.exists())
        self.assertFalse(self.env.exists())
        self.assertEqual(1, self.restart_count)
        self.assertIn(("systemctl", "--user", "stop", APP + ".service"), self.calls)

    def test_rollback_restores_both_files_and_restarts_previous_release(self):
        self.previous()
        for self.mode in ["activation", "stale", "public", "management", "lookup"]:
            with self.subTest(reason=self.mode), self.assertRaises((ValueError, RuntimeError)):
                self.restart_count = 0
                self.install()
            self.assertEqual(2, self.restart_count)
            self.assertEqual(("podman", "healthcheck", "run", APP), self.calls[-1])
            self.assertEqual(b"previous", self.unit.read_bytes())
            self.assertEqual(b"previous", self.env.read_bytes())


class HealthProbe(unittest.TestCase):
    def test_probe_verifies_headers_and_catalog_without_redirects(self):
        self.assertTrue((VPS / "rollout.py").exists(), "Missing deployed API check")
        sys.path.insert(0, str(VPS))
        self.addCleanup(sys.path.pop, 0)
        import rollout
        with mock.patch.object(rollout, "HTTPConnection") as connect:
            http = connect.return_value
            response = http.getresponse.return_value
            response.status = 200
            response.read.return_value = b'{"code":"MEASUREMENT_UNIT_RESOLVED","data":{"preferredCoreCode":"KGM"}}'
            response.getheader.side_effect = lambda key: http.request.call_args.kwargs["headers"][key]
            rollout.probe()
            self.assertEqual(("127.0.0.1", 8085), connect.call_args.args)
            self.assertIn("User-Id", http.request.call_args.kwargs["headers"])
            response.status = 302
            with self.assertRaises(ValueError):
                rollout.probe()
            response.status = 200
            response.read.return_value = b'{"code":"MEASUREMENT_UNIT_RESOLVED","data":{"preferredCoreCode":"GRM"}}'
            with self.assertRaises(ValueError):
                rollout.probe()


class Delivery(unittest.TestCase):
    def setUp(self):
        self.assertTrue((VPS / "deliver.sh").is_file(), "No production SSH transport")
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.tmp = Path(folder.name)
        client = self.tmp / "ssh"
        client.write_text("""#!/usr/bin/env python3
import os, sys, tarfile
from pathlib import Path
assert 'StrictHostKeyChecking=yes' in sys.argv and 'IdentitiesOnly=yes' in sys.argv
assert 'deployer@example.test' in sys.argv
key = Path(sys.argv[sys.argv.index('-i')+1])
assert key.stat().st_mode & 0o777 == 0o600 and key.read_text().strip() == 'private-key'
known = next(arg.split('=',1)[1] for arg in sys.argv if arg.startswith('UserKnownHostsFile='))
assert Path(known).read_text().strip() == 'verified-hosts'
assert not any(k in os.environ for k in ('DB_PASSWORD','FLYWAY_DB_PASSWORD','VPS_SSH_PRIVATE_KEY'))
assert not any(s in str(sys.argv) for s in ('test-$migration','test#$=runtime','private-key'))
with tarfile.open(fileobj=sys.stdin.buffer, mode='r|') as archive:
    files = {}
    for item in archive:
        assert item.isfile()
        files[item.name] = archive.extractfile(item).read()
assert set(files) == {'measurement-reference-service.env', 'measurement-reference-service.container',
                      'vps/rollout.py', 'vps/config.py', 'vps/preflight.sql'}
assert b'test#$=runtime' in files['measurement-reference-service.env']
assert 'python3 -B vps/rollout.py' in sys.argv[-1]
print('delivery verified')
sys.exit(int(os.environ.get('SSH_EXIT', 0)))
""")
        client.chmod(0o700)

    def deliver(self, **extra):
        env = dict(PATH=str(self.tmp) + os.pathsep + os.environ["PATH"], RUNNER_TEMP=str(self.tmp),
                   IMAGE_REFERENCE=IMAGE, VPS_HOST="example.test", VPS_USER="deployer",
                   VPS_SSH_KNOWN_HOSTS="verified-hosts", VPS_SSH_PRIVATE_KEY="private-key", **SECRETS)
        result = subprocess.run(["bash", VPS / "deliver.sh"], text=True, capture_output=True, env={**env, **extra})
        for secret in (*SECRETS.values(), "private-key"):
            self.assertNotIn(secret, result.stdout + result.stderr)
        self.assertEqual(["ssh"], os.listdir(self.tmp))
        return result

    def test_delivery_and_cleanup(self):
        self.assertEqual(0, self.deliver().returncode)
        result = self.deliver(SSH_EXIT="42")
        self.assertEqual(42, result.returncode)
        self.assertIn("delivery verified", result.stdout)

    def test_bad_inputs_never_reach_ssh(self):
        for options in [dict(VPS_USER="-oProxy"), dict(VPS_HOST="other;echo"), dict(VPS_SSH_KNOWN_HOSTS=""),
                        dict(IMAGE_REFERENCE="other:latest"), dict(POSTGRES_CONTAINER="db;echo"),
                        dict(DB_PASSWORD=SECRETS["FLYWAY_DB_PASSWORD"])]:
            with self.subTest(keys=list(options)):
                result = self.deliver(**options)
                self.assertNotEqual(0, result.returncode)
                self.assertNotIn("delivery verified", result.stdout)

    def test_default_build_runs_release_suite(self):
        self.assertIn("tests/release.py", Path("build.gradle.kts").read_text())


if __name__ == "__main__":
    unittest.main()
