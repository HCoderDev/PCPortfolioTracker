import uuid
from datetime import datetime, timezone
from app.db import get_db, get_entity_and_next_pk, uuid_to_bytes, bytes_to_uuid
from app.utils.date_utils import core_data_timestamp_to_datetime, datetime_to_core_data_timestamp

APP_IDEA_STATUSES = ['Idea', 'Planned', 'In Progress', 'Implemented']
APP_IDEA_PRIORITIES = ['High', 'Medium', 'Low']
APP_IDEA_PRIORITY_RANK = {'High': 0, 'Medium': 1, 'Low': 2}
APP_IDEA_SUGGESTED_AREAS = [
    'General',
    'Dashboard',
    'Banking & FDs',
    'Assets',
    'Transactions',
    'CMP Updater',
    'Import / Export',
    'UI / UX',
]


def _normalize_status(val: str) -> str:
    v = (val or '').strip()
    return v if v in APP_IDEA_STATUSES else 'Idea'


def _normalize_priority(val: str) -> str:
    v = (val or '').strip()
    return v if v in APP_IDEA_PRIORITIES else 'Medium'


def _normalize_area(val: str) -> str:
    v = (val or '').strip()
    return v if v else 'General'


class AppIdeaRepository:
    @staticmethod
    def get_all() -> list:
        db = get_db()
        rows = db.execute("SELECT * FROM ZAPPIDEANOTE ORDER BY ZUPDATEDAT DESC, ZCREATEDAT DESC;").fetchall()
        mapped = [AppIdeaRepository._map_row(r) for r in rows]
        mapped.sort(
            key=lambda item: (
                0 if item['is_pinned'] else 1,
                1 if item['status'] == 'Implemented' else 0,
                APP_IDEA_PRIORITY_RANK.get(item['priority'], 1),
                -(item['updated_at'].timestamp() if item.get('updated_at') else 0.0),
            )
        )
        return mapped

    @staticmethod
    def get_by_id(idea_id: int) -> dict:
        db = get_db()
        row = db.execute("SELECT * FROM ZAPPIDEANOTE WHERE Z_PK = ?;", (int(idea_id),)).fetchone()
        return AppIdeaRepository._map_row(row) if row else None

    @staticmethod
    def create(data: dict) -> int:
        title = (data.get('title') or '').strip()
        if not title:
            raise ValueError("Title is required.")
        details = (data.get('details') or '').strip()
        area = _normalize_area(data.get('area'))
        status = _normalize_status(data.get('status'))
        priority = _normalize_priority(data.get('priority'))
        is_pinned = 1 if data.get('is_pinned') else 0

        now_dt = data.get('created_at') or datetime.now(timezone.utc)
        upd_dt = data.get('updated_at') or now_dt
        imp_dt = (data.get('implemented_at') or upd_dt) if status == 'Implemented' else None

        db = get_db()
        ent_id, new_pk = get_entity_and_next_pk("AppIdeaNote")
        uid_str = str(data.get('uuid') or uuid.uuid4())
        db.execute(
            """
            INSERT INTO ZAPPIDEANOTE (
                Z_PK, Z_ENT, Z_OPT, ZISPINNED, ZCREATEDAT, ZIMPLEMENTEDAT,
                ZUPDATEDAT, ZAREA, ZDETAILS, ZPRIORITYRAW, ZSTATUSRAW, ZTITLE, ZID
            ) VALUES (?, ?, 1, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
            """,
            (
                new_pk,
                ent_id,
                is_pinned,
                datetime_to_core_data_timestamp(now_dt),
                datetime_to_core_data_timestamp(imp_dt) if imp_dt else None,
                datetime_to_core_data_timestamp(upd_dt),
                area,
                details,
                priority,
                status,
                title,
                uuid_to_bytes(uid_str),
            ),
        )
        db.commit()
        return new_pk

    @staticmethod
    def update(idea_id: int, data: dict):
        existing = AppIdeaRepository.get_by_id(idea_id)
        if not existing:
            raise ValueError("App idea not found.")
        title = (data.get('title') or '').strip()
        if not title:
            raise ValueError("Title is required.")
        details = (data.get('details') or '').strip()
        area = _normalize_area(data.get('area'))
        status = _normalize_status(data.get('status'))
        priority = _normalize_priority(data.get('priority'))
        is_pinned = 1 if data.get('is_pinned') else 0

        now_dt = datetime.now(timezone.utc)
        if status == 'Implemented':
            imp_dt = existing.get('implemented_at') or now_dt
        else:
            imp_dt = None

        db = get_db()
        db.execute(
            """
            UPDATE ZAPPIDEANOTE
            SET ZTITLE = ?, ZDETAILS = ?, ZAREA = ?, ZSTATUSRAW = ?, ZPRIORITYRAW = ?,
                ZISPINNED = ?, ZUPDATEDAT = ?, ZIMPLEMENTEDAT = ?, Z_OPT = COALESCE(Z_OPT, 1) + 1
            WHERE Z_PK = ?;
            """,
            (
                title,
                details,
                area,
                status,
                priority,
                is_pinned,
                datetime_to_core_data_timestamp(now_dt),
                datetime_to_core_data_timestamp(imp_dt) if imp_dt else None,
                int(idea_id),
            ),
        )
        db.commit()

    @staticmethod
    def toggle_pin(idea_id: int) -> bool:
        existing = AppIdeaRepository.get_by_id(idea_id)
        if not existing:
            raise ValueError("App idea not found.")
        next_pinned = not existing['is_pinned']
        now_dt = datetime.now(timezone.utc)
        db = get_db()
        db.execute(
            "UPDATE ZAPPIDEANOTE SET ZISPINNED = ?, ZUPDATEDAT = ?, Z_OPT = COALESCE(Z_OPT, 1) + 1 WHERE Z_PK = ?;",
            (1 if next_pinned else 0, datetime_to_core_data_timestamp(now_dt), int(idea_id)),
        )
        db.commit()
        return next_pinned

    @staticmethod
    def set_status(idea_id: int, status: str) -> str:
        existing = AppIdeaRepository.get_by_id(idea_id)
        if not existing:
            raise ValueError("App idea not found.")
        resolved = _normalize_status(status)
        now_dt = datetime.now(timezone.utc)
        imp_dt = (existing.get('implemented_at') or now_dt) if resolved == 'Implemented' else None
        db = get_db()
        db.execute(
            """
            UPDATE ZAPPIDEANOTE
            SET ZSTATUSRAW = ?, ZUPDATEDAT = ?, ZIMPLEMENTEDAT = ?, Z_OPT = COALESCE(Z_OPT, 1) + 1
            WHERE Z_PK = ?;
            """,
            (
                resolved,
                datetime_to_core_data_timestamp(now_dt),
                datetime_to_core_data_timestamp(imp_dt) if imp_dt else None,
                int(idea_id),
            ),
        )
        db.commit()
        return resolved

    @staticmethod
    def delete(idea_id: int):
        db = get_db()
        db.execute("DELETE FROM ZAPPIDEANOTE WHERE Z_PK = ?;", (int(idea_id),))
        db.commit()

    @staticmethod
    def _map_row(r):
        if not r:
            return None
        d = dict(r)
        return {
            'id': d['Z_PK'],
            'uuid': bytes_to_uuid(d.get('ZID')) or '',
            'title': d.get('ZTITLE') or '',
            'details': d.get('ZDETAILS') or '',
            'area': _normalize_area(d.get('ZAREA')),
            'status': _normalize_status(d.get('ZSTATUSRAW')),
            'priority': _normalize_priority(d.get('ZPRIORITYRAW')),
            'is_pinned': bool(d.get('ZISPINNED')),
            'created_at': core_data_timestamp_to_datetime(d.get('ZCREATEDAT')),
            'updated_at': core_data_timestamp_to_datetime(d.get('ZUPDATEDAT')),
            'implemented_at': core_data_timestamp_to_datetime(d.get('ZIMPLEMENTEDAT')) if d.get('ZIMPLEMENTEDAT') is not None else None,
        }
