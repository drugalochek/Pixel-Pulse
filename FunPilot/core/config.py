"""Настройки FunPilot: хранятся локально в data/config.json."""
from __future__ import annotations

import copy
import json
import os
import secrets
import threading

BASE_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA_DIR = os.environ.get("FUNPILOT_DATA", os.path.join(BASE_DIR, "data"))
CONFIG_PATH = os.path.join(DATA_DIR, "config.json")

DEFAULT_UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
              "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")

DEFAULTS: dict = {
    "golden_key": "",
    "user_agent": DEFAULT_UA,
    "demo": True,                      # демо-режим, пока не указан golden_key
    "panel": {
        "host": "127.0.0.1",           # 0.0.0.0 — доступ из локальной сети / с VPS
        "port": 8080,
        "password_hash": "",
        "secret": "",
    },
    "bot": {
        "autostart": True,
        "poll_delay": 6,               # секунды между запросами к FunPay (не ставь меньше 4)
        "auto_reply": True,
        "greeting_enabled": True,
        "greeting_text": "Привет, $username! 👋 Я на связи. Если вы оплатили заказ — товар придёт сюда автоматически.",
        "greeting_cooldown_hours": 24,
        "auto_delivery": True,
        "out_of_stock_text": "$username, спасибо за заказ #$order_id! Товар закончился на складе — продавец выдаст его вручную в ближайшее время.",
        "thanks_enabled": True,
        "thanks_text": "Спасибо за покупку, $username! Буду рад отзыву ⭐",
        "auto_raise": True,
        "raise_interval_min": 60,
        "session_refresh_min": 40,
    },
    "telegram": {
        "enabled": False,
        "token": "",
        "chat_id": "",
        "notify_orders": True,
        "notify_messages": True,
        "notify_stock": True,
        "notify_errors": True,
    },
}


def _merge(base: dict, override: dict) -> dict:
    out = copy.deepcopy(base)
    for k, v in (override or {}).items():
        if isinstance(v, dict) and isinstance(out.get(k), dict):
            out[k] = _merge(out[k], v)
        else:
            out[k] = v
    return out


class Config:
    def __init__(self, path: str = CONFIG_PATH):
        self.path = path
        self._lock = threading.RLock()
        self.data: dict = copy.deepcopy(DEFAULTS)
        self.load()

    def load(self) -> None:
        with self._lock:
            if os.path.exists(self.path):
                with open(self.path, "r", encoding="utf-8") as f:
                    self.data = _merge(DEFAULTS, json.load(f))
            if not self.data["panel"]["secret"]:
                self.data["panel"]["secret"] = secrets.token_hex(32)
            self.save()

    def save(self) -> None:
        with self._lock:
            os.makedirs(os.path.dirname(self.path), exist_ok=True)
            tmp = self.path + ".tmp"
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(self.data, f, ensure_ascii=False, indent=2)
            os.replace(tmp, self.path)
            try:
                os.chmod(self.path, 0o600)   # ключ доступа читаешь только ты
            except OSError:
                pass

    def get(self, section: str, key: str | None = None, default=None):
        with self._lock:
            val = self.data.get(section, default)
            if key is None:
                return copy.deepcopy(val)
            return copy.deepcopy(val.get(key, default)) if isinstance(val, dict) else default

    def update(self, patch: dict) -> None:
        with self._lock:
            self.data = _merge(self.data, patch)
            self.save()

    @property
    def demo(self) -> bool:
        return bool(self.data.get("demo")) or not self.data.get("golden_key")
