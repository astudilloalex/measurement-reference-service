"""Prepare the six Podman settings without sourcing shell code or printing secrets."""
import os
from pathlib import Path
import re
import stat
import sys
from urllib.parse import urlsplit

APP = "measurement-reference-service"
TEMPLATE = Path(__file__).resolve().parents[1] / (APP + ".env.example")
ROLES = {"DB_USERNAME": "measurement_reference_runtime",
         "FLYWAY_DB_USERNAME": "measurement_reference_migration"}


def private_file(path):
    meta = path.lstat()
    if not stat.S_ISREG(meta.st_mode) or meta.st_uid != os.getuid() or meta.st_mode & 0o077:
        raise ValueError("Expected a private file owned by the deployment user")


def parse(path):
    values = {}
    for line in path.read_bytes().decode().splitlines():
        key, separator, value = line.partition("=")
        if not separator or key in values:
            raise ValueError("Invalid or duplicate environment entry")
        values[key] = value
    return values


def validate(values):
    if set(values) != set(ROLES) | {"DB_PASSWORD", "FLYWAY_DB_PASSWORD", "DB_REACTIVE_URL", "DB_JDBC_URL"}:
        raise ValueError("Unexpected environment keys")
    for key, value in values.items():
        if not value.isprintable() or not value or value.strip() != value:
            raise ValueError("Missing or unsafe setting for " + key)
    if not ROLES.items() <= values.items():
        raise ValueError("Unexpected Measurement database roles")
    if values["DB_PASSWORD"] == values["FLYWAY_DB_PASSWORD"]:
        raise ValueError("Runtime and migration secrets must differ")
    validate_urls(values)
    return values


def validate_urls(values):
    url = values["DB_REACTIVE_URL"]
    if not re.fullmatch(r"postgresql://[a-zA-Z0-9][a-zA-Z0-9_-]*:5432/measurement_reference_service", url):
        raise ValueError("Expected a private PostgreSQL alias and the Measurement database")
    host = urlsplit(url).hostname
    if host == "localhost" or host.isdecimal():
        raise ValueError("Use the PostgreSQL network alias")
    if values["DB_JDBC_URL"] != "jdbc:" + url:
        raise ValueError("Flyway and the API must target the same database")


def render(output):
    values = {key: os.getenv(key) or default for key, default in parse(TEMPLATE).items()}
    validate(values)
    fd = os.open(output, os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as stream:
        for key, value in values.items():
            stream.write(f"{key}={value}\n")


if __name__ == "__main__":
    try:
        render(Path(sys.argv[1]))
    except (ValueError, OSError):
        sys.exit("Cannot create private settings. Check both roles, URLs and distinct passwords.")
