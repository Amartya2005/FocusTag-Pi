"""Process-level settings (env vars). Runtime-tunable values live in the
`system_config` table instead so changes are versioned and audited (PRD 6.3)."""
from __future__ import annotations

import os
import secrets
from dataclasses import dataclass, field
from pathlib import Path


def _env_bool(name: str, default: bool) -> bool:
    v = os.environ.get(name)
    if v is None:
        return default
    return v.strip().lower() in {"1", "true", "yes", "on"}


@dataclass(frozen=True)
class Settings:
    data_dir: Path = field(default_factory=lambda: Path(os.environ.get("FOCUSTAG_DATA_DIR", "./data")).resolve())
    # Cookies are Secure unless explicitly running the plain-HTTP dev server.
    cookie_secure: bool = field(default_factory=lambda: _env_bool("FOCUSTAG_COOKIE_SECURE", True))
    dashboard_dist: Path = field(
        default_factory=lambda: Path(
            os.environ.get("FOCUSTAG_DASHBOARD_DIST", Path(__file__).resolve().parents[2] / "dashboard" / "dist")
        )
    )
    session_hours: int = field(default_factory=lambda: int(os.environ.get("FOCUSTAG_SESSION_HOURS", "12")))
    run_background_jobs: bool = field(default_factory=lambda: _env_bool("FOCUSTAG_JOBS", True))

    @property
    def db_path(self) -> Path:
        return self.data_dir / "focustag.db"

    @property
    def backup_dir(self) -> Path:
        return Path(os.environ.get("FOCUSTAG_BACKUP_DIR", self.data_dir / "backups"))

    @property
    def secrets_dir(self) -> Path:
        return self.data_dir / "secrets"


settings = Settings()


def ensure_dirs(s: Settings = settings) -> None:
    s.data_dir.mkdir(parents=True, exist_ok=True)
    s.secrets_dir.mkdir(parents=True, exist_ok=True)
    os.chmod(s.secrets_dir, 0o700)


def credential_pepper(s: Settings = settings) -> bytes:
    """Site secret used to turn raw card UIDs into opaque credential refs.
    Generated on first boot, kept out of git (data/ is ignored) and included
    in backups so a restore can still resolve enrolled cards."""
    ensure_dirs(s)
    p = s.secrets_dir / "credential_pepper"
    if not p.exists():
        p.write_bytes(secrets.token_bytes(32))
        os.chmod(p, 0o600)
    return p.read_bytes()
