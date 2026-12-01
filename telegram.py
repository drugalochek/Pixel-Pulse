"""Уведомления в Telegram (необязательно). Отправка в отдельном потоке, бот не тормозит."""
from __future__ import annotations

import logging
import queue
import threading

import requests

log = logging.getLogger("funpilot.telegram")


class Telegram:
    def __init__(self, config):
        self.config = config
        self.q: queue.Queue = queue.Queue(maxsize=500)
        threading.Thread(target=self._worker, name="telegram", daemon=True).start()

    def _settings(self) -> dict:
        return self.config.get("telegram")

    def notify(self, kind: str, text: str) -> None:
        s = self._settings()
        if not (s.get("enabled") and s.get("token") and s.get("chat_id")):
            return
        if not s.get(f"notify_{kind}", True):
            return
        try:
            self.q.put_nowait(text)
        except queue.Full:
            pass

    def send_now(self, text: str) -> tuple[bool, str]:
        s = self._settings()
        if not (s.get("token") and s.get("chat_id")):
            return False, "Укажи токен бота и chat_id"
        try:
            r = requests.post(f"https://api.telegram.org/bot{s['token']}/sendMessage",
                              json={"chat_id": s["chat_id"], "text": text[:4000],
                                    "disable_web_page_preview": True}, timeout=10)
            data = r.json()
            return bool(data.get("ok")), data.get("description", "ok")
        except Exception as e:  # noqa: BLE001
            return False, str(e)

    def _worker(self) -> None:
        while True:
            text = self.q.get()
            ok, info = self.send_now(text)
            if not ok:
                log.warning("Telegram: %s", info)
