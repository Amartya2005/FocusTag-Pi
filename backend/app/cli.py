"""Operator CLI: python -m app.cli <command>"""
from __future__ import annotations

import argparse
import getpass
import json
import sys
from pathlib import Path

from sqlalchemy import select


def _init():
    from .db import Base, db
    if db.engine is None:
        db.init()
    Base.metadata.create_all(db.engine)
    return db


def create_admin(args: argparse.Namespace) -> None:
    from . import security
    from .db import write_tx
    from .models import AdminUser, Role
    from .services import audit
    _init()
    pw = args.password or getpass.getpass("Password (min 10 chars): ")
    if len(pw) < 10:
        sys.exit("Password must be at least 10 characters")
    with write_tx() as s:
        if s.scalars(select(AdminUser).where(AdminUser.username == args.username)).first():
            sys.exit("User exists")
        u = AdminUser(username=args.username, password_hash=security.hash_password(pw), role=args.role)
        s.add(u)
        s.flush()
        audit.record(s, audit.Actor("SYSTEM", None, "cli"), "ADMIN_USER_CREATED", entity_type="admin_user",
                     entity_id=u.id, after={"username": u.username, "role": u.role})
    print(f"Created {args.role} '{args.username}'")


def seed_demo(args: argparse.Namespace) -> None:
    """Appendix A example: Classroom 1 + Library, two readers, demo students.
    Prints reader secrets once so the simulator / ESP32 can be provisioned."""
    from . import security
    from .db import write_tx
    from .models import Reader, Zone
    from .services import audit, enrollment, policy
    _init()
    actor = audit.Actor("SYSTEM", None, "seed")
    out: dict = {"readers": {}, "students": []}
    with write_tx() as s:
        if s.scalars(select(Zone)).first():
            sys.exit("Database already has zones; seed is for empty databases only")
        defs = [
            ("policy-classroom-01", "Classroom Focus",
             [("com.google.android.youtube", "YouTube"), ("com.whatsapp", "WhatsApp"),
              ("com.instagram.android", "Instagram")]),
            ("policy-library", "Library Study", [("com.whatsapp", "WhatsApp"), ("com.instagram.android", "Instagram")]),
            ("policy-lab", "Computer Lab", [("com.instagram.android", "Instagram")]),
        ]
        for pid, name, pkgs in defs:
            policy.create_policy(s, actor, name=name, policy_id=pid,
                                 packages=[{"package_name": p, "display_name": d} for p, d in pkgs])
            policy.publish(s, actor, pid)
        zones = [("zone-classroom-01", "CLASSROOM-01", "Classroom 1", "policy-classroom-01", "reader-classroom-01"),
                 ("zone-library", "LIBRARY", "Library", "policy-library", "reader-library-01"),
                 ("zone-lab-01", "LAB-01", "Computer Lab", "policy-lab", "reader-lab-01")]
        for zid, code, name, pid, rid in zones:
            s.add(Zone(id=zid, zone_code=code, name=name, policy_id=pid))
            s.flush()
            secret = security.new_token(32)
            s.add(Reader(id=rid, zone_id=zid, label=f"{name} entry", secret_hash=security.hash_token(secret)))
            out["readers"][rid] = secret
        for i, (code, name) in enumerate([("STU-1001", "Asha Rao"), ("STU-1002", "Ben Thomas"),
                                          ("STU-1003", "Chitra Iyer")], start=1):
            st = enrollment.create_student(s, actor, code, name)
            uid = f"04A1B2C3D4E5{i:02d}"
            enrollment.register_card(s, actor, st.id, raw_credential=uid)
            out["students"].append({"id": st.id, "code": code, "name": name, "demo_card_uid": uid})
    path = Path(args.out)
    path.write_text(json.dumps(out, indent=2))
    path.chmod(0o600)
    print(f"Seeded demo data. Reader secrets + demo card UIDs written to {path} (keep private).")


def backup_now(args: argparse.Namespace) -> None:
    from .services import backup
    _init()
    print(json.dumps(backup.run_backup(), indent=2))


def restore(args: argparse.Namespace) -> None:
    from .services import backup
    print(json.dumps(backup.restore(Path(args.file)), indent=2))
    print("Restore complete. Start the service; connected phones will reconcile to the latest desired state.")


def main() -> None:
    p = argparse.ArgumentParser(prog="focustag")
    sub = p.add_subparsers(required=True)
    a = sub.add_parser("create-admin")
    a.add_argument("username")
    a.add_argument("--role", default="SUPER_ADMIN", choices=["SUPER_ADMIN", "OPERATOR", "VIEWER"])
    a.add_argument("--password")
    a.set_defaults(fn=create_admin)
    d = sub.add_parser("seed-demo")
    d.add_argument("--out", default="data/demo-secrets.json")
    d.set_defaults(fn=seed_demo)
    b = sub.add_parser("backup")
    b.set_defaults(fn=backup_now)
    r = sub.add_parser("restore")
    r.add_argument("file")
    r.set_defaults(fn=restore)
    args = p.parse_args()
    args.fn(args)


if __name__ == "__main__":
    main()
