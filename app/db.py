import sqlite3
import uuid
from flask import g, current_app
import os
from app.db_schema import ensure_schema

_MIGRATED_SIGNATURES = set()


def uuid_to_bytes(val) -> bytes:
    if val is None:
        return None
    if isinstance(val, bytes):
        return val
    if isinstance(val, uuid.UUID):
        return val.bytes
    return uuid.UUID(str(val)).bytes


def bytes_to_uuid(val) -> str:
    if val is None:
        return None
    if isinstance(val, bytes):
        return str(uuid.UUID(bytes=val))
    return str(val)


def get_db():
    if 'db' not in g:
        db_path = current_app.config['DATABASE_PATH']
        g.db = sqlite3.connect(db_path)
        g.db.row_factory = sqlite3.Row
        g.db.execute("PRAGMA foreign_keys = ON;")
        sig = (
            db_path,
            os.path.getmtime(db_path) if os.path.exists(db_path) else 0,
            os.path.getsize(db_path) if os.path.exists(db_path) else 0,
        )
        if sig not in _MIGRATED_SIGNATURES:
            ensure_schema(g.db)
            _MIGRATED_SIGNATURES.add(sig)
    return g.db

def close_db(e=None):
    db = g.pop('db', None)
    if db is not None:
        db.close()

def query_db(query, args=(), one=False):
    db = get_db()
    cur = db.execute(query, args)
    rv = cur.fetchall()
    cur.close()
    return (rv[0] if rv else None) if one else rv

def execute_db(query, args=()):
    db = get_db()
    cur = db.execute(query, args)
    db.commit()
    return cur.lastrowid

def get_entity_and_next_pk(entity_name: str) -> tuple:
    """Returns (Z_ENT, next_Z_PK) for a given Core Data entity and updates Z_PRIMARYKEY."""
    db = get_db()
    cur = db.execute("SELECT Z_ENT, Z_MAX FROM Z_PRIMARYKEY WHERE Z_NAME = ? OR Z_NAME = ?;", (entity_name, f"Z{entity_name.upper()}"))
    row = cur.fetchone()
    
    if not row:
        cur = db.execute("SELECT Z_ENT, Z_MAX FROM Z_PRIMARYKEY WHERE LOWER(Z_NAME) = LOWER(?);", (entity_name,))
        row = cur.fetchone()
        
    if row:
        ent_id = row['Z_ENT']
        current_max = row['Z_MAX'] or 0
        new_pk = current_max + 1
        db.execute("UPDATE Z_PRIMARYKEY SET Z_MAX = ? WHERE Z_ENT = ?;", (new_pk, ent_id))
        db.commit()
        return (ent_id, new_pk)
    else:
        table_name = f"Z{entity_name.upper()}" if not entity_name.startswith("Z") else entity_name
        cur = db.execute(f"SELECT MAX(Z_PK) as max_pk FROM '{table_name}';")
        row = cur.fetchone()
        max_pk = row['max_pk'] if row and row['max_pk'] else 0
        return (1, max_pk + 1)

def get_next_pk(entity_name: str) -> int:
    """Generates the next Z_PK for a given Core Data entity and updates Z_PRIMARYKEY."""
    _, new_pk = get_entity_and_next_pk(entity_name)
    return new_pk
