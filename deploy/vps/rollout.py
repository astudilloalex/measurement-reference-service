"""Install a tested image with rootless Podman. The host owns the networks and PostgreSQL."""
import fcntl
from http.client import HTTPConnection, HTTPException
import json
import os
from pathlib import Path
import platform
import re
import signal
import subprocess
import sys
import tempfile
import uuid
from urllib.parse import urlsplit

import config

APP = config.APP
SERVICE = APP + ".service"
IMAGE = r"ghcr\.io/astudilloalex/measurement-reference-service@sha256:[a-f0-9]{64}"
SETTINGS = Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config") / "containers"
PORTS = {"8080/tcp": [{"HostIp": "127.0.0.1", "HostPort": "8085"}]}


def run(*args, **options):
    # Never relay Podman inspection data, database diagnostics or environment values.
    return subprocess.run(args, check=options.pop("check", True), capture_output=True, text=True,
                          timeout=options.pop("timeout", 30), **options).stdout.strip()


def inspect(kind, name):
    return json.loads(run("podman", kind, "inspect", name))[0]


def postgres_network(database):
    names = inspect("container", database)["NetworkSettings"]["Networks"]
    matches = {"postgresql", "systemd-postgresql"}.intersection(names)
    if len(matches) != 1:
        raise ValueError("PostgreSQL network mismatch")
    return matches.pop()


def check_database(database, values):
    # Localhost may use trust authentication inside the PostgreSQL container.
    host = urlsplit(values["DB_REACTIVE_URL"]).hostname
    checks = {"FLYWAY_DB": Path(__file__).with_name("preflight.sql").read_text(),
              "DB": "SELECT current_user = 'measurement_reference_runtime';"}
    for key, sql in checks.items():
        env = dict(os.environ, PGPASSWORD=values[key + "_PASSWORD"])
        result = run("podman", "exec", "-i", "--env", "PGPASSWORD", database,
                     "psql", "-XqAtw", "-v", "ON_ERROR_STOP=1", "-h", host,
                     "-U", values[key + "_USERNAME"], "-d", "measurement_reference_service",
                     input=sql, env=env)
        if result != "t":
            raise ValueError("Invalid database privileges")


def pull(image):
    auth = SETTINGS / "auth.json"
    options = []
    if auth.exists():
        config.private_file(auth)
        options = ["--authfile", str(auth)]
    run("podman", "pull", *options, image, timeout=300)
    return inspect("image", image)["Id"]


def probe():
    headers = {"Process-Id": str(uuid.uuid4()), "User-Id": "measurement-deployment"}
    http = HTTPConnection("127.0.0.1", 8085, timeout=5)
    try:
        http.request("GET", "/api/v1/measurement-units/resolve?system=CORE&code=KG", headers=headers)
        response = http.getresponse()
        if response.status != 200 or response.getheader("Process-Id") != headers["Process-Id"]:
            raise ValueError("Unexpected API response")
        data = json.loads(response.read(65536))
        if data["code"] != "MEASUREMENT_UNIT_RESOLVED" or data["data"]["preferredCoreCode"] != "KGM":
            raise ValueError("Unexpected catalog result")
    finally:
        http.close()


def verify(expected_id, network):
    container = inspect("container", APP)
    if container["Image"].removeprefix("sha256:") != expected_id.removeprefix("sha256:"):
        raise ValueError("Unexpected image")
    settings = container["NetworkSettings"]
    if set(settings["Networks"]) not in ({"internal-services", network}, {"systemd-internal-services", network}):
        raise ValueError("Unexpected service networks")
    if {k: v for k, v in settings["Ports"].items() if v} != PORTS:
        raise ValueError("Unexpected ports")
    run("podman", "exec", APP, "/bin/bash", "/app/ready.sh")
    probe()
    run("systemctl", "--user", "is-active", "--quiet", SERVICE)


def install(path, content):
    if content is None:
        path.unlink(missing_ok=True)
        return
    path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as stream:
        temp = Path(stream.name)
        try:
            stream.write(content)
            stream.flush()
            os.replace(temp, path)
        finally:
            temp.unlink(missing_ok=True)


def previous(path):
    if not path.exists() and not path.is_symlink():
        return None
    config.private_file(path)
    return path.read_bytes()


def restart():
    run("systemctl", "--user", "daemon-reload")
    run("systemctl", "--user", "restart", SERVICE, timeout=330)


def restore(files, unit):
    # A failed first start can leave no generated service to stop.
    run("systemctl", "--user", "stop", SERVICE, timeout=60, check=False)
    for path, data in files.items():
        install(path, data)
    if files[unit] is None:
        run("systemctl", "--user", "daemon-reload")
    else:
        restart()
        run("podman", "exec", APP, "/bin/bash", "/app/ready.sh")


def switch(files, unit, expected_id, network):
    old = {path: previous(path) for path in files}
    try:
        for path, data in files.items():
            install(path, data)
        restart()
        verify(expected_id, network)
    except BaseException:
        print("Activation failed. Restoring the previous deployment.", file=sys.stderr)
        try:
            restore(old, unit)
        except BaseException:
            backup = Path(tempfile.mkdtemp(prefix="recovery-", dir=Path.home() / ".local/share" / APP))
            for path, data in old.items():
                install(backup / path.name, data)
            print("Rollback failed. Private recovery directory:", backup, file=sys.stderr)
        raise


def render(stage, image):
    content = (stage / (APP + ".container")).read_text()
    original = "Image=localhost/" + APP + ":1.0.0-native"
    if content.count(original) != 1:
        raise ValueError("Unexpected Quadlet template")
    return content.replace(original, "Image=" + image).encode()


def deploy(stage, image, database):
    if not re.fullmatch(IMAGE, image) or not re.fullmatch("[a-zA-Z0-9][a-zA-Z0-9_.-]*", database):
        raise ValueError("Invalid deployment target")
    if platform.machine() not in ("x86_64", "amd64"):
        raise ValueError("Expected Linux AMD64")
    env = Path.home() / "deployment/env" / (APP + ".env")
    unit = SETTINGS / "systemd" / (APP + ".container")
    incoming = stage / env.name
    config.private_file(incoming)
    values = config.validate(config.parse(incoming))
    files = {env: incoming.read_bytes(), unit: render(stage, image)}
    state = Path.home() / ".local/share" / APP
    state.mkdir(parents=True, exist_ok=True, mode=0o700)
    with (state / "deploy.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        print("Checking PostgreSQL network, both logins and database privileges.", flush=True)
        network = postgres_network(database)
        check_database(database, values)
        print("Pulling the verified image before activation.", flush=True)
        image_id = pull(image)
        switch(files, unit, image_id, network)


def interrupted(*_):
    raise InterruptedError("Interrupted deployment")


if __name__ == "__main__":
    os.umask(0o077)
    os.environ.setdefault("XDG_RUNTIME_DIR", f"/run/user/{os.getuid()}")
    os.environ.setdefault("DBUS_SESSION_BUS_ADDRESS", "unix:path=" + os.environ["XDG_RUNTIME_DIR"] + "/bus")
    for sig in (signal.SIGHUP, signal.SIGTERM):
        signal.signal(sig, interrupted)
    try:
        deploy(Path.cwd(), sys.argv[1], sys.argv[2])
    except (OSError, HTTPException, subprocess.SubprocessError, ValueError, KeyError, IndexError, TypeError):
        sys.exit("Delivery failed. Inspect the private service journal and deployment prerequisites.")
    print("Measurement Reference Service is ready on localhost:8085.")
