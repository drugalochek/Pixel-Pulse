"""SQLite-хранилище: склад, правила, заказы, сообщения, журнал."""
from __future__ import annotations

import os
import sqlite3
import threading
import time
from contextlib import contextmanager

SCHEMA = """
CREATE TABLE IF NOT EXISTS rules (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    enabled INTEGER NOT NULL DEFAULT 1,
    trigger TEXT NOT NULL,
    match TEXT NOT NULL DEFAULT 'contains',      -- exact | contains | regex
    response TEXT NOT NULL,
    hits INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS lots (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    enabled INTEGER NOT NULL DEFAULT 1,
    name TEXT NOT NULL,                          -- название для панели
    match TEXT NOT NULL,                         -- часть названия лота на FunPay
    template TEXT NOT NULL,
    per_order INTEGER NOT NULL DEFAULT 0,        -- 1 = всегда 1 шт., 0 = сколько купили
    low_stock INTEGER NOT NULL DEFAULT 3,
    delivered INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS stock (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    lot_id INTEGER NOT NULL REFERENCES lots(id) ON DELETE CASCADE,
    item TEXT NOT NULL,
    added_at REAL NOT NULL
);
CREATE INDEX IF NOT EXISTS stock_lot ON stock(lot_id, id);
CREATE TABLE IF NOT EXISTS orders (
    id TEXT PRIMARY KEY,
    description TEXT,
    price REAL NOT NULL DEFAULT 0,
    amount INTEGER NOT NULL DEFAULT 1,
    buyer TEXT,
    buyer_id INTEGER,
    status TEXT NOT NULL DEFAULT 'paid',         -- paid | closed | refunded
    created_at REAL NOT NULL,
    delivered INTEGER NOT NULL DEFAULT 0,        -- 0 нет, 1 выдан, -1 нет на складе / ошибка
    delivered_items TEXT,
    lot_id INTEGER
);
CREATE INDEX IF NOT EXISTS orders_time ON orders(created_at);
CREATE TABLE IF NOT EXISTS messages (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    chat_id TEXT NOT NULL,
    chat_name TEXT,
    author TEXT,
    mine INTEGER NOT NULL DEFAULT 0,
    by_bot INTEGER NOT NULL DEFAULT 0,
    text TEXT,
    ts REAL NOT NULL
);
CREATE INDEX IF NOT EXISTS messages_chat ON messages(chat_id, id);
CREATE TABLE IF NOT EXISTS greeted (
    chat_id TEXT PRIMARY KEY,
    ts REAL NOT NULL
);
CREATE TABLE IF NOT EXISTS events (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    ts REAL NOT NULL,
    level TEXT NOT NULL,                         -- info | ok | warn | error
    kind TEXT NOT NULL,
    text TEXT NOT NULL
);
"""


class DB:
    def __init__(self, path: str):
        self.path = path
        if path != ":memory:":
            os.makedirs(os.path.dirname(os.path.abspath(path)), exist_ok=True)
        self._lock = threading.RLock()
        self._conn = sqlite3.connect(path, check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._conn.execute("PRAGMA foreign_keys = ON")
        self._conn.execute("PRAGMA journal_mode = WAL") if path != ":memory:" else None
        self._conn.executescript(SCHEMA)
        self._conn.commit()

    @contextmanager
    def tx(self):
        with self._lock:
            try:
                yield self._conn
                self._conn.commit()
            except Exception:
                self._conn.rollback()
                raise

    def q(self, sql: str, params=()) -> list[dict]:
        with self._lock:
            return [dict(r) for r in self._conn.execute(sql, params).fetchall()]

    def one(self, sql: str, params=()) -> dict | None:
        rows = self.q(sql, params)
        return rows[0] if rows else None

    def run(self, sql: str, params=()) -> int:
        with self.tx() as c:
            cur = c.execute(sql, params)
            return cur.lastrowid

    # ---------- журнал ----------
    def log(self, level: str, kind: str, text: str) -> None:
        self.run("INSERT INTO events(ts, level, kind, text) VALUES (?,?,?,?)", (time.time(), level, kind, text))
        with self.tx() as c:   # держим последние 5000 записей
            c.execute("DELETE FROM events WHERE id <= (SELECT MAX(id) FROM events) - 5000")

    # ---------- склад ----------
    def add_stock(self, lot_id: int, items: list[str]) -> int:
        items = [i.strip() for i in items if i and i.strip()]
        now = time.time()
        with self.tx() as c:
            c.executemany("INSERT INTO stock(lot_id, item, added_at) VALUES (?,?,?)",
                          [(lot_id, i, now) for i in items])
        return len(items)

    def stock_count(self, lot_id: int) -> int:
        return self.one("SELECT COUNT(*) AS n FROM stock WHERE lot_id=?", (lot_id,))["n"]

    def take_stock(self, lot_id: int, amount: int) -> list[str] | None:
        """Атомарно забирает amount единиц товара (FIFO). None — если не хватает."""
        with self.tx() as c:
            rows = c.execute("SELECT id, item FROM stock WHERE lot_id=? ORDER BY id LIMIT ?",
                             (lot_id, amount)).fetchall()
            if len(rows) < amount:
                return None
            c.executemany("DELETE FROM stock WHERE id=?", [(r["id"],) for r in rows])
            return [r["item"] for r in rows]

    def return_stock(self, lot_id: int, items: list[str]) -> None:
        """Возвращает товар в начало очереди (если выдать не получилось)."""
        with self.tx() as c:
            # id меньше любого существующего => вернувшийся товар выдастся первым
            low = c.execute("SELECT MIN(id) AS m FROM stock").fetchone()["m"]
            start = (low if low is not None else 1) - len(items)
            for n, item in enumerate(items):
                c.execute("INSERT INTO stock(id, lot_id, item, added_at) VALUES (?,?,?,?)",
                          (start + n, lot_id, item, time.time()))
